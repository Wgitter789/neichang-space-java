package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

/**
 * 候补、工单与服务中心接口。
 * 取得当前用户后委托各服务，写操作通过 OperationsSupport 提供事务和按需的幂等键处理。
 */
@RestController
@RequestMapping("/api/space")
class ServiceController {
  final Actors actors;
  final OperationsSupport ops;
  final WaitlistService waits;
  final TicketService tickets;
  final ReportService reports;
  final SpaceWaitlistService spaces;

  ServiceController(
      Actors actors,
      OperationsSupport ops,
      WaitlistService waits,
      TicketService tickets,
      ReportService reports,
      SpaceWaitlistService spaces) {
    this.actors = actors;
    this.ops = ops;
    this.waits = waits;
    this.tickets = tickets;
    this.reports = reports;
    this.spaces = spaces;
  }

  /**
   * 读取本人的空间候补记录。
   */
  @GetMapping("/space-waitlist")
  Object spaces() {
    return Api.ok(spaces.list(actors.id()));
  }

  /**
   * 加入空间自动预约候补。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/space-waitlist")
  Object spaceJoin(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long user = actors.id();
    return ops.mutate(user, key, "space.wait.join", body, true, 201, () -> spaces.join(user, body));
  }

  /**
   * 取消本人的空间候补。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/space-waitlist/{id}/cancel")
  Object spaceCancel(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key) {
    long user = actors.id();
    return ops.mutate(
        user, key, "space.wait.cancel:" + id, Map.of(), false, 200, () -> spaces.cancel(user, id));
  }

  /**
   * 读取本人的图书候补记录。
   */
  @GetMapping("/waitlist")
  Object waits() {
    return Api.ok(waits.list(actors.id()));
  }

  /**
   * 加入图书候补。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/waitlist")
  Object join(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long user = actors.id();
    return ops.mutate(
        user,
        key,
        "waitlist.join",
        body,
        true,
        201,
        () -> waits.join(user, Api.number(body.get("bookId"))));
  }

  /**
   * 取消本人的图书候补。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/waitlist/{id}/cancel")
  Object cancel(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key) {
    long user = actors.id();
    return ops.mutate(
        user, key, "waitlist.cancel:" + id, Map.of(), false, 200, () -> waits.cancel(user, id));
  }

  /**
   * 分页读取本人或管理范围工单。
   */
  @GetMapping("/tickets")
  Object tickets(
      @RequestParam(defaultValue = "false") boolean staff,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "10") int size) {
    return Api.ok(tickets.list(actors.id(), staff, page, size));
  }

  /**
   * 查看工单及处理进度。
   */
  @GetMapping("/tickets/{id}")
  Object ticket(@PathVariable long id) {
    return Api.ok(tickets.detail(actors.id(), id));
  }

  /**
   * 创建服务工单。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/tickets")
  Object create(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long user = actors.id();
    return ops.mutate(
        user, key, "ticket.create", body, true, 201, () -> tickets.create(user, body));
  }

  /**
   * 更新工单处理进度。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/tickets/{id}/events")
  Object update(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long user = actors.id();
    return ops.mutate(
        user, key, "ticket.update:" + id, body, false, 200, () -> tickets.update(user, id, body));
  }

  /**
   * 读取本人的论坛处理反馈。
   */
  @GetMapping("/forum-feedback")
  Object feedback() {
    return Api.ok(tickets.forum(actors.id()));
  }

  /**
   * 读取指定时间范围的运营报告。
   */
  @GetMapping("/reports")
  Object reports(@RequestParam String startTime, @RequestParam String endTime) {
    return Api.ok(
        reports.report(OperationsSupport.time(startTime), OperationsSupport.time(endTime)));
  }
}
