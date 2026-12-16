package cn.neichang.space;

import java.time.*;
import java.util.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 日常预约维护、通知、工作人员授权与提醒。
 * 改约先校验目标资源再更新原记录；涉及行锁的方法由调用方的事务包装提供事务边界。
 */
@Service
class DailyService {
  final Store db;
  final Actors actors;
  final Catalog catalog;
  final CalendarService calendar;
  final BookingService bookings;
  final OperationsSupport ops;
  final Clock clock;

  DailyService(
      Store db,
      Actors actors,
      Catalog catalog,
      CalendarService calendar,
      BookingService bookings,
      OperationsSupport ops,
      Clock clock) {
    this.db = db;
    this.actors = actors;
    this.catalog = catalog;
    this.calendar = calendar;
    this.bookings = bookings;
    this.ops = ops;
    this.clock = clock;
  }

  /**
   * 校验目标时间和位置后原地更新预约，并保留改约历史。
   * 旧、新资源编号排序后加锁，降低相反方向改约的锁顺序冲突；任何校验失败都发生在更新原预约之前。
   */
  Object reschedule(long user, String id, Map<String, Object> body) {
    var snapshot = db.required("SELECT * FROM bookings WHERE id=?", id);
    if (Api.num(snapshot, "user_id") != user) throw OperationsSupport.owner();
    String target = Api.text(body, "resourceId", 64);
    var resource = catalog.resource(target);
    // 旧、新资源按编号统一顺序加锁，避免两个相反方向的改约请求分别先占住各自旧资源。
    for (String key : new TreeSet<>(List.of(Api.str(snapshot, "resource_id"), target)))
      db.required("SELECT id FROM resources WHERE id=? FOR UPDATE", key);
    var old = db.required("SELECT * FROM bookings WHERE id=? FOR UPDATE", id);
    long a = OperationsSupport.time(body.get("startTime")),
        b = OperationsSupport.time(body.get("endTime"));
    if (!old.get("status").equals("booked") || clock.millis() >= Api.num(old, "start_at") - 300000)
      throw OperationsSupport.state("只有取消截止前的未签到预约可以改约");
    long people = resource.get("kind").equals("room") ? Api.number(body.get("people")) : 1;
    if (people < (resource.get("kind").equals("room") ? 2 : 1)
        || people > Api.num(resource, "capacity")) throw Api.fail(400, "人数超出容量");
    var start = Instant.ofEpochMilli(a).atZone(Catalog.ZONE);
    var end = Instant.ofEpochMilli(b).atZone(Catalog.ZONE);
    if (!start.toLocalDate().equals(end.toLocalDate()) || a % 60000 != 0 || b % 60000 != 0)
      throw Api.fail(400, "预约需在同日且精确到分钟");
    var issue =
        calendar.issue(
            target,
            start.toLocalDate().toString(),
            start.toLocalTime().toString(),
            end.toLocalTime().toString(),
            clock.millis());
    if (issue != null) throw new Api.Failure(400, "INVALID_TIME_RANGE", Api.str(issue, "reason"));
    if (db.one("SELECT resource_id FROM closures WHERE resource_id=?", target) != null)
      throw OperationsSupport.state("目标位置已关闭，原预约保留");
    if (db.count(
            "SELECT COUNT(*) FROM space_waitlist WHERE resource_id=? AND status='WAITING' AND"
                + " start_at<? AND end_at>?",
            target,
            b,
            a)
        > 0) throw OperationsSupport.state("目标时段有候补队列，原预约保留");
    if (db.count(
            "SELECT COUNT(*) FROM bookings WHERE id<>? AND status IN ('booked','checked_in') AND"
                + " start_at<? AND end_at>? AND (resource_id=? OR user_id=?)",
            id,
            b,
            a,
            target,
            user)
        > 0) throw new Api.Failure(409, "INSUFFICIENT_AVAILABILITY", "目标时间已占用，原预约保留");
    // 所有目标校验通过后才写改约历史和更新原预约；异常不会提前释放原位置。
    db.insert(
        "INSERT INTO"
            + " booking_changes(booking_id,old_resource,old_start,old_end,new_resource,new_start,new_end,actor_id,created_at)"
            + " VALUES(?,?,?,?,?,?,?,?,?)",
        id,
        old.get("resource_id"),
        old.get("start_at"),
        old.get("end_at"),
        target,
        a,
        b,
        user,
        clock.millis());
    db.exec(
        "UPDATE bookings SET resource_id=?,start_at=?,end_at=?,planned_end_at=?,people=? WHERE"
            + " id=?",
        target,
        a,
        b,
        b,
        people,
        id);
    ops.notify(
        user,
        "booking.rescheduled:" + id + ":" + a + ":" + target,
        "改约成功",
        "预约已改为 " + resource.get("code") + "，请查看最新时间。",
        "#mine");
    return bookings.view(db.required("SELECT * FROM bookings WHERE id=?", id));
  }

  // 提前结束由上层事务包装调用；本方法先锁资源再读取最新预约状态。
  /**
   * 将正在使用且属于当前用户的预约提前结束，释放剩余时段。
   * 保留原计划结束时间，并将实际结束来源记录为 USER，供统计和庄园成长区分使用事实。
   */
  Object endEarly(long user, String id) {
    var snap = db.required("SELECT * FROM bookings WHERE id=?", id);
    if (Api.num(snap, "user_id") != user) throw OperationsSupport.owner();
    db.required("SELECT id FROM resources WHERE id=? FOR UPDATE", snap.get("resource_id"));
    var row = db.required("SELECT * FROM bookings WHERE id=? FOR UPDATE", id);
    long now = clock.millis();
    if (!row.get("status").equals("checked_in")
        || now < Api.num(row, "start_at")
        || now >= Api.num(row, "end_at")) throw OperationsSupport.state("只有正在使用的预约可以提前结束");
    db.exec(
        "UPDATE bookings SET"
            + " status='completed',planned_end_at=COALESCE(planned_end_at,end_at),usage_end_at=?,usage_end_source='USER',end_at=?,ended_at=?"
            + " WHERE id=?",
        now,
        now,
        now,
        id);
    ops.notify(user, "booking.ended:" + id, "预约已提前结束", "剩余时段已释放，感谢及时释放位置。", "#mine");
    return bookings.view(db.required("SELECT * FROM bookings WHERE id=?", id));
  }

  /**
   * 分页读取当前用户通知，转换创建及已读时间字段。
   */
  Object notifications(long user, int page, int size) {
    var p = OperationsSupport.paging(page, size);
    var rows =
        db.list(
            "SELECT id,title,body,href,created_at,read_at FROM notifications WHERE user_id=? ORDER"
                + " BY created_at DESC,id DESC LIMIT ? OFFSET ?",
            user,
            p.size(),
            p.offset());
    for (var row : rows) {
      row.put("createdAt", OperationsSupport.iso(row.remove("created_at")));
      row.put("readAt", OperationsSupport.iso(row.remove("read_at")));
    }
    return OperationsSupport.page(
        rows, db.count("SELECT COUNT(*) FROM notifications WHERE user_id=?", user), p);
  }

  /**
   * 校验通知归属并标记已读；COALESCE 保留第一次已读时间。
   */
  Object read(long user, long id) {
    var row = db.required("SELECT user_id FROM notifications WHERE id=?", id);
    if (Api.num(row, "user_id") != user) throw OperationsSupport.owner();
    db.exec("UPDATE notifications SET read_at=COALESCE(read_at,?) WHERE id=?", clock.millis(), id);
    return Api.map("id", id, "read", true);
  }

  /**
   * 聚合当前用户未读数量、有效预约和待处理借阅，供日常工作区展示。
   */
  Object todos(long user) {
    var bookings =
        db.list(
            "SELECT id,resource_id AS resourceId,start_at AS start,end_at AS end,status FROM"
                + " bookings WHERE user_id=? AND status IN ('booked','checked_in') AND end_at>?"
                + " ORDER BY start_at",
            user,
            clock.millis());
    for (var r : bookings) {
      r.put("start", OperationsSupport.iso(r.get("start")));
      r.put("end", OperationsSupport.iso(r.get("end")));
    }
    var loans =
        db.list(
            "SELECT l.id,b.title,l.status,l.pickup_by AS pickupBy,l.due_at AS dueAt FROM"
                + " library_loans l JOIN library_books b ON b.id=l.book_id WHERE l.user_id=? AND"
                + " l.status IN ('requested','borrowed','returning') ORDER BY"
                + " COALESCE(l.due_at,l.pickup_by)",
            user);
    for (var r : loans) {
      r.put("pickupBy", OperationsSupport.iso(r.get("pickupBy")));
      r.put("dueAt", OperationsSupport.iso(r.get("dueAt")));
    }
    return Api.map(
        "unread",
        db.count("SELECT COUNT(*) FROM notifications WHERE user_id=? AND read_at IS NULL", user),
        "bookings",
        bookings,
        "loans",
        loans);
  }

  /**
   * 仅管理员可查看可授权账号及其当前工作人员权限。
   */
  Object staff() {
    actors.admin();
    return db
        .list(
            "SELECT id,account,name,role FROM users WHERE password NOT LIKE '!disabled:%' ORDER BY"
                + " id")
        .stream()
        .map(
            u -> {
              u.put("permissions", actors.permissions(u));
              return u;
            })
        .toList();
  }

  /**
   * 由管理员替换目标用户的细分权限，并记录审计及通知。
   * 权限只能来自预定义集合；系统管理员的角色权限不能通过此入口改写。
   */
  Object grant(long actor, long user, Map<String, Object> body) {
    actors.admin();
    db.userLock(user);
    var row = db.required("SELECT * FROM users WHERE id=?", user);
    if ("admin".equals(row.get("role"))) throw Api.fail(400, "系统管理员权限不能通过工作人员授权修改");
    if (!(body.get("permissions") instanceof List<?> requested)
        || requested.stream()
            .anyMatch(p -> !(p instanceof String) || !Actors.PERMISSIONS.contains(p)))
      throw Api.fail(400, "权限列表无效");
    var wanted = new TreeSet<String>();
    requested.forEach(p -> wanted.add((String) p));
    if (actors.permissions(row).equals(wanted)) return actors.view(row);
    db.exec("DELETE FROM staff_permissions WHERE user_id=?", user);
    for (String p : wanted)
      db.exec("INSERT INTO staff_permissions VALUES(?,?,?,?)", user, p, actor, clock.millis());
    db.audit(actor, "staff.permissions", user, String.join(",", wanted), clock.millis());
    ops.notify(
        user,
        "staff:" + clock.millis(),
        "工作人员权限已更新",
        wanted.isEmpty() ? "你的工作人员授权已撤回。" : "已授予：" + String.join("、", wanted),
        "#operations");
    return actors.view(row);
  }

  /**
   * 定时扫描即将开始的预约与临近取书或归还期限的借阅。
   * 通知使用稳定事件键去重，重复扫描不会为同一提醒反复创建记录。
   */
  @Scheduled(fixedDelay = 60000, initialDelay = 30000)
  public void reminders() {
    long now = clock.millis();
    for (var b :
        db.list(
            "SELECT * FROM bookings WHERE status='booked' AND start_at>? AND start_at<=?",
            now,
            now + 1800000))
      ops.notify(
          Api.num(b, "user_id"),
          "reminder.booking:" + b.get("id") + ":" + b.get("start_at"),
          "预约即将开始",
          "请按预约时间到馆，座位需扫码签到。",
          "#mine");
    for (var l :
        db.list(
            "SELECT l.*,b.title FROM library_loans l JOIN library_books b ON b.id=l.book_id WHERE"
                + " (l.status='requested' AND l.pickup_by>? AND l.pickup_by<=?) OR (l.status IN"
                + " ('borrowed','returning') AND l.due_at<=?)",
            now,
            now + 86400000,
            now + 3 * 86400000))
      ops.notify(
          Api.num(l, "user_id"),
          "reminder.loan:" + l.get("id") + ":" + l.get("status"),
          "借阅待办提醒",
          l.get("title") + "：" + (l.get("status").equals("requested") ? "请留意取书截止时间。" : "请留意应还日期。"),
          "#library");
  }
}
