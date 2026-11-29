package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
class TicketService {
  final Store db;
  final Actors actors;
  final OperationsSupport ops;
  final Clock clock;

  TicketService(Store db, Actors actors, OperationsSupport ops, Clock clock) {
    this.db = db;
    this.actors = actors;
    this.ops = ops;
    this.clock = clock;
  }

  Map<String, Object> view(Map<String, Object> r) {
    return Api.map(
        "id",
        r.get("id"),
        "userId",
        r.get("user_id"),
        "type",
        r.get("type"),
        "title",
        r.get("title"),
        "body",
        r.get("body"),
        "bookingId",
        r.get("booking_id"),
        "loanId",
        r.get("loan_id"),
        "status",
        r.get("status"),
        "createdAt",
        OperationsSupport.iso(r.get("created_at")),
        "updatedAt",
        OperationsSupport.iso(r.get("updated_at")));
  }

  Object list(long user, boolean staff, int page, int size) {
    if (staff) actors.staff("support.manage");
    var p = OperationsSupport.paging(page, size);
    return OperationsSupport.page(
        db
            .list(
                "SELECT * FROM support_tickets WHERE (?=1 OR user_id=?) ORDER BY updated_at DESC,id"
                    + " DESC LIMIT ? OFFSET ?",
                staff ? 1 : 0,
                user,
                p.size(),
                p.offset())
            .stream()
            .map(this::view)
            .toList(),
        db.count(
            "SELECT COUNT(*) FROM support_tickets WHERE (?=1 OR user_id=?)", staff ? 1 : 0, user),
        p);
  }

  Object detail(long user, long id) {
    var row = db.required("SELECT * FROM support_tickets WHERE id=?", id);
    if (Api.num(row, "user_id") != user && !actors.allowed(actors.current(), "support.manage"))
      throw OperationsSupport.owner();
    var events =
        db.list(
            "SELECT e.id,e.status,e.body,e.created_at,u.name AS actor FROM ticket_events e JOIN"
                + " users u ON u.id=e.actor_id WHERE ticket_id=? ORDER BY e.id",
            id);
    for (var e : events) e.put("createdAt", OperationsSupport.iso(e.remove("created_at")));
    return Api.map("ticket", view(row), "events", events);
  }

  Object create(long user, Map<String, Object> body) {
    String type = Api.text(body, "type", 20),
        title = Api.text(body, "title", 120),
        text = Api.text(body, "body", 2000);
    if (!Set.of("FAULT", "QUESTION", "APPEAL").contains(type)) throw Api.fail(400, "工单类型无效");
    String booking = Api.optional(body, "bookingId", 191);
    Long loan = body.get("loanId") == null ? null : Api.number(body.get("loanId"));
    if (!booking.isEmpty()) {
      var row = db.required("SELECT user_id FROM bookings WHERE id=?", booking);
      if (Api.num(row, "user_id") != user) throw OperationsSupport.owner();
    }
    if (loan != null
        && Api.num(db.required("SELECT user_id FROM library_loans WHERE id=?", loan), "user_id")
            != user) throw OperationsSupport.owner();
    if (type.equals("APPEAL") && booking.isEmpty() && loan == null)
      throw Api.fail(400, "申诉需关联自己的预约或借阅记录");
    long id =
        db.insert(
            "INSERT INTO"
                + " support_tickets(user_id,type,title,body,booking_id,loan_id,status,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,'OPEN',?,?)",
            user,
            type,
            title,
            text,
            booking.isEmpty() ? null : booking,
            loan,
            clock.millis(),
            clock.millis());
    event(id, user, "OPEN", text);
    ops.notify(
        user, "ticket.created:" + id, "工单已受理", "《" + title + "》已进入待处理队列，可在服务中心查看进度。", "#service");
    return view(db.required("SELECT * FROM support_tickets WHERE id=?", id));
  }

  void event(long id, long actor, String status, String text) {
    db.exec(
        "INSERT INTO ticket_events(ticket_id,actor_id,status,body,created_at) VALUES(?,?,?,?,?)",
        id,
        actor,
        status,
        text,
        clock.millis());
  }

  Object update(long actor, long id, Map<String, Object> body) {
    var row = db.required("SELECT * FROM support_tickets WHERE id=? FOR UPDATE", id);
    boolean staff = actors.allowed(actors.current(), "support.manage");
    if (Api.num(row, "user_id") != actor && !staff) throw OperationsSupport.owner();
    String status = Api.text(body, "status", 24),
        text = Api.text(body, "body", 2000),
        old = Api.str(row, "status");
    Set<String> allowed =
        staff
            ? switch (old) {
              case "OPEN" -> Set.of("IN_PROGRESS", "WAITING_USER", "RESOLVED");
              case "IN_PROGRESS", "WAITING_USER" ->
                  Set.of("IN_PROGRESS", "WAITING_USER", "RESOLVED");
              case "RESOLVED" -> Set.of("IN_PROGRESS", "CLOSED");
              default -> Set.of();
            }
            : switch (old) {
              case "OPEN", "IN_PROGRESS", "WAITING_USER" -> Set.of("IN_PROGRESS");
              case "RESOLVED" -> Set.of("OPEN", "CLOSED");
              default -> Set.of();
            };
    if (!allowed.contains(status)) throw OperationsSupport.state("工单状态不支持该操作");
    var latest =
        db.one(
            "SELECT actor_id,status,body FROM ticket_events WHERE ticket_id=? ORDER BY id DESC"
                + " LIMIT 1",
            id);
    if (latest != null
        && Api.num(latest, "actor_id") == actor
        && status.equals(latest.get("status"))
        && text.equals(latest.get("body"))) throw OperationsSupport.state("该进度已提交，请勿重复办理");
    db.exec(
        "UPDATE support_tickets SET status=?,updated_at=? WHERE id=?", status, clock.millis(), id);
    event(id, actor, status, text);
    if (staff) {
      db.audit(
          actor,
          "ticket." + status,
          id,
          text.substring(0, Math.min(text.length(), 200)),
          clock.millis());
      ops.notify(
          Api.num(row, "user_id"),
          "ticket.event:" + db.count("SELECT MAX(id) FROM ticket_events WHERE ticket_id=?", id),
          "工单进度已更新",
          row.get("title") + "：" + text,
          "#service");
    }
    return view(db.required("SELECT * FROM support_tickets WHERE id=?", id));
  }

  Object forum(long user) {
    var reports =
        db.list(
            "SELECT id,post_id AS postId,reason,resolution,response,created_at,resolved_at FROM"
                + " forum_reports WHERE reporter_id=? ORDER BY id DESC LIMIT 100",
            user);
    for (var r : reports) {
      r.put("createdAt", OperationsSupport.iso(r.remove("created_at")));
      r.put("resolvedAt", OperationsSupport.iso(r.remove("resolved_at")));
    }
    var actions =
        db.list(
            "SELECT id,post_id AS postId,reply_id AS replyId,action,reason,created_at FROM"
                + " forum_actions WHERE user_id=? ORDER BY id DESC LIMIT 100",
            user);
    for (var r : actions) r.put("createdAt", OperationsSupport.iso(r.remove("created_at")));
    return Api.map("reports", reports, "actions", actions);
  }
}
