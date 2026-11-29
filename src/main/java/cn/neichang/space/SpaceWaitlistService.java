package cn.neichang.space;

import java.time.*;
import java.util.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
class SpaceWaitlistService {
  final Store db;
  final Catalog catalog;
  final CalendarService calendar;
  final BookingService bookings;
  final OperationsSupport ops;
  final Clock clock;

  SpaceWaitlistService(
      Store db,
      Catalog catalog,
      CalendarService calendar,
      BookingService bookings,
      OperationsSupport ops,
      Clock clock) {
    this.db = db;
    this.catalog = catalog;
    this.calendar = calendar;
    this.bookings = bookings;
    this.ops = ops;
    this.clock = clock;
  }

  Object join(long user, Map<String, Object> body) {
    if (!Boolean.TRUE.equals(body.get("autoReserve"))) throw Api.fail(400, "请明确同意空位出现后自动预约");
    String resource = Api.text(body, "resourceId", 64);
    var r = catalog.resource(resource);
    long a = OperationsSupport.time(body.get("startTime")),
        b = OperationsSupport.time(body.get("endTime"));
    var start = Instant.ofEpochMilli(a).atZone(Catalog.ZONE);
    var end = Instant.ofEpochMilli(b).atZone(Catalog.ZONE);
    if (a % 60000 != 0 || b % 60000 != 0 || !start.toLocalDate().equals(end.toLocalDate()))
      throw Api.fail(400, "候补需在同日且精确到分钟");
    long people = r.get("kind").equals("room") ? Api.number(body.get("people")) : 1;
    if (people < (r.get("kind").equals("room") ? 2 : 1) || people > Api.num(r, "capacity"))
      throw Api.fail(400, "人数超出容量");
    var issue =
        calendar.issue(
            resource,
            start.toLocalDate().toString(),
            start.toLocalTime().toString(),
            end.toLocalTime().toString(),
            clock.millis());
    if (issue != null) throw Api.fail(400, Api.str(issue, "reason"));
    db.required("SELECT id FROM resources WHERE id=? FOR UPDATE", resource);
    if (db.one("SELECT resource_id FROM closures WHERE resource_id=?", resource) != null)
      throw OperationsSupport.state("位置已关闭");
    if (db.count(
            "SELECT COUNT(*) FROM bookings WHERE user_id=? AND status IN ('booked','checked_in')"
                + " AND start_at<? AND end_at>?",
            user,
            b,
            a)
        > 0) throw OperationsSupport.state("你在此时段已有预约");
    if (db.count(
            "SELECT COUNT(*) FROM bookings WHERE resource_id=? AND status IN"
                + " ('booked','checked_in') AND start_at<? AND end_at>?",
            resource,
            b,
            a)
        == 0) throw OperationsSupport.state("当前时段可直接预约");
    long id =
        db.insert(
            "INSERT INTO"
                + " space_waitlist(user_id,resource_id,start_at,end_at,people,status,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,'WAITING',?,?)",
            user,
            resource,
            a,
            b,
            people,
            clock.millis(),
            clock.millis());
    return Api.map("id", id, "status", "WAITING");
  }

  Object list(long user) {
    var rows =
        db.list("SELECT * FROM space_waitlist WHERE user_id=? ORDER BY id DESC LIMIT 100", user);
    for (var r : rows) {
      r.put("resourceId", r.remove("resource_id"));
      r.put("startTime", OperationsSupport.iso(r.remove("start_at")));
      r.put("endTime", OperationsSupport.iso(r.remove("end_at")));
      r.put("createdAt", OperationsSupport.iso(r.remove("created_at")));
      r.put("updatedAt", OperationsSupport.iso(r.remove("updated_at")));
    }
    return rows;
  }

  Object cancel(long user, long id) {
    var row = db.required("SELECT * FROM space_waitlist WHERE id=?", id);
    if (Api.num(row, "user_id") != user) throw OperationsSupport.owner();
    db.required("SELECT id FROM resources WHERE id=? FOR UPDATE", row.get("resource_id"));
    if (db.exec(
            "UPDATE space_waitlist SET status='CANCELLED',updated_at=? WHERE id=? AND"
                + " status='WAITING'",
            clock.millis(),
            id)
        != 1) throw OperationsSupport.state("候补已结束；若已预约请在我的预约处理");
    return Api.map("id", id, "status", "CANCELLED");
  }

  Object allocate(long user, long id) {
    var snap = db.required("SELECT * FROM space_waitlist WHERE id=?", id);
    String resource = Api.str(snap, "resource_id");
    db.required("SELECT id FROM resources WHERE id=? FOR UPDATE", resource);
    var row = db.required("SELECT * FROM space_waitlist WHERE id=? FOR UPDATE", id);
    if (!row.get("status").equals("WAITING")) return Map.of();
    long a = Api.num(row, "start_at"), b = Api.num(row, "end_at");
    if (a <= clock.millis() + 300000) {
      finish(user, id, "EXPIRED", "已到预约取消截止，候补结束");
      return Map.of();
    }
    var start = Instant.ofEpochMilli(a).atZone(Catalog.ZONE);
    var end = Instant.ofEpochMilli(b).atZone(Catalog.ZONE);
    var issue =
        calendar.issue(
            resource,
            start.toLocalDate().toString(),
            start.toLocalTime().toString(),
            end.toLocalTime().toString(),
            clock.millis());
    if (issue != null
        || db.one("SELECT resource_id FROM closures WHERE resource_id=?", resource) != null) {
      finish(user, id, "CANCELLED", issue == null ? "位置已关闭" : Api.str(issue, "reason"));
      return Map.of();
    }
    if (db.count(
            "SELECT COUNT(*) FROM bookings WHERE user_id=? AND status IN ('booked','checked_in')"
                + " AND start_at<? AND end_at>?",
            user,
            b,
            a)
        > 0) {
      finish(user, id, "INELIGIBLE", "你在候补时段已有预约，未重复预约");
      return Map.of();
    }
    if (db.count(
            "SELECT COUNT(*) FROM bookings WHERE resource_id=? AND status IN"
                + " ('booked','checked_in') AND start_at<? AND end_at>?",
            resource,
            b,
            a)
        > 0) return Map.of();
    if (db.count(
            "SELECT COUNT(*) FROM space_waitlist WHERE resource_id=? AND status='WAITING' AND id<?"
                + " AND start_at<? AND end_at>?",
            resource,
            id,
            b,
            a)
        > 0) return Map.of();
    var result =
        (Map<?, ?>)
            bookings.reserve(
                user,
                Api.map(
                    "resourceId",
                    resource,
                    "date",
                    start.toLocalDate().toString(),
                    "start",
                    start.toLocalTime().toString(),
                    "end",
                    end.toLocalTime().toString(),
                    "people",
                    row.get("people"),
                    "requestKey",
                    "waitlist-" + id + "-reservation",
                    "waitlistId",
                    id));
    db.exec(
        "UPDATE space_waitlist SET status='FULFILLED',booking_id=?,updated_at=? WHERE id=?",
        result.get("id"),
        clock.millis(),
        id);
    ops.notify(
        user,
        "space.wait.fulfilled:" + id,
        "预约候补成功",
        "已自动预约 " + resource + "，请查看时间并按时签到。",
        "#mine");
    return result;
  }

  void finish(long user, long id, String status, String reason) {
    db.exec(
        "UPDATE space_waitlist SET status=?,reason=?,updated_at=? WHERE id=?",
        status,
        reason,
        clock.millis(),
        id);
    ops.notify(user, "space.wait.ended:" + id, "预约候补已结束", reason, "#service");
  }

  @Scheduled(fixedDelay = 15000, initialDelay = 45000)
  public void process() {
    for (var row :
        db.list(
            "SELECT id,user_id FROM space_waitlist WHERE status='WAITING' ORDER BY id LIMIT 500")) {
      long user = Api.num(row, "user_id"), id = Api.num(row, "id");
      try {
        ops.mutate(
            user, null, "space.wait.allocate", Map.of(), false, 200, () -> allocate(user, id));
      } catch (org.springframework.dao.TransientDataAccessException e) {
        org.slf4j.LoggerFactory.getLogger(getClass()).warn("预约候补分配暂缓 id={}", id);
      }
    }
  }
}
