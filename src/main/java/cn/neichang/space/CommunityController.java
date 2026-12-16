package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

/**
 * 论坛、举报与反馈的 HTTP 接口。
 * 负责接收查询和操作参数，具体身份校验、内容状态与审核规则交由 CommunityService。
 */
@RestController
@RequestMapping("/api")
class CommunityController {
  final CommunityService service;

  CommunityController(CommunityService service) {
    this.service = service;
  }

  /**
   * 分页检索论坛帖子。
   */
  @GetMapping("/forum/posts")
  Object list(
      @RequestParam(defaultValue = "") String category,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "") String q) {
    return service.list(category, page, q);
  }

  /**
   * 创建论坛帖子。
   */
  @PostMapping("/forum/posts")
  Object create(@RequestBody Map<String, Object> body) {
    return service.create(body);
  }

  /**
   * 读取帖子详情与评论分页。
   */
  @GetMapping("/forum/posts/{id}")
  Object detail(
      @PathVariable long id,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(required = false) Long replyId) {
    return service.detail(id, page, replyId);
  }

  /**
   * 发布评论或回复具体评论。
   */
  @PostMapping("/forum/posts/{id}/reply")
  Object reply(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return service.reply(id, body);
  }

  /**
   * 举报指定帖子。
   */
  @PostMapping("/forum/posts/{id}/report")
  Object report(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return service.report(id, body);
  }

  /**
   * 处理帖子或评论的删除与恢复。
   */
  @PostMapping("/forum/{kind:posts|replies}/{id}/{action:delete|restore}")
  Object deletion(
      @PathVariable String kind,
      @PathVariable long id,
      @PathVariable String action,
      @RequestBody Map<String, Object> body) {
    return service.deletion(kind, id, action, body);
  }

  /**
   * 查询已删除内容。
   */
  @GetMapping("/admin/deleted-posts")
  Object deleted() {
    return service.deleted();
  }

  /**
   * 查询论坛举报。
   */
  @GetMapping("/admin/forum-reports")
  Object reports() {
    return service.reports();
  }

  /**
   * 提交论坛举报审核结果。
   */
  @PostMapping("/admin/forum-reports/{id}")
  Object moderate(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return service.moderate(id, body);
  }

  /**
   * 提交用户反馈。
   */
  @PostMapping("/feedback")
  Object feedback(@RequestBody Map<String, Object> body) {
    return service.feedback(body);
  }

  /**
   * 读取可见反馈列表。
   */
  @GetMapping({"/feedback", "/admin/feedback"})
  Object feedbacks(jakarta.servlet.http.HttpServletRequest req) {
    return service.feedbacks(req);
  }

  /**
   * 处理用户反馈。
   */
  @PostMapping("/admin/feedback/{id}")
  Object resolve(@PathVariable long id, @RequestBody Map<String, Object> body) {
    return service.resolve(id, body);
  }
}
