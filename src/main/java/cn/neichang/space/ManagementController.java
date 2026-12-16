package cn.neichang.space;

import com.google.zxing.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

/**
 * 空间管理与审计接口入口。
 * 提供预约管理、占用查询、位置关闭和座位二维码标签操作，权限与事务规则集中在服务中。
 */
@RestController
@RequestMapping("/api/admin")
class ManagementController {
  final ManagementService service;

  ManagementController(ManagementService service) {
    this.service = service;
  }

  /**
   * 查询管理范围的预约记录。
   */
  @GetMapping("/bookings")
  Object list(@RequestParam(defaultValue = "0") int archived) {
    return service.list(archived);
  }

  /**
   * 查询指定位置的有效占用。
   */
  @GetMapping("/occupancy")
  Object occupancy(@RequestParam String resourceId) {
    return service.occupancy(resourceId);
  }

  /**
   * 释放、归档或恢复预约。
   */
  @PostMapping("/bookings/{id}/{action:release|delete|restore}")
  Object action(
      @PathVariable String id, @PathVariable String action, @RequestBody Map<String, Object> body) {
    return service.action(id, action, body);
  }

  /**
   * 关闭或恢复位置。
   */
  @PostMapping("/closure")
  Object closure(@RequestBody Map<String, Object> body) {
    return service.closure(body);
  }

  /**
   * 查询管理审计日志。
   */
  @GetMapping("/audit")
  Object audit() {
    return service.audit();
  }

  /**
   * 生成座位签到二维码标签。
   */
  @PostMapping("/seat-tag")
  Object tag(@RequestBody Map<String, Object> body) throws Exception {
    return service.tag(body);
  }
}
