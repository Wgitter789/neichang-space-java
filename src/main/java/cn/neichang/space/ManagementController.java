package cn.neichang.space;

import com.google.zxing.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
class ManagementController {
  final ManagementService service;

  ManagementController(ManagementService service) {
    this.service = service;
  }

  @GetMapping("/bookings")
  Object list(@RequestParam(defaultValue = "0") int archived) {
    return service.list(archived);
  }

  @GetMapping("/occupancy")
  Object occupancy(@RequestParam String resourceId) {
    return service.occupancy(resourceId);
  }

  @PostMapping("/bookings/{id}/{action:release|delete|restore}")
  Object action(
      @PathVariable String id, @PathVariable String action, @RequestBody Map<String, Object> body) {
    return service.action(id, action, body);
  }

  @PostMapping("/closure")
  Object closure(@RequestBody Map<String, Object> body) {
    return service.closure(body);
  }

  @GetMapping("/audit")
  Object audit() {
    return service.audit();
  }

  @PostMapping("/seat-tag")
  Object tag(@RequestBody Map<String, Object> body) throws Exception {
    return service.tag(body);
  }
}
