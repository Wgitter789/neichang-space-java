package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 图书候补与取书预留服务。
 * 按队列编号顺序分配可借单册，再创建有限取书期限的借阅申请；定时任务同时推进已分配候补的状态。
 */
@Service
class WaitlistService {
  final Store db;
  final OperationsSupport ops;
  final CopyService copies;
  final Clock clock;

  WaitlistService(Store db, OperationsSupport ops, CopyService copies, Clock clock) {
    this.db = db;
    this.ops = ops;
    this.copies = copies;
    this.clock = clock;
  }

  /**
   * 锁定书目并检查下架、本人有效借阅和可直接借阅条件，创建等待记录。
   */
  Object join(long user, long book) {
    db.required("SELECT id FROM library_books WHERE id=? FOR UPDATE", book);
    var b = db.required("SELECT * FROM library_books WHERE id=?", book);
    if (Api.num(b, "archived") != 0) throw OperationsSupport.state("书目已下架");
    if (db.count(
            "SELECT COUNT(*) FROM library_loans WHERE book_id=? AND user_id=? AND status IN"
                + " ('requested','borrowed','returning')",
            book,
            user)
        > 0) throw OperationsSupport.state("已有该书的有效借阅");
    if (db.count("SELECT COUNT(*) FROM library_copies WHERE book_id=? AND status='AVAILABLE'", book)
            > 0
        && db.count(
                "SELECT COUNT(*) FROM library_waitlist WHERE book_id=? AND status='WAITING'", book)
            == 0) throw OperationsSupport.state("当前有可借单册，请直接申请借阅");
    long id =
        db.insert(
            "INSERT INTO library_waitlist(book_id,user_id,status,created_at,updated_at)"
                + " VALUES(?,?,'WAITING',?,?)",
            book,
            user,
            clock.millis(),
            clock.millis());
    ops.notify(user, "waitlist.join:" + id, "已加入图书候补", "单册上架后将按排队顺序分配，分配后有48小时取书。", "#service");
    return Api.map("id", id, "status", "WAITING");
  }

  /**
   * 返回本人候补、当前队列位置和已分配申请的取书截止时间。
   */
  Object list(long user) {
    var rows =
        db.list(
            "SELECT w.*,b.title,(SELECT COUNT(*) FROM library_waitlist q WHERE q.book_id=w.book_id"
                + " AND q.status='WAITING' AND q.id<=w.id) AS position,l.pickup_by FROM"
                + " library_waitlist w JOIN library_books b ON b.id=w.book_id LEFT JOIN"
                + " library_loans l ON l.id=w.loan_id WHERE w.user_id=? ORDER BY w.id DESC LIMIT"
                + " 100",
            user);
    for (var r : rows) {
      r.put("createdAt", OperationsSupport.iso(r.remove("created_at")));
      r.put("updatedAt", OperationsSupport.iso(r.remove("updated_at")));
      r.put("pickupBy", OperationsSupport.iso(r.remove("pickup_by")));
    }
    return rows;
  }

  /**
   * 在书目与候补锁保护下取消本人等待或已预留的候补。
   * 已预留且尚未取书时同步取消申请并释放单册；借阅已办理后需转到借阅记录处理。
   */
  Object cancel(long user, long id) {
    var snap = db.required("SELECT * FROM library_waitlist WHERE id=?", id);
    if (Api.num(snap, "user_id") != user) throw OperationsSupport.owner();
    db.required("SELECT id FROM library_books WHERE id=? FOR UPDATE", snap.get("book_id"));
    var row = db.required("SELECT * FROM library_waitlist WHERE id=? FOR UPDATE", id);
    if (!Set.of("WAITING", "OFFERED").contains(row.get("status")))
      throw OperationsSupport.state("候补已结束");
    if (row.get("loan_id") != null) {
      var loan =
          db.required("SELECT * FROM library_loans WHERE id=? FOR UPDATE", row.get("loan_id"));
      if (!loan.get("status").equals("requested")) throw OperationsSupport.state("借阅已办理，请查看借阅记录");
      db.exec("UPDATE library_loans SET status='cancelled' WHERE id=?", loan.get("id"));
      copies.release(loan, "AVAILABLE", user, "取消候补取书");
    }
    db.exec(
        "UPDATE library_waitlist SET status='CANCELLED',updated_at=? WHERE id=?",
        clock.millis(),
        id);
    return Api.map("id", id, "status", "CANCELLED");
  }

  /**
   * 仅为队首候补分配可借单册，重新检查下架、同书借阅、逾期和三本额度。
   * 符合条件时创建 48 小时取书申请并预留单册；不符合资格的候补转为 INELIGIBLE，避免阻塞后续队列。
   */
  Object allocate(long user, long id) {
    var snap = db.required("SELECT * FROM library_waitlist WHERE id=?", id);
    long book = Api.num(snap, "book_id");
    db.required("SELECT id FROM library_books WHERE id=? FOR UPDATE", book);
    var row = db.required("SELECT * FROM library_waitlist WHERE id=? FOR UPDATE", id);
    if (!row.get("status").equals("WAITING")
        || db.count(
                "SELECT COUNT(*) FROM library_waitlist WHERE book_id=? AND status='WAITING' AND"
                    + " id<?",
                book,
                id)
            > 0) return Map.of();
    if (Api.num(db.required("SELECT archived FROM library_books WHERE id=?", book), "archived")
        != 0) return Map.of();
    if (db.count(
                "SELECT COUNT(*) FROM library_loans WHERE user_id=? AND status IN"
                    + " ('requested','borrowed','returning') AND (book_id=? OR due_at<?)",
                user,
                book,
                clock.millis())
            > 0
        || db.count(
                "SELECT COUNT(*) FROM library_loans WHERE user_id=? AND status IN"
                    + " ('requested','borrowed','returning')",
                user)
            >= 3) {
      db.exec(
          "UPDATE library_waitlist SET status='INELIGIBLE',updated_at=? WHERE id=?",
          clock.millis(),
          id);
      ops.notify(
          user, "waitlist.ineligible:" + id, "候补未能分配", "你已有同书借阅、已达借阅上限或存在逾期，请处理后重新加入。", "#service");
      return Map.of();
    }
    // 在队首与借阅资格检查后才锁定空闲单册，确保分配遵守排队顺序。
    var copy = copies.available(book);
    if (copy == null) return Map.of();
    long loan =
        db.insert(
            "INSERT INTO library_loans(book_id,user_id,status,requested_at,pickup_by)"
                + " VALUES(?,?,'requested',?,?)",
            book,
            user,
            clock.millis(),
            clock.millis() + 172800000);
    copies.reserve(copy, loan, user);
    db.exec(
        "UPDATE library_waitlist SET status='OFFERED',loan_id=?,updated_at=? WHERE id=?",
        loan,
        clock.millis(),
        id);
    ops.notify(
        user,
        "waitlist.offered:" + id,
        "候补已到书",
        "已为你预留《"
            + db.required("SELECT title FROM library_books WHERE id=?", book).get("title")
            + "》，请在48小时内取书。",
        "#service");
    return Api.map("loanId", loan);
  }

  /**
   * 定时释放过期取书申请、同步已分配候补终态，再顺序尝试等待队列。
   * 每条分配使用用户事务包装；临时数据库异常保留待下轮处理。
   */
  @Scheduled(fixedDelay = 15000, initialDelay = 45000)
  public void process() {
    copies.expire();
    db.exec(
        "UPDATE library_waitlist w JOIN library_loans l ON l.id=w.loan_id SET w.status=CASE WHEN"
            + " l.status IN ('borrowed','returning','returned') THEN 'FULFILLED' WHEN"
            + " l.status='expired' THEN 'EXPIRED' ELSE 'CANCELLED' END,w.updated_at=? WHERE"
            + " w.status='OFFERED' AND l.status<>'requested'",
        clock.millis());
    for (var row :
        db.list("SELECT * FROM library_waitlist WHERE status='WAITING' ORDER BY id LIMIT 500")) {
      try {
        long user = Api.num(row, "user_id"), id = Api.num(row, "id");
        ops.mutate(user, null, "waitlist.allocate", Map.of(), false, 200, () -> allocate(user, id));
      } catch (org.springframework.dao.TransientDataAccessException e) {
        org.slf4j.LoggerFactory.getLogger(getClass()).warn("候补分配暂缓 id={}", row.get("id"));
      }
    }
  }
}
