package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class CommunityController {
  final CommunityService service;

  CommunityController(CommunityService service) {
    this.service = service;
  }

  @GetMapping("/forum/posts")
  Object list(
      @RequestParam(defaultValue = "") String category,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "") String q) {
    return service.list(category, page, q);
  }

  @PostMapping("/forum/posts")
  Object create(@RequestBody Map<String, Object> body) {
    return service.create(body);
  }

  @GetMapping("/forum/posts/{id}")
  Object detail(
      @PathVariable long id,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(required = false) Long replyId) {
    return service.detail(id, page, replyId);
  }

  @PostMapping("/forum/posts/{id}/reply")
  Object reply(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return service.reply(id, body);
  }

  @PostMapping("/forum/posts/{id}/report")
  Object report(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return service.report(id, body);
  }

  @PostMapping("/forum/{kind:posts|replies}/{id}/{action:delete|restore}")
  Object deletion(
      @PathVariable String kind,
      @PathVariable long id,
      @PathVariable String action,
      @RequestBody Map<String, Object> body) {
    return service.deletion(kind, id, action, body);
  }

  @GetMapping("/admin/deleted-posts")
  Object deleted() {
    return service.deleted();
  }

  @GetMapping("/admin/forum-reports")
  Object reports() {
    return service.reports();
  }

  @PostMapping("/admin/forum-reports/{id}")
  Object moderate(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return service.moderate(id, body);
  }

  @PostMapping("/feedback")
  Object feedback(@RequestBody Map<String, Object> body) {
    return service.feedback(body);
  }

  @GetMapping({"/feedback", "/admin/feedback"})
  Object feedbacks(jakarta.servlet.http.HttpServletRequest req) {
    return service.feedbacks(req);
  }

  @PostMapping("/admin/feedback/{id}")
  Object resolve(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return service.resolve(id, body);
  }
}
