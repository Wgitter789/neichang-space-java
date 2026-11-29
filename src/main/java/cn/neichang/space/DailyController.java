package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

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

  @GetMapping("/notifications")
  Object notifications(
      @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "10") int size) {
    return Api.ok(service.notifications(actors.id(), page, size));
  }

  @PostMapping("/notifications/{id}/read")
  Object read(@PathVariable long id) {
    return Api.ok(service.read(actors.id(), id));
  }

  @GetMapping("/todos")
  Object todos() {
    return Api.ok(service.todos(actors.id()));
  }

  @GetMapping("/resources")
  Object resources() {
    actors.current();
    return Api.ok(calendar.catalog.resources);
  }

  @GetMapping("/calendar")
  Object calendar(@RequestParam String startTime, @RequestParam String endTime) {
    return Api.ok(
        calendar.list(OperationsSupport.time(startTime), OperationsSupport.time(endTime)));
  }

  @PostMapping("/calendar")
  Object create(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long actor = Api.num(actors.staff("space.manage"), "id");
    return ops.mutate(
        actor, key, "calendar.create", body, true, 201, () -> calendar.create(body, actor));
  }

  @PostMapping("/calendar/preview")
  Object preview(@RequestBody Map<String, Object> body) {
    return Api.ok(calendar.preview(body));
  }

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

  @PostMapping("/bookings/{id}/end")
  Object end(
      @PathVariable String id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key) {
    long user = actors.id();
    return ops.mutate(
        user, key, "booking.end:" + id, Map.of(), false, 200, () -> service.endEarly(user, id));
  }

  @GetMapping("/staff")
  Object staff() {
    return Api.ok(service.staff());
  }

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
