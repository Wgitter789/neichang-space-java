package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

/**
 * 学习空间配置、可用性、预约与签到接口。
 * 把资源目录、当前用户和预约服务组合成对外响应；座位二维码入口与普通预约操作分别处理。
 */
@RestController
@RequestMapping("/api")
class BookingController {
  final Store db;
  final Actors actors;
  final BookingService service;
  final Catalog catalog;
  final Clock clock;
  final boolean demo;
  final ContentCatalog content;
  final VerificationDelivery delivery;

  BookingController(
      Store db,
      Actors actors,
      BookingService service,
      Catalog catalog,
      Clock clock,
      @Value("${app.demo}") boolean demo,
      ContentCatalog content,
      VerificationDelivery delivery) {
    this.db = db;
    this.actors = actors;
    this.service = service;
    this.catalog = catalog;
    this.clock = clock;
    this.demo = demo;
    this.content = content;
    this.delivery = delivery;
  }

  /**
   * 返回用户、楼层、分类和预约策略配置。
   */
  @GetMapping("/config")
  Object config() {
    var user = actors.optional();
    long now = clock.millis();
    return Api.ok(
        Api.map(
            "user",
            user == null ? null : actors.view(user),
            "floors",
            catalog.floors,
            "contentCategories",
            content.data,
            "policy",
            Api.map(
                "minMinutes",
                30,
                "maxMinutes",
                240,
                "cancelBefore",
                5,
                "checkInBefore",
                5,
                "checkInAfter",
                20),
            "demo",
            demo,
            "today",
            Catalog.today(now).toString(),
            "lastDate",
            Catalog.lastDate(now),
            "suggestedDate",
            Catalog.today(now).plusDays(1).toString(),
            "now",
            now,
            "codeChannels",
            delivery.channels(demo)));
  }

  /**
   * 查询指定日期及时段的楼层可用性。
   */
  @GetMapping("/availability")
  Object availability(
      @RequestParam String floor,
      @RequestParam String date,
      @RequestParam String start,
      @RequestParam String end) {
    actors.current();
    return Api.ok(service.availability(floor, date, start, end));
  }

  /**
   * 读取当前用户的预约记录。
   */
  @GetMapping("/bookings")
  Object records() {
    long id = actors.id();
    service.settle();
    return Api.ok(
        db
            .list(
                "SELECT * FROM bookings WHERE user_id=? AND id NOT IN (SELECT booking_id FROM"
                    + " booking_archives) ORDER BY start_at DESC",
                id)
            .stream()
            .map(service::view)
            .toList());
  }

  /**
   * 提交当前用户的预约。
   */
  @PostMapping("/bookings")
  Object reserve(@RequestBody Map<String, Object> body) {
    return Api.created(service.reserve(actors.id(), body));
  }

  /**
   * 处理当前用户的预约取消或签到。
   */
  @PostMapping("/bookings/{id}/{action:cancel|check-in}")
  Object action(@PathVariable String id, @PathVariable String action) {
    return Api.ok(service.action(actors.id(), id, action, false));
  }

  /**
   * 解析座位二维码令牌并返回签到入口信息。
   */
  @GetMapping("/check-in/{token}")
  Object seat(@PathVariable String token) {
    actors.current();
    var tag = db.required("SELECT resource_id FROM seat_tags WHERE token=?", token);
    var item = catalog.resource(Api.str(tag, "resource_id"));
    return Api.ok(
        Api.map(
            "code",
            item.get("code"),
            "floor",
            catalog.byFloor.get(item.get("floorId")).get("floor")));
  }

  /**
   * 通过二维码令牌完成座位签到。
   */
  @PostMapping("/check-in/{token}")
  Object check(@PathVariable String token) {
    long user = actors.id();
    var tag = db.required("SELECT resource_id FROM seat_tags WHERE token=?", token);
    service.settle();
    var row =
        db.one(
            "SELECT * FROM bookings WHERE resource_id=? AND user_id=? AND status IN"
                + " ('booked','checked_in') AND start_at-300000<=? AND end_at>? ORDER BY start_at"
                + " LIMIT 1",
            tag.get("resource_id"),
            user,
            clock.millis(),
            clock.millis());
    if (row == null) throw new Api.Failure(409, "NO_CHECKIN_BOOKING", "当前没有属于你的可签到预约");
    return Api.ok(service.action(user, Api.str(row, "id"), "check-in", true));
  }
}
