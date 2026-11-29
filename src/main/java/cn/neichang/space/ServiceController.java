package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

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

  @GetMapping("/space-waitlist")
  Object spaces() {
    return Api.ok(spaces.list(actors.id()));
  }

  @PostMapping("/space-waitlist")
  Object spaceJoin(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long user = actors.id();
    return ops.mutate(user, key, "space.wait.join", body, true, 201, () -> spaces.join(user, body));
  }

  @PostMapping("/space-waitlist/{id}/cancel")
  Object spaceCancel(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key) {
    long user = actors.id();
    return ops.mutate(
        user, key, "space.wait.cancel:" + id, Map.of(), false, 200, () -> spaces.cancel(user, id));
  }

  @GetMapping("/waitlist")
  Object waits() {
    return Api.ok(waits.list(actors.id()));
  }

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

  @PostMapping("/waitlist/{id}/cancel")
  Object cancel(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key) {
    long user = actors.id();
    return ops.mutate(
        user, key, "waitlist.cancel:" + id, Map.of(), false, 200, () -> waits.cancel(user, id));
  }

  @GetMapping("/tickets")
  Object tickets(
      @RequestParam(defaultValue = "false") boolean staff,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "10") int size) {
    return Api.ok(tickets.list(actors.id(), staff, page, size));
  }

  @GetMapping("/tickets/{id}")
  Object ticket(@PathVariable long id) {
    return Api.ok(tickets.detail(actors.id(), id));
  }

  @PostMapping("/tickets")
  Object create(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long user = actors.id();
    return ops.mutate(
        user, key, "ticket.create", body, true, 201, () -> tickets.create(user, body));
  }

  @PostMapping("/tickets/{id}/events")
  Object update(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long user = actors.id();
    return ops.mutate(
        user, key, "ticket.update:" + id, body, false, 200, () -> tickets.update(user, id, body));
  }

  @GetMapping("/forum-feedback")
  Object feedback() {
    return Api.ok(tickets.forum(actors.id()));
  }

  @GetMapping("/reports")
  Object reports(@RequestParam String startTime, @RequestParam String endTime) {
    return Api.ok(
        reports.report(OperationsSupport.time(startTime), OperationsSupport.time(endTime)));
  }
}
