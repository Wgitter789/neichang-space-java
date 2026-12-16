package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 实体单册的库存与流转服务。
 * 书目表示一种图书，单册表示实际可借的一本；预留、借出、归还待上架等状态通过单册事件记录追踪。
 */
@Service
class CopyService {
  final Store db;
  final Actors actors;
  final Clock clock;
  final TransactionTemplate tx;
  final OperationsSupport ops;

  CopyService(Store db, Actors actors, Clock clock, TransactionTemplate tx, OperationsSupport ops) {
    this.db = db;
    this.actors = actors;
    this.clock = clock;
    this.tx = tx;
    this.ops = ops;
  }

  /**
   * 写入单册状态流转事件，保存关联借阅、操作者、前后状态和原因。
   */
  void event(long copy, Long loan, Long actor, String from, String to, String reason) {
    db.exec(
        "INSERT INTO copy_events(copy_id,loan_id,actor_id,from_status,to_status,reason,created_at)"
            + " VALUES(?,?,?,?,?,?,?)",
        copy,
        loan,
        actor,
        from,
        to,
        reason,
        clock.millis());
  }

  /**
   * 在书目锁保护下使有效单册数量与馆藏总量一致。
   * 减少数量时仅退休 AVAILABLE 单册；增加数量时生成唯一条码并记录新建事件，不直接移除在借或预留单册。
   */
  void sync(long book, long quantity, String location) {
    db.required("SELECT id FROM library_books WHERE id=? FOR UPDATE", book);
    long current =
        db.count("SELECT COUNT(*) FROM library_copies WHERE book_id=? AND status<>'RETIRED'", book);
    if (current > quantity) {
      long needed = current - quantity;
      var rows =
          db.list(
              "SELECT * FROM library_copies WHERE book_id=? AND status='AVAILABLE' ORDER BY id DESC"
                  + " LIMIT ? FOR UPDATE",
              book,
              needed);
      if (rows.size() != needed) throw OperationsSupport.state("减册只能移除已上架的空闲单册，其他状态请先完成流转");
      for (var r : rows) {
        db.exec(
            "UPDATE library_copies SET status='RETIRED',updated_at=? WHERE id=?",
            clock.millis(),
            r.get("id"));
        event(Api.num(r, "id"), null, null, "AVAILABLE", "RETIRED", "馆藏数量调整");
      }
    }
    for (long i = current; i < quantity; i++) {
      String barcode =
          "NCB-"
              + UUID.randomUUID()
                  .toString()
                  .replace("-", "")
                  .substring(0, 20)
                  .toUpperCase(Locale.ROOT);
      long id =
          db.insert(
              "INSERT INTO library_copies(book_id,barcode,location,status,created_at,updated_at)"
                  + " VALUES(?,?,?,'AVAILABLE',?,?)",
              book,
              barcode,
              location,
              clock.millis(),
              clock.millis());
      event(id, null, null, null, "AVAILABLE", "新增馆藏单册");
    }
  }

  /**
   * 查找存在过期取书申请的书目，并逐书目进入事务清理。
   */
  void expire() {
    for (var row :
        db.list(
            "SELECT DISTINCT book_id FROM library_loans WHERE status='requested' AND pickup_by<=?",
            clock.millis())) tx.executeWithoutResult(t -> expireBook(Api.num(row, "book_id")));
  }

  /**
   * 锁定书目后将逾期未取的申请标记为过期，同时释放相应单册。
   */
  void expireBook(long book) {
    db.required("SELECT id FROM library_books WHERE id=? FOR UPDATE", book);
    for (var l :
        db.list(
            "SELECT * FROM library_loans WHERE book_id=? AND status='requested' AND pickup_by<=?"
                + " FOR UPDATE",
            book,
            clock.millis())) {
      db.exec("UPDATE library_loans SET status='expired' WHERE id=?", l.get("id"));
      release(l, "AVAILABLE", null, "超过取书期限");
    }
  }

  /**
   * 查询并锁定一本已上架的可用单册；无可用库存时返回 null。
   */
  Map<String, Object> available(long book) {
    return db.one(
        "SELECT * FROM library_copies WHERE book_id=? AND status='AVAILABLE' ORDER BY id LIMIT 1"
            + " FOR UPDATE",
        book);
  }

  /**
   * 用条件更新把可用单册转为预留，并绑定借阅申请。
   * 受影响行数必须为一，防止并发分配同一册；成功后发送取书通知。
   */
  void reserve(Map<String, Object> copy, long loan, long user) {
    if (db.exec(
            "UPDATE library_copies SET status='RESERVED',active_loan_id=?,updated_at=? WHERE id=?"
                + " AND status='AVAILABLE' AND active_loan_id IS NULL",
            loan,
            clock.millis(),
            copy.get("id"))
        != 1) throw OperationsSupport.state("该册已分配");
    db.exec("UPDATE library_loans SET copy_id=? WHERE id=?", copy.get("id"), loan);
    event(Api.num(copy, "id"), loan, user, "AVAILABLE", "RESERVED", "读者申请");
    ops.notify(
        user,
        "loan.requested:" + loan,
        "取书申请已保留",
        "请在48小时内到馆领取，条码 " + copy.get("barcode"),
        "#library");
  }

  /**
   * 锁定单册并确认其活动借阅关联正确，再更新状态及记录事件。
   */
  void change(Map<String, Object> loan, String state, Long actor, String reason) {
    var copy =
        db.required("SELECT * FROM library_copies WHERE id=? FOR UPDATE", loan.get("copy_id"));
    if (!Objects.equals(copy.get("active_loan_id"), loan.get("id")))
      throw OperationsSupport.state("单册与借阅记录不匹配");
    db.exec(
        "UPDATE library_copies SET status=?,updated_at=? WHERE id=?",
        state,
        clock.millis(),
        copy.get("id"));
    event(Api.num(copy, "id"), Api.num(loan, "id"), actor, Api.str(copy, "status"), state, reason);
  }

  /**
   * 更新单册到指定释放状态后清除活动借阅关联；历史无单册记录直接跳过。
   */
  void release(Map<String, Object> loan, String state, Long actor, String reason) {
    if (loan.get("copy_id") == null) return;
    change(loan, state, actor, reason);
    db.exec("UPDATE library_copies SET active_loan_id=NULL WHERE id=?", loan.get("copy_id"));
  }

  /**
   * 将单册记录映射成包含条码、位置、状态和更新时间的响应。
   */
  Map<String, Object> view(Map<String, Object> c) {
    return Api.map(
        "id",
        c.get("id"),
        "bookId",
        c.get("book_id"),
        "barcode",
        c.get("barcode"),
        "title",
        c.get("title"),
        "location",
        c.get("location"),
        "status",
        c.get("status"),
        "loanId",
        c.get("active_loan_id"),
        "updatedAt",
        OperationsSupport.iso(c.get("updated_at")));
  }

  /**
   * 检查馆藏管理权限，清理超时申请后分页搜索条码或书名。
   */
  Object list(String q, int page, int size) {
    actors.staff("library.manage");
    expire();
    var p = OperationsSupport.paging(page, size);
    String term = "%" + q + "%";
    return OperationsSupport.page(
        db
            .list(
                "SELECT c.*,b.title FROM library_copies c JOIN library_books b ON b.id=c.book_id"
                    + " WHERE c.barcode LIKE ? OR b.title LIKE ? ORDER BY c.id LIMIT ? OFFSET ?",
                term,
                term,
                p.size(),
                p.offset())
            .stream()
            .map(this::view)
            .toList(),
        db.count(
            "SELECT COUNT(*) FROM library_copies c JOIN library_books b ON b.id=c.book_id WHERE"
                + " c.barcode LIKE ? OR b.title LIKE ?",
            term,
            term),
        p);
  }

  /**
   * 返回指定单册及按事件顺序排列的完整流转历史。
   */
  Object history(long id) {
    actors.staff("library.manage");
    var c =
        db.required(
            "SELECT c.*,b.title FROM library_copies c JOIN library_books b ON b.id=c.book_id WHERE"
                + " c.id=?",
            id);
    var events =
        db.list(
            "SELECT e.*,u.name AS actor FROM copy_events e LEFT JOIN users u ON u.id=e.actor_id"
                + " WHERE copy_id=? ORDER BY e.id",
            id);
    for (var e : events) {
      e.put("createdAt", OperationsSupport.iso(e.remove("created_at")));
    }
    return Api.map("copy", view(c), "events", events);
  }

  /**
   * 按单册状态机处理上架、损坏、丢失、维修和位置调整。
   * 先锁书目再锁单册；存在活动借阅或已退休时拒绝手动流转，维修完成须先进入待上架。
   */
  Object state(long id, long actor, Map<String, Object> body) {
    String next = Api.text(body, "status", 32), reason = Api.text(body, "reason", 200);
    var snap = db.required("SELECT book_id FROM library_copies WHERE id=?", id);
    db.required("SELECT id FROM library_books WHERE id=? FOR UPDATE", snap.get("book_id"));
    var c = db.required("SELECT * FROM library_copies WHERE id=? FOR UPDATE", id);
    String old = Api.str(c, "status");
    if (c.get("active_loan_id") != null || old.equals("RETIRED"))
      throw OperationsSupport.state("在借或预留单册需先办理归还或取消");
    // 状态机显式列出允许的目标；待上架经过工作人员处理后才能重新 AVAILABLE。
    Set<String> allowed =
        switch (old) {
          case "AWAITING_SHELF" -> Set.of("AVAILABLE", "DAMAGED", "LOST", "MAINTENANCE");
          case "AVAILABLE" -> Set.of("DAMAGED", "LOST", "MAINTENANCE");
          case "DAMAGED", "LOST", "MAINTENANCE" ->
              Set.of("AWAITING_SHELF", "DAMAGED", "LOST", "MAINTENANCE");
          default -> Set.of();
        };
    String location =
        body.containsKey("location") ? Api.text(body, "location", 80) : Api.str(c, "location");
    if (old.equals(next) ? location.equals(c.get("location")) : !allowed.contains(next))
      throw OperationsSupport.state("不支持此状态流转或位置没有变化；维修完成后需先进入待上架");
    db.exec(
        "UPDATE library_copies SET status=?,location=?,updated_at=? WHERE id=?",
        next,
        location,
        clock.millis(),
        id);
    event(id, null, actor, old, next, reason);
    db.audit(actor, "copy." + next, id, reason, clock.millis());
    return view(
        db.required(
            "SELECT c.*,b.title FROM library_copies c JOIN library_books b ON b.id=c.book_id WHERE"
                + " c.id=?",
            id));
  }

  /**
   * 按条码办理取书或归还，并校验活动借阅、读者及书况。
   * 归还后的单册根据书况进入待上架等状态；完成归还不等于直接恢复可借库存。
   */
  Object scan(long actor, Map<String, Object> body) {
    String barcode = Api.text(body, "barcode", 64),
        action = Api.text(body, "action", 16),
        reason = Api.text(body, "reason", 200);
    var snap = db.required("SELECT * FROM library_copies WHERE barcode=?", barcode);
    db.required("SELECT id FROM library_books WHERE id=? FOR UPDATE", snap.get("book_id"));
    var copy = db.required("SELECT * FROM library_copies WHERE id=? FOR UPDATE", snap.get("id"));
    if (copy.get("active_loan_id") == null) throw OperationsSupport.state("该册没有待取或在借记录；先由读者提交借阅申请");
    var loan =
        db.required(
            "SELECT * FROM library_loans WHERE id=? FOR UPDATE", copy.get("active_loan_id"));
    if (action.equals("pickup")) {
      long reader = Api.number(body.get("readerId"));
      if (reader != Api.num(loan, "user_id")) throw OperationsSupport.owner();
      if (!loan.get("status").equals("requested") || Api.num(loan, "pickup_by") <= clock.millis())
        throw OperationsSupport.state("该申请已失效或已办理");
      if (Api.num(
              db.required("SELECT archived FROM library_books WHERE id=?", loan.get("book_id")),
              "archived")
          != 0) throw OperationsSupport.state("馆藏已下架");
      db.exec(
          "UPDATE library_loans SET status='borrowed',borrowed_at=?,due_at=?,note=? WHERE id=?",
          clock.millis(),
          clock.millis() + 2592000000L,
          reason,
          loan.get("id"));
      change(loan, "BORROWED", actor, reason);
    // 归还先记录借阅结束及书况，再释放单册关联；默认进入 AWAITING_SHELF，等待检查上架。
    } else if (action.equals("return")) {
      if (!Set.of("borrowed", "returning").contains(loan.get("status")))
        throw OperationsSupport.state("该册不在借出状态");
      String condition =
          body.containsKey("condition") ? Api.text(body, "condition", 32) : "AWAITING_SHELF";
      if (!Set.of("AWAITING_SHELF", "DAMAGED", "LOST", "MAINTENANCE").contains(condition))
        throw Api.fail(400, "归还状态无效");
      db.exec(
          "UPDATE library_loans SET status=?,returned_at=?,note=? WHERE id=?",
          condition.equals("LOST") ? "lost" : "returned",
          condition.equals("LOST") ? null : clock.millis(),
          reason,
          loan.get("id"));
      release(loan, condition, actor, reason);
    } else throw Api.fail(400, "扫码动作无效");
    ops.notify(
        Api.num(loan, "user_id"),
        "scan:" + loan.get("id") + ":" + action,
        "借阅办理结果",
        action.equals("pickup")
            ? "已确认取书，请按时归还。"
            : "LOST".equals(body.get("condition"))
                ? "已登记图书遗失，请联系工作人员后续处理。"
                : "已确认收回；单册验收上架后才重新开放借阅。",
        "#library");
    return Api.map("loanId", loan.get("id"), "barcode", barcode, "action", action);
  }
}
