package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

/**
 * 日常运营接口集合。
 * 提供通知、待办、开放日历、改约、提前结束以及工作人员授权等入口；写操作按接口要求进入事务与幂等包装。
 */
@RestController
@RequestMapping("/api/space")
class DailyController {
  final DailyService service;
  final CalendarService calendar;
  final Actors actors;
  final OperationsSupport ops;

  DailyController(
      DailyService service, CalendarService calendar, Actors actors, OperationsSupport ops) {
    this.service = service;
    this.calendar = calendar;
    this.actors = actors;
    this.ops = ops;
  }

  /**
   * 分页读取本人通知。
   */
  @GetMapping("/notifications")
  Object notifications(
      @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) {
    return Api.ok(service.notifications(actors.id(), page, size));
  }

  /**
   * 将本人通知标记已读。
   */
  @PostMapping("/notifications/{id}/read")
  Object read(@PathVariable long id) {
    return Api.ok(service.read(actors.id(), id));
  }

  /**
   * 读取本人预约和借阅待办。
   */
  @GetMapping("/todos")
  Object todos() {
    return Api.ok(service.todos(actors.id()));
  }

  /**
   * 返回空间资源目录。
   */
  @GetMapping("/resources")
  Object resources() {
    actors.current();
    return Api.ok(calendar.catalog.resources);
  }

  /**
   * 查询开放日历。
   */
  @GetMapping("/calendar")
  Object calendar(@RequestParam String startTime, @RequestParam String endTime) {
    return Api.ok(
        calendar.list(OperationsSupport.time(startTime), OperationsSupport.time(endTime)));
  }

  /**
   * 创建开放安排。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/calendar")
  Object create(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long actor = Api.num(actors.staff("space.manage"), "id");
    return ops.mutate(
        actor, key, "calendar.create", body, true, 201, () -> calendar.create(body, actor));
  }

  /**
   * 预览开放安排对预约的影响。
   */
  @PostMapping("/calendar/preview")
  Object preview(@RequestBody Map<String, Object> body) {
    return Api.ok(calendar.preview(body));
  }

  /**
   * 撤销开放安排。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/calendar/{id}/disable")
  Object disable(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key) {
    long actor = Api.num(actors.staff("space.manage"), "id");
    return ops.mutate(
        actor,
        key,
        "calendar.disable:" + id,
        Map.of(),
        false,
        200,
        () -> calendar.disable(id, actor));
  }

  /**
   * 修改本人预约的资源或时间。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/bookings/{id}/reschedule")
  Object reschedule(
      @PathVariable String id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long user = actors.id();
    return ops.mutate(
        user,
        key,
        "booking.reschedule:" + id,
        body,
        true,
        200,
        () -> service.reschedule(user, id, body));
  }

  /**
   * 提前结束本人正在使用的预约。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/bookings/{id}/end")
  Object end(
      @PathVariable String id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key) {
    long user = actors.id();
    return ops.mutate(
        user, key, "booking.end:" + id, Map.of(), false, 200, () -> service.endEarly(user, id));
  }

  /**
   * 查询工作人员及权限。
   */
  @GetMapping("/staff")
  Object staff() {
    return Api.ok(service.staff());
  }

  /**
   * 更新目标用户的工作人员权限。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/staff/{id}/permissions")
  Object grant(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long actor = Api.num(actors.admin(), "id");
    return ops.mutate(
        actor,
        key,
        "staff.permissions:" + id,
        body,
        false,
        200,
        () -> service.grant(actor, id, body));
  }
}
