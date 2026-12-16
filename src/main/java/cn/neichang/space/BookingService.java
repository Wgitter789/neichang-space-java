package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/**
 * 预约创建、可用性计算及取消和签到规则。
 * 写操作结合用户锁、资源锁或预约行锁校验冲突；预约状态与签到时间共同决定可执行操作。
 */
@Service
class BookingService {
  final Store db;
  final Catalog catalog;
  final Clock clock;
  final CalendarService calendar;
  final OperationsSupport ops;

  BookingService(
      Store db, Catalog catalog, Clock clock, CalendarService calendar, OperationsSupport ops) {
    this.db = db;
    this.catalog = catalog;
    this.clock = clock;
    this.calendar = calendar;
    this.ops = ops;
  }

  /**
   * 推进到期预约状态。
   * 开始 20 分钟仍未签到的预约标记为 missed；到达结束时间的已签到预约标记为 completed，并记录计划结束作为有效使用终点。
   */
  @Scheduled(fixedDelay = 10000)
  public void settle() {
    long now = clock.millis();
    db.exec(
        "UPDATE bookings SET status='missed' WHERE status='booked' AND start_at+1200000<=?", now);
    db.exec("UPDATE bookings SET status='completed',usage_end_at=end_at,usage_end_source='SCHEDULED' WHERE status='checked_in' AND end_at<=?", now);
  }

  /**
   * 将预约记录转换为页面视图，按当前时间计算取消、签到、改约和提前结束能力。
   * 时间字段以毫秒为基础；附加管理员释放原因和实际签到时间，供界面解释当前状态。
   */
  Map<String, Object> view(Map<String, Object> row) {
    // 视图中的操作开关随当前时间变化；客户端展示开关不能替代写操作时的再次校验。
    long now = clock.millis(), a = Api.num(row, "start_at");
    var resource = catalog.resource(Api.str(row, "resource_id"));
    String status = Api.str(row, "status");
    var result =
        Api.map(
            "id",
            row.get("id"),
            "resource",
            resource,
            "floor",
            catalog.byFloor.get(Api.str(resource, "floorId")),
            "start",
            a,
            "end",
            row.get("end_at"),
            "people",
            row.get("people"),
            "status",
            status,
            "name",
            row.get("name"),
            "canCancel",
            status.equals("booked") && now <= a - 300000,
            "canCheckIn",
            status.equals("booked") && now >= a - 300000 && now < a + 1200000,
            "checkInOpensAt",
            a - 300000,
            "checkInClosesAt",
            a + 1200000,
            "management",
            db.one(
                "SELECT reason,created_at AS processedAt FROM admin_audit WHERE"
                    + " action='booking.release' AND target=? ORDER BY id DESC LIMIT 1",
                row.get("id")));
    var check = db.one("SELECT checked_at FROM booking_checkins WHERE booking_id=?", row.get("id"));
    result.put("checkedInAt", check == null ? null : check.get("checked_at"));
    result.put("canReschedule", status.equals("booked") && now < a - 300000);
    result.put(
        "canEndEarly", status.equals("checked_in") && now >= a && now < Api.num(row, "end_at"));
    result.put("plannedEnd", row.get("planned_end_at"));
    result.put("endedAt", row.get("ended_at"));
    return result;
  }

  /**
   * 汇总指定楼层当天的资源状态与占用时间轴。
   * 区间相交使用 start < 对方结束且 end > 对方开始，因此首尾相接不算冲突；资源关闭和日历规则共同决定能否预约。
   */
  Map<String, Object> availability(String floorId, String date, String start, String end) {
    settle();
    if (!catalog.byFloor.containsKey(floorId)) throw Api.fail(404, "楼层不存在");
    var floor = new LinkedHashMap<>(catalog.byFloor.get(floorId));
    long a = Catalog.at(date, start), b = Catalog.at(date, end), day = Catalog.at(date, "00:00");
    var issue = catalog.issue(date, start, end, floor, clock.millis());
    // 先取当天有效占用，再逐资源判断所选时段是否重叠，并生成分钟刻度的 busy 区间。
    var occupied =
        db.list(
            "SELECT * FROM bookings WHERE status IN ('booked','checked_in') AND start_at<? AND"
                + " end_at>?",
            day + 86400000,
            day);
    List<Object> items = new ArrayList<>();
    for (var r : catalog.resources) {
      if (!floorId.equals(r.get("floorId"))) continue;
      var item = new LinkedHashMap<>(r);
      var closed = db.one("SELECT reason FROM closures WHERE resource_id=?", r.get("id"));
      boolean conflict =
          occupied.stream()
              .anyMatch(
                  x ->
                      x.get("resource_id").equals(r.get("id"))
                          && Api.num(x, "start_at") < b
                          && Api.num(x, "end_at") > a);
      var itemIssue = calendar.issue(Api.str(r, "id"), date, start, end, clock.millis());
      item.putAll(
          closed != null
              ? Api.map("state", "closed", "reason", closed.get("reason"))
              : itemIssue != null
                  ? itemIssue
                  : Api.map(
                      "state",
                      conflict ? "occupied" : "available",
                      "reason",
                      conflict ? "这段时间已有预约" : "所选时段全程可约"));
      item.put("closed", closed != null);
      item.put(
          "busy",
          occupied.stream()
              .filter(x -> x.get("resource_id").equals(r.get("id")))
              .map(
                  x ->
                      Api.map(
                          "start",
                          Math.max(0, (Api.num(x, "start_at") - day) / 60000),
                          "end",
                          Math.min(1440, (Api.num(x, "end_at") - day) / 60000)))
              .toList());
      items.add(item);
    }
    if (items.stream()
        .anyMatch(i -> Set.of("available", "occupied").contains(((Map<?, ?>) i).get("state"))))
      issue = null;
    String timelineOpen = Api.str(floor, "open"), timelineClose = Api.str(floor, "close");
    for (var event :
        db.list(
            "SELECT * FROM opening_events WHERE disabled_at IS NULL AND kind='OPEN_WINDOW' AND"
                + " start_at<? AND end_at>?",
            day + 86400000,
            day)) {
      boolean applies =
          event.get("scope_type").equals("all")
              || event.get("scope_type").equals("floor") && event.get("scope_id").equals(floorId)
              || event.get("scope_type").equals("resource")
                  && catalog.resources.stream()
                      .anyMatch(
                          r ->
                              r.get("floorId").equals(floorId)
                                  && r.get("id").equals(event.get("scope_id")));
      if (applies) {
        String
            s =
                java.time.Instant.ofEpochMilli(Api.num(event, "start_at"))
                    .atZone(Catalog.ZONE)
                    .toLocalTime()
                    .toString(),
            e =
                java.time.Instant.ofEpochMilli(Api.num(event, "end_at"))
                    .atZone(Catalog.ZONE)
                    .toLocalTime()
                    .toString();
        if (s.compareTo(timelineOpen) < 0) timelineOpen = s;
        if (e.compareTo(timelineClose) > 0) timelineClose = e;
      }
    }
    floor.put("timelineOpen", timelineOpen);
    floor.put("timelineClose", timelineClose);
    return Api.map(
        "floor",
        floor,
        "date",
        date,
        "start",
        start,
        "end",
        end,
        "items",
        items,
        "now",
        clock.millis(),
        "issue",
        issue);
  }

  /**
   * 在事务内创建预约，并处理相同 requestKey 的重复提交。
   * 先锁用户，再锁资源；同键同参数返回原预约，同键不同参数报冲突。随后检查候补优先权、开放规则、资源占用和个人时段冲突。
   */
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Object reserve(long user, Map<String, Object> body) {
    String resourceId = Api.text(body, "resourceId", 64),
        date = Api.text(body, "date", 10),
        start = Api.text(body, "start", 5),
        end = Api.text(body, "end", 5),
        key = Api.text(body, "requestKey", 80);
    if (!key.matches("[\\w-]{16,80}")) throw Api.fail(400, "请求编号无效");
    var resource = catalog.resource(resourceId);
    long a = Catalog.at(date, start), b = Catalog.at(date, end);
    long people = "room".equals(resource.get("kind")) ? Api.number(body.get("people")) : 1;
    if (people < (resource.get("kind").equals("room") ? 2 : 1)
        || people > Api.num(resource, "capacity")) throw Api.fail(400, "人数超出容量");
    // 固定先锁用户再锁资源，使同一用户的额度检查及同一资源的占用检查在事务内串行进行。
    db.userLock(user);
    db.required("SELECT id FROM resources WHERE id=? FOR UPDATE", resourceId);
    settle();
    // 幂等检查放在实际冲突检查之前：重复提交同一预约返回既有结果，不被自身占用误判为冲突。
    var previous = db.one("SELECT * FROM bookings WHERE user_id=? AND request_key=?", user, key);
    if (previous != null) {
      if (resourceId.equals(previous.get("resource_id"))
          && a == Api.num(previous, "start_at")
          && b == Api.num(previous, "end_at")
          && people == Api.num(previous, "people")) return view(previous);
      throw new Api.Failure(409, "KEY_CONFLICT", "请求编号已用于不同预约");
    }
    // 正常预约不能抢占已有候补的优先权；候补分配需携带匹配的队首编号和用户。
    var waiting =
        db.one(
            "SELECT id,user_id FROM space_waitlist WHERE resource_id=? AND status='WAITING' AND"
                + " start_at<? AND end_at>? ORDER BY id LIMIT 1",
            resourceId,
            b,
            a);
    if (waiting != null
        && (!(body.get("waitlistId") instanceof Number waitId)
            || waitId.longValue() != Api.num(waiting, "id")
            || user != Api.num(waiting, "user_id"))) throw Api.fail(409, "该时段有候补队列，空位将按排队顺序分配");
    var issue = calendar.issue(resourceId, date, start, end, clock.millis());
    if (issue != null) throw Api.fail(400, Api.str(issue, "reason"));
    if (db.one("SELECT resource_id FROM closures WHERE resource_id=?", resourceId) != null)
      throw new Api.Failure(409, "SEAT_CHANGED", "位置现已关闭");
    if (db.count(
            "SELECT COUNT(*) FROM bookings WHERE resource_id=? AND status IN"
                + " ('booked','checked_in') AND start_at<? AND end_at>?",
            resourceId,
            b,
            a)
        > 0) throw new Api.Failure(409, "SEAT_CHANGED", "该位置已被预约");
    if (db.count(
            "SELECT COUNT(*) FROM bookings WHERE user_id=? AND status IN ('booked','checked_in')"
                + " AND start_at<? AND end_at>?",
            user,
            b,
            a)
        > 0) throw new Api.Failure(409, "OWN_BOOKING", "你在该时段已有预约");
    String id = UUID.randomUUID().toString();
    db.exec(
        "INSERT INTO"
            + " bookings(id,resource_id,user_id,start_at,end_at,people,status,created_at,request_key)"
            + " VALUES(?,?,?,?,?,?,'booked',?,?)",
        id,
        resourceId,
        user,
        a,
        b,
        people,
        clock.millis(),
        key);
    db.exec("UPDATE bookings SET planned_end_at=end_at WHERE id=?", id);
    ops.notify(
        user, "booking.created:" + id, "预约已确认", resource.get("code") + " 的预约已生效，请按时到馆签到。", "#mine");
    return view(db.required("SELECT * FROM bookings WHERE id=?", id));
  }

  /**
   * 在事务内取消自己的预约或完成签到。
   * 通过用户与预约行锁读取最新状态；取消与签到各受时间窗口约束，座位签到必须来自扫码入口，重复成功操作返回当前视图。
   */
  @Transactional
  public Object action(long user, String id, String action, boolean scan) {
    db.userLock(user);
    settle();
    var row = db.required("SELECT * FROM bookings WHERE id=? AND user_id=? FOR UPDATE", id, user);
    var view = view(row);
    String status = Api.str(row, "status");
    if (action.equals("cancel")) {
      if (status.equals("cancelled")) return view;
      if (!Boolean.TRUE.equals(view.get("canCancel"))) throw Api.fail(409, "已超过取消期限");
      db.exec("UPDATE bookings SET status='cancelled' WHERE id=?", id);
    } else {
      if (catalog.resource(Api.str(row, "resource_id")).get("kind").equals("seat") && !scan)
        throw new Api.Failure(409, "QR_REQUIRED", "请扫描座位二维码签到");
      if (status.equals("checked_in")) return view;
      if (!Boolean.TRUE.equals(view.get("canCheckIn"))) throw Api.fail(409, "不在签到时间内");
      db.exec("UPDATE bookings SET status='checked_in' WHERE id=?", id);
      db.exec(
          "INSERT INTO booking_checkins VALUES(?,?,?)",
          id,
          clock.millis(),
          scan ? "seat_qr" : "room");
    }
    return view(db.required("SELECT * FROM bookings WHERE id=?", id));
  }
}
