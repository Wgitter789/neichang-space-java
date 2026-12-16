package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;

/**
 * 开放日历与临时关闭规则。
 * 支持全馆、楼层和单个资源范围；查询时按资源优先、楼层其次、全馆最后选取开放例外，并处理关闭区间。
 */
@Service
class CalendarService {
  final Store db;
  final Actors actors;
  final Catalog catalog;
  final OperationsSupport ops;
  final Clock clock;

  CalendarService(Store db, Actors actors, Catalog catalog, OperationsSupport ops, Clock clock) {
    this.db = db;
    this.actors = actors;
    this.catalog = catalog;
    this.ops = ops;
    this.clock = clock;
  }

  /**
   * 判断开放规则的范围是否覆盖指定资源。
   */
  boolean applies(Map<String, Object> event, Map<String, Object> resource) {
    return event.get("scope_type").equals("all")
        || event.get("scope_type").equals("floor")
            && event.get("scope_id").equals(resource.get("floorId"))
        || event.get("scope_type").equals("resource")
            && event.get("scope_id").equals(resource.get("id"));
  }

  /**
   * 查询与区间相交且尚未撤销的规则，按范围精细程度及新旧顺序排序。
   */
  List<Map<String, Object>> affecting(Map<String, Object> resource, long a, long b) {
    return db
        .list(
            "SELECT * FROM opening_events WHERE disabled_at IS NULL AND start_at<? AND end_at>?"
                + " ORDER BY CASE scope_type WHEN 'resource' THEN 0 WHEN 'floor' THEN 1 ELSE 2 END,"
                + " id DESC",
            b,
            a)
        .stream()
        .filter(e -> applies(e, resource))
        .toList();
  }

  /**
   * 先应用适用的开放窗口，再校验基础预约规则和临时关闭区间。
   * 返回 null 表示未发现日历层面的限制，资源永久关闭及预约占用仍由调用方检查。
   */
  Map<String, Object> issue(String resourceId, String date, String start, String end, long now) {
    var resource = catalog.resource(resourceId);
    long a = Catalog.at(date, start), b = Catalog.at(date, end), day = Catalog.at(date, "00:00");
    var floor = new LinkedHashMap<>(catalog.byFloor.get(Api.str(resource, "floorId")));
    var events = affecting(resource, day, day + 86400000);
    // affecting 已按资源、楼层、全馆和编号倒序排序，因此首个开放窗口就是当前优先规则。
    var opening = events.stream().filter(e -> e.get("kind").equals("OPEN_WINDOW")).findFirst();
    if (opening.isPresent()) {
      floor.put(
          "open",
          java.time.Instant.ofEpochMilli(Api.num(opening.get(), "start_at"))
              .atZone(Catalog.ZONE)
              .toLocalTime()
              .toString());
      floor.put(
          "close",
          java.time.Instant.ofEpochMilli(Api.num(opening.get(), "end_at"))
              .atZone(Catalog.ZONE)
              .toLocalTime()
              .toString());
    }
    var issue = catalog.issue(date, start, end, floor, now);
    if (issue != null) return issue;
    for (var e : events)
      if (e.get("kind").equals("CLOSE") && Api.num(e, "start_at") < b && Api.num(e, "end_at") > a)
        return Api.map("state", "closed", "reason", e.get("reason"));
    return null;
  }

  /**
   * 将全馆、楼层或资源范围展开为资源列表，并按编号排序。
   */
  List<Map<String, Object>> resources(String type, String id) {
    if (!Set.of("all", "floor", "resource").contains(type)) throw Api.fail(400, "开放日历范围无效");
    if (type.equals("resource")) return List.of(catalog.resource(id));
    if (type.equals("floor") && !catalog.byFloor.containsKey(id)) throw Api.fail(404, "楼层不存在");
    return catalog.resources.stream()
        .filter(r -> type.equals("all") || r.get("floorId").equals(id))
        .sorted(Comparator.comparing(r -> Api.str(r, "id")))
        .toList();
  }

  /**
   * 将日历数据库字段映射为对外字段，统一转换时间表示。
   */
  Map<String, Object> view(Map<String, Object> e) {
    return Api.map(
        "id",
        e.get("id"),
        "scopeType",
        e.get("scope_type"),
        "scopeId",
        e.get("scope_id"),
        "kind",
        e.get("kind"),
        "startTime",
        OperationsSupport.iso(e.get("start_at")),
        "endTime",
        OperationsSupport.iso(e.get("end_at")),
        "reason",
        e.get("reason"),
        "createdAt",
        OperationsSupport.iso(e.get("created_at")));
  }

  /**
   * 校验登录与查询区间后，返回相交且未撤销的日历安排。
   */
  Object list(long a, long b) {
    actors.current();
    if (a >= b || b - a > 366L * 86400000) throw Api.fail(400, "查询时间范围无效");
    return db
        .list(
            "SELECT * FROM opening_events WHERE disabled_at IS NULL AND start_at<? AND end_at>?"
                + " ORDER BY start_at,id",
            b,
            a)
        .stream()
        .map(this::view)
        .toList();
  }

  /**
   * 创建开放安排，并处理受到影响的有效预约。
   * 先锁定范围内资源再检查影响；存在冲突而未指定 force 时拒绝写入，强制处理则同步结束或取消预约并发送通知、记录审计。
   */
  Object create(Map<String, Object> body, long actor) {
    actors.staff("space.manage");
    String type = Api.text(body, "scopeType", 16),
        id = type.equals("all") ? "*" : Api.text(body, "scopeId", 64),
        kind = Api.text(body, "kind", 16),
        reason = Api.text(body, "reason", 200);
    long a = OperationsSupport.time(body.get("startTime")),
        b = OperationsSupport.time(body.get("endTime"));
    if (a >= b
        || b - a > 366L * 86400000
        || b <= clock.millis()
        || !Set.of("OPEN_WINDOW", "CLOSE").contains(kind))
      throw new Api.Failure(400, "INVALID_TIME_RANGE", "日历区间或类型无效");
    if (kind.equals("OPEN_WINDOW") && !Catalog.today(a).equals(Catalog.today(b)))
      throw Api.fail(400, "单日开放窗口不能跨日");
    var resources = resources(type, id);
    for (var r : resources)
      db.required("SELECT id FROM resources WHERE id=? FOR UPDATE", r.get("id"));
    List<Map<String, Object>> affected = new ArrayList<>();
    for (var r : resources)
      for (var booking :
          db.list(
              "SELECT * FROM bookings WHERE resource_id=? AND status IN ('booked','checked_in') AND"
                  + " end_at>?",
              r.get("id"),
              clock.millis())) {
        long s = Api.num(booking, "start_at"), e = Api.num(booking, "end_at");
        boolean conflict =
            kind.equals("CLOSE")
                ? s < b && e > a
                : Catalog.today(s).equals(Catalog.today(a)) && (s < a || e > b);
        if (conflict) affected.add(booking);
      }
    // 存在受影响的有效预约时先返回冲突，调用者明确强制处理后才创建规则及处理预约。
    if (!affected.isEmpty() && !Boolean.TRUE.equals(body.get("force")))
      throw new Api.Failure(
          409, "ACTIVE_REQUESTS_EXIST", "影响 " + affected.size() + " 条有效预约，请核对后确认处理");
    long event =
        db.insert(
            "INSERT INTO"
                + " opening_events(scope_type,scope_id,kind,start_at,end_at,reason,actor_id,created_at)"
                + " VALUES(?,?,?,?,?,?,?,?)",
            type,
            id,
            kind,
            a,
            b,
            reason,
            actor,
            clock.millis());
    // 强制调整结束已签到预约时标记管理员释放来源，供实际使用统计与庄园奖励识别。
    for (var row : affected) {
      String status = row.get("status").equals("checked_in") ? "completed" : "cancelled";
      if("checked_in".equals(row.get("status"))) db.exec("UPDATE bookings SET usage_end_at=?,usage_end_source='ADMIN_RELEASE' WHERE id=?",clock.millis(),row.get("id"));
      db.exec("UPDATE bookings SET status=? WHERE id=?", status, row.get("id"));
      db.audit(actor, "booking.release", row.get("id"), "开放安排调整：" + reason, clock.millis());
      ops.notify(
          Api.num(row, "user_id"),
          "calendar:" + event + ":" + row.get("id"),
          "预约受开放安排影响",
          reason + "。原预约已结束或取消，请重新选座。",
          "#mine");
    }
    db.audit(actor, "calendar.create", event, reason, clock.millis());
    return Api.map(
        "event",
        view(db.required("SELECT * FROM opening_events WHERE id=?", event)),
        "affected",
        affected.size());
  }

  /**
   * 只计算开放安排将影响哪些预约，供提交前查看，不写入日历或预约。
   */
  Object preview(Map<String, Object> body) {
    actors.staff("space.manage");
    String type = Api.text(body, "scopeType", 16),
        id = type.equals("all") ? "*" : Api.text(body, "scopeId", 64),
        kind = Api.text(body, "kind", 16);
    long a = OperationsSupport.time(body.get("startTime")),
        b = OperationsSupport.time(body.get("endTime"));
    if (a >= b || !Set.of("CLOSE", "OPEN_WINDOW").contains(kind)) throw Api.fail(400, "开放安排无效");
    var affected = new ArrayList<Map<String, Object>>();
    for (var r : resources(type, id))
      for (var booking :
          db.list(
              "SELECT b.*,u.name FROM bookings b JOIN users u ON u.id=b.user_id WHERE"
                  + " b.resource_id=? AND b.status IN ('booked','checked_in') AND b.end_at>?",
              r.get("id"),
              clock.millis())) {
        long start = Api.num(booking, "start_at"), end = Api.num(booking, "end_at");
        if (kind.equals("CLOSE")
            ? start < b && end > a
            : Catalog.today(start).equals(Catalog.today(a)) && (start < a || end > b))
          affected.add(
              Api.map(
                  "id",
                  booking.get("id"),
                  "name",
                  booking.get("name"),
                  "resourceId",
                  r.get("id"),
                  "startTime",
                  OperationsSupport.iso(start),
                  "endTime",
                  OperationsSupport.iso(end)));
      }
    return Api.map("affected", affected, "count", affected.size());
  }

  /**
   * 锁定规则及相关资源后标记撤销并写审计。
   * 撤销仅改变规则有效性，不自动恢复此前已取消或结束的预约。
   */
  Object disable(long id, long actor) {
    actors.staff("space.manage");
    var e = db.required("SELECT * FROM opening_events WHERE id=? FOR UPDATE", id);
    for (var r : resources(Api.str(e, "scope_type"), Api.str(e, "scope_id")))
      db.required("SELECT id FROM resources WHERE id=? FOR UPDATE", r.get("id"));
    if (db.exec(
            "UPDATE opening_events SET disabled_at=? WHERE id=? AND disabled_at IS NULL",
            clock.millis(),
            id)
        == 0) throw OperationsSupport.state("日历规则已撤销");
    db.audit(actor, "calendar.disable", id, "撤销开放例外，不恢复已取消预约", clock.millis());
    return Api.map("id", id, "disabled", true);
  }
}
