package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/space/library")
class CirculationController {
  final CopyService copies;
  final ImportService imports;
  final Actors actors;
  final OperationsSupport ops;

  CirculationController(
      CopyService copies, ImportService imports, Actors actors, OperationsSupport ops) {
    this.copies = copies;
    this.imports = imports;
    this.actors = actors;
    this.ops = ops;
  }

  long staff() {
    return Api.num(actors.staff("library.manage"), "id");
  }

  @GetMapping("/copies")
  Object list(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "10") int size) {
    return Api.ok(copies.list(q, page, size));
  }

  @GetMapping("/copies/{id}")
  Object history(@PathVariable long id) {
    return Api.ok(copies.history(id));
  }

  @PostMapping("/copies/{id}/state")
  Object state(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long actor = staff();
    return ops.mutate(
        actor, key, "copy.state:" + id, body, false, 200, () -> copies.state(id, actor, body));
  }

  @PostMapping("/scan")
  Object scan(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long actor = staff();
    return ops.mutate(actor, key, "copy.scan", body, false, 200, () -> copies.scan(actor, body));
  }

  @PostMapping("/imports/preview")
  Object preview(@RequestBody Map<String, Object> body) {
    staff();
    return Api.ok(imports.preview(body));
  }

  @PostMapping("/imports")
  Object commit(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long actor = staff();
    return ops.mutate(
        actor, key, "books.import", body, true, 201, () -> imports.commit(actor, body));
  }
}
