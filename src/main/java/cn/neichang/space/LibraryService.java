package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/**
 * 馆藏书目与借阅记录的业务服务。
 * 管理书目检索、借阅资格、取书期限及借还操作；具体单册分配和状态变更交给 CopyService。
 */
@org.springframework.stereotype.Service
class LibraryService {
  static final String ACTIVE = "('requested','borrowed','returning')";
  final Store db;
  final Actors actors;
  final TransactionTemplate tx;
  final Clock clock;
  final CopyService copies;

  LibraryService(Store db, Actors actors, TransactionTemplate tx, Clock clock, CopyService copies) {
    this.db = db;
    this.actors = actors;
    this.tx = tx;
    this.clock = clock;
    this.copies = copies;
  }

  /**
   * 委托单册服务清理超过取书期限的借阅预留。
   */
  void expire() {
    copies.expire();
  }

  /**
   * 统计指定书目仍占用借阅额度的有效借阅记录。
   */
  long held(long id) {
    return db.count(
        "SELECT COUNT(*) FROM library_loans WHERE book_id=? AND status IN " + ACTIVE, id);
  }

  /**
   * 读取书目信息并组合当前库存、借阅及展示所需的附加字段。
   */
  Map<String, Object> book(long id) {
    var row =
        db.required(
            "SELECT b.*, (SELECT COUNT(*) FROM demo_content d WHERE d.kind='book' AND"
                + " d.entity_id=b.id) AS is_demo FROM library_books b WHERE b.id=?",
            id);
    long n = held(id);
    row.put("archived", Api.num(row, "archived") != 0);
    row.put("reserved", n);
    row.put(
        "waiting",
        db.count("SELECT COUNT(*) FROM library_waitlist WHERE book_id=? AND status='WAITING'", id));
    row.put(
        "available",
        db.count("SELECT COUNT(*) FROM library_copies WHERE book_id=? AND status='AVAILABLE'", id));
    row.put("isDemo", Api.num(row, "is_demo") != 0);
    return row;
  }

  /**
   * 清理超时预留后，根据关键词、分类及请求参数检索馆藏。
   */
  Object books(String q, String category, jakarta.servlet.http.HttpServletRequest req) {
    boolean staff = req.getRequestURI().contains("/admin/");
    if (staff) actors.staff("library.manage");
    else actors.current();
    expire();
    var rows =
        db.list(
            "SELECT * FROM library_books WHERE (?=1 OR archived=0) ORDER BY archived,title,id",
            staff ? 1 : 0);
    String term = q.toLowerCase(Locale.ROOT);
    return Api.ok(
        Api.map(
            "items",
            rows.stream()
                .filter(
                    r ->
                        (category.isEmpty() || category.equals(r.get("category")))
                            && (Api.str(r, "title") + Api.str(r, "author") + Api.str(r, "isbn"))
                                .toLowerCase(Locale.ROOT)
                                .contains(term))
                .map(r -> book(Api.num(r, "id")))
                .toList(),
            "policy",
            Api.map(
                "maxBooks",
                3,
                "loanDays",
                30,
                "renewalDays",
                14,
                "maxRenewals",
                1,
                "pickupHours",
                48)));
  }

  /**
   * 返回指定书目详情，并按当前请求补充借阅相关信息。
   */
  Object detail(long id, jakarta.servlet.http.HttpServletRequest req) {
    var user =
        req.getRequestURI().contains("/admin/") ? actors.staff("library.manage") : actors.current();
    expire();
    var row = book(id);
    if (Boolean.TRUE.equals(row.get("archived")) && !actors.allowed(user, "library.manage"))
      throw Api.fail(404, "馆藏已下架");
    return Api.ok(row);
  }

  /**
   * 校验管理权限和书目字段后新建或更新书目，同步实体单册。
   * 书目总量的变更与单册数量调整在现有事务范围内完成。
   */
  Object save(Long id, Map<String, Object> body) {
    long actor = Api.num(actors.staff("library.manage"), "id");
    String title = Api.text(body, "title", 120),
        author = Api.text(body, "author", 80),
        category = Api.text(body, "category", 30),
        location = Api.text(body, "location", 80),
        isbn = Api.optional(body, "isbn", 32),
        summary = Api.optional(body, "summary", 1500);
    long total = Api.number(body.get("total"));
    if (total < 0 || total > 10000) throw Api.fail(400, "数量范围为0–10000");
    long result =
        tx.execute(
            t -> {
              long bookId;
              if (id == null)
                bookId =
                    db.insert(
                        "INSERT INTO"
                            + " library_books(title,author,isbn,category,location,summary,total,created_at,updated_at)"
                            + " VALUES(?,?,?,?,?,?,?,?,?)",
                        title,
                        author,
                        isbn,
                        category,
                        location,
                        summary,
                        total,
                        clock.millis(),
                        clock.millis());
              else {
                db.required("SELECT id FROM library_books WHERE id=? FOR UPDATE", id);
                copies.expireBook(id);
                if (total < held(id)) throw Api.fail(409, "总数不能低于已申请与借出的数量");
                db.exec(
                    "UPDATE library_books SET"
                        + " title=?,author=?,isbn=?,category=?,location=?,summary=?,total=?,updated_at=?"
                        + " WHERE id=?",
                    title,
                    author,
                    isbn,
                    category,
                    location,
                    summary,
                    total,
                    clock.millis(),
                    id);
                bookId = id;
              }
              copies.sync(bookId, total, location);
              db.audit(
                  actor,
                  id == null ? "book.create" : "book.update",
                  bookId,
                  "维护馆藏信息",
                  clock.millis());
              return bookId;
            });
    return id == null ? Api.created(book(result)) : Api.ok(book(result));
  }

  /**
   * 根据当前书目状态与有效借阅处理下架或恢复，保留管理操作原因。
   */
  Object archive(long id, String action, Map<String, Object> body) {
    long actor = Api.num(actors.staff("library.manage"), "id");
    String reason = Api.text(body, "reason", 200);
    tx.executeWithoutResult(
        t -> {
          var row = db.required("SELECT * FROM library_books WHERE id=? FOR UPDATE", id);
          boolean archived = Api.num(row, "archived") != 0;
          if (archived == action.equals("delete")) throw Api.fail(409, "馆藏状态已变化");
          db.exec(
              "UPDATE library_books SET archived=?,updated_at=? WHERE id=?",
              action.equals("delete") ? 1 : 0,
              clock.millis(),
              id);
          db.audit(actor, "book." + action, id, reason, clock.millis());
        });
    return Api.ok(Api.map("ok", true));
  }

  /**
   * 检查当前用户借阅资格、候补顺序及可借单册后创建取书申请。
   * 用户及书目相关锁用于串行化额度和库存检查；分配结果同时绑定具体单册。
   */
  Object borrow(long id) {
    long user = actors.id();
    long loan =
        tx.execute(
            t -> {
              db.userLock(user);
              db.required("SELECT id FROM library_books WHERE id=? FOR UPDATE", id);
              copies.expireBook(id);
              copies.sync(
                  id,
                  Api.num(db.required("SELECT total FROM library_books WHERE id=?", id), "total"),
                  Api.str(
                      db.required("SELECT location FROM library_books WHERE id=?", id),
                      "location"));
              var row = book(id);
              if (Boolean.TRUE.equals(row.get("archived"))) throw Api.fail(409, "馆藏已下架");
              var existing =
                  db.list(
                      "SELECT * FROM library_loans WHERE user_id=? AND status IN " + ACTIVE, user);
              // 借阅额度同时包含申请、已借出和归还处理中记录，避免仅统计已借出导致超额申请。
              if (existing.size() >= 3) throw Api.fail(409, "每人最多同时申请或借阅3本");
              if (existing.stream().anyMatch(x -> Api.num(x, "book_id") == id))
                throw Api.fail(409, "请勿重复申请同一本书");
              if (existing.stream()
                  .anyMatch(x -> x.get("due_at") != null && Api.num(x, "due_at") < clock.millis()))
                throw Api.fail(409, "请先归还逾期图书");
              if (db.count(
                      "SELECT COUNT(*) FROM library_waitlist WHERE book_id=? AND status='WAITING'",
                      id)
                  > 0) throw Api.fail(409, "已有候补队列，请加入候补按顺序分配");
              if (Api.num(row, "available") == 0) throw Api.fail(409, "库存不足");
              var copy = copies.available(id);
              if (copy == null) throw Api.fail(409, "库存不足");
              long loanId =
                  db.insert(
                      "INSERT INTO library_loans(book_id,user_id,status,requested_at,pickup_by)"
                          + " VALUES(?,?,'requested',?,?)",
                      id,
                      user,
                      clock.millis(),
                      clock.millis() + 172800000);
              copies.reserve(copy, loanId, user);
              return loanId;
            });
    return Api.created(Api.map("id", loan, "message", "申请已提交，请在48小时内到馆取书"));
  }

  /**
   * 按当前用户和管理权限返回可见的借阅记录。
   */
  Object loans(jakarta.servlet.http.HttpServletRequest req) {
    boolean staff = req.getRequestURI().contains("/admin/");
    long user = Api.num(staff ? actors.staff("library.manage") : actors.current(), "id");
    expire();
    return Api.ok(
        db
            .list(
                "SELECT l.*,c.barcode,b.title,b.author,COALESCE(c.location,b.location) AS"
                    + " location,u.name,(SELECT COUNT(*) FROM demo_content d WHERE d.kind='book'"
                    + " AND d.entity_id=b.id) AS is_demo FROM library_loans l JOIN library_books b"
                    + " ON b.id=l.book_id LEFT JOIN library_copies c ON c.id=l.copy_id JOIN users u"
                    + " ON u.id=l.user_id WHERE (?=1 OR l.user_id=?) ORDER BY l.id DESC",
                staff ? 1 : 0,
                user)
            .stream()
            .map(
                r ->
                    Api.map(
                        "id",
                        r.get("id"),
                        "bookId",
                        r.get("book_id"),
                        "isDemo",
                        Api.num(r, "is_demo") != 0,
                        "copyId",
                        r.get("copy_id"),
                        "barcode",
                        r.get("barcode"),
                        "userId",
                        r.get("user_id"),
                        "title",
                        r.get("title"),
                        "author",
                        r.get("author"),
                        "location",
                        r.get("location"),
                        "name",
                        r.get("name"),
                        "status",
                        r.get("status"),
                        "requestedAt",
                        r.get("requested_at"),
                        "pickupBy",
                        r.get("pickup_by"),
                        "borrowedAt",
                        r.get("borrowed_at"),
                        "dueAt",
                        r.get("due_at"),
                        "returnedAt",
                        r.get("returned_at"),
                        "renewals",
                        r.get("renewals"),
                        "note",
                        r.get("note"),
                        "overdue",
                        Set.of("borrowed", "returning").contains(r.get("status"))
                            && Api.num(r, "due_at") < clock.millis(),
                        "canRenew",
                        "borrowed".equals(r.get("status"))
                            && Api.num(r, "renewals") == 0
                            && Api.num(r, "due_at") >= clock.millis()))
            .toList());
  }

  /**
   * 根据操作类型处理取消、取书、续借及归还等借阅流转。
   * 在现有事务中重新读取并锁定相关记录，校验归属、工作人员权限和当前状态，再同步单册及审计或通知。
   */
  Object action(
      long id,
      String action,
      Map<String, Object> body,
      jakarta.servlet.http.HttpServletRequest req) {
    boolean staff = req.getRequestURI().contains("/admin/");
    long user = Api.num(staff ? actors.staff("library.manage") : actors.current(), "id");
    tx.executeWithoutResult(
        t -> {
          db.userLock(user);
          var snapshot = db.required("SELECT * FROM library_loans WHERE id=?", id);
          db.required(
              "SELECT id FROM library_books WHERE id=? FOR UPDATE", snapshot.get("book_id"));
          copies.expireBook(Api.num(snapshot, "book_id"));
          var loan = db.required("SELECT * FROM library_loans WHERE id=? FOR UPDATE", id);
          String status = Api.str(loan, "status");
          if (!staff && Api.num(loan, "user_id") != user) throw Api.fail(404, "借阅记录不存在");
          // 管理端办理实际交接；读者端只允许本人取消申请、申请归还或在限制内续借。
          if (staff) {
            String reason = Api.text(body, "reason", 200);
            if (action.equals("approve") && status.equals("requested")) {
              if (Boolean.TRUE.equals(book(Api.num(loan, "book_id")).get("archived")))
                throw Api.fail(409, "馆藏已下架");
              db.exec(
                  "UPDATE library_loans SET status='borrowed',borrowed_at=?,due_at=?,note=? WHERE"
                      + " id=?",
                  clock.millis(),
                  clock.millis() + 2592000000L,
                  reason,
                  id);
            } else if (action.equals("reject") && status.equals("requested"))
              db.exec("UPDATE library_loans SET status='rejected',note=? WHERE id=?", reason, id);
            else if (action.equals("return") && Set.of("borrowed", "returning").contains(status))
              db.exec(
                  "UPDATE library_loans SET status='returned',returned_at=?,note=? WHERE id=?",
                  clock.millis(),
                  reason,
                  id);
            else throw Api.fail(409, "当前状态不支持该操作");
            if (action.equals("approve")) copies.change(loan, "BORROWED", user, reason);
            else
              copies.release(
                  loan, action.equals("return") ? "AWAITING_SHELF" : "AVAILABLE", user, reason);
            db.audit(user, "loan." + action, id, reason, clock.millis());
          } else {
            if (action.equals("cancel") && status.equals("requested"))
              db.exec("UPDATE library_loans SET status='cancelled' WHERE id=?", id);
            else if (action.equals("request-return") && status.equals("borrowed"))
              db.exec("UPDATE library_loans SET status='returning',return_requested_at=? WHERE id=?", clock.millis(), id);
            else if (action.equals("renew")
                && status.equals("borrowed")
                && Api.num(loan, "renewals") == 0
                && Api.num(loan, "due_at") >= clock.millis())
              db.exec(
                  "UPDATE library_loans SET due_at=due_at+1209600000,renewals=1 WHERE id=?", id);
            else throw Api.fail(409, "状态不支持，逾期或已续借的图书不能续借");
          }
          if (!staff && action.equals("cancel")) copies.release(loan, "AVAILABLE", user, "读者取消申请");
        });
    return Api.ok(Api.map("ok", true));
  }
}
