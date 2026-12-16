package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

/**
 * 工作人员办理实体单册流转与导入的接口。
 * 检查馆藏管理权限；涉及写入的操作通过 OperationsSupport 包装事务及幂等处理。
 */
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

  /**
   * 校验馆藏管理权限并取得操作者编号。
   */
  long staff() {
    return Api.num(actors.staff("library.manage"), "id");
  }

  /**
   * 分页查询实体单册。
   */
  @GetMapping("/copies")
  Object list(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "10") int size) {
    return Api.ok(copies.list(q, page, size));
  }

  /**
   * 查看实体单册流转历史。
   */
  @GetMapping("/copies/{id}")
  Object history(@PathVariable long id) {
    return Api.ok(copies.history(id));
  }

  /**
   * 办理单册状态或位置调整。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/copies/{id}/state")
  Object state(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long actor = staff();
    return ops.mutate(
        actor, key, "copy.state:" + id, body, false, 200, () -> copies.state(id, actor, body));
  }

  /**
   * 按条码办理取书或归还。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/scan")
  Object scan(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long actor = staff();
    return ops.mutate(actor, key, "copy.scan", body, false, 200, () -> copies.scan(actor, body));
  }

  /**
   * 校验并预览馆藏导入数据。
   */
  @PostMapping("/imports/preview")
  Object preview(@RequestBody Map<String, Object> body) {
    staff();
    return Api.ok(imports.preview(body));
  }

  /**
   * 提交馆藏批量导入。
   * 通过 OperationsSupport.mutate 进入事务与用户加锁流程，幂等键是否必需及首次响应状态以本入口传参为准。
   */
  @PostMapping("/imports")
  Object commit(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody Map<String, Object> body) {
    long actor = staff();
    return ops.mutate(
        actor, key, "books.import", body, true, 201, () -> imports.commit(actor, body));
  }
}
