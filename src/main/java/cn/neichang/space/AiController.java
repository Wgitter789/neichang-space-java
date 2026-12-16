package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

/**
 * 面向浏览器的 AI 统计、推荐与偏好接口。
 * 先检查当前账号权限，再调用确定性统计、推荐服务或 Python 工作流网关。
 */
@RestController
@RequestMapping("/api/ai")
class AiController {
  final Actors actors;
  final AnalyticsService analytics;
  final RecommendationService recommendations;
  final AiGateway gateway;

  AiController(
      Actors actors,
      AnalyticsService analytics,
      RecommendationService recommendations,
      AiGateway gateway) {
    this.actors = actors;
    this.analytics = analytics;
    this.recommendations = recommendations;
    this.gateway = gateway;
  }

  /**
   * 执行有权限约束的固定运营统计。
   */
  @PostMapping("/admin/statistics")
  Object statistics(@RequestBody Map<String, Object> body) {
    actors.staff("reports.view");
    return Api.ok(analytics.query(body));
  }

  /**
   * 执行管理员自然语言运营分析。
   */
  @PostMapping("/admin/analysis")
  Object analysis(@RequestBody Map<String, Object> body) {
    actors.staff("reports.view");
    return Api.ok(gateway.analyze(body));
  }

  /**
   * 为当前读者生成图书推荐。
   */
  @PostMapping("/user/recommendations")
  Object recommend(@RequestBody Map<String, Object> body) {
    actors.current();
    return Api.ok(gateway.recommend(body));
  }

  /**
   * 读取当前用户的长期偏好与收藏。
   */
  @GetMapping("/user/preferences")
  Object preferences() {
    return Api.ok(recommendations.preferences(actors.id()));
  }

  /**
   * 保存当前用户明确设置的长期偏好。
   */
  @PostMapping("/user/preferences")
  Object preferences(@RequestBody Map<String, Object> body) {
    return Api.ok(recommendations.savePreferences(actors.id(), body));
  }

  /**
   * 重置当前用户的推荐偏好。
   */
  @PostMapping("/user/preferences/reset")
  Object reset() {
    return Api.ok(recommendations.reset(actors.id()));
  }

  /**
   * 更新当前用户的收藏状态。
   */
  @PostMapping("/user/favorites")
  Object favorite(@RequestBody Map<String, Object> body) {
    if (!(body.get("selected") instanceof Boolean)) throw Api.fail(400, "selected 必须为布尔值");
    return Api.ok(
        recommendations.favorite(
            actors.id(),
            Api.number(body.get("bookId")),
            Boolean.TRUE.equals(body.get("selected"))));
  }

  /**
   * 记录当前用户的推荐反馈。
   */
  @PostMapping("/user/feedback")
  Object feedback(@RequestBody Map<String, Object> body) {
    return Api.ok(recommendations.feedback(actors.id(), body));
  }

  /**
   * 替换指定书目的主题标签，需要馆藏管理权限。
   */
  @PostMapping("/admin/book-tags")
  Object bookTags(@RequestBody Map<String, Object> body) {
    actors.staff("library.manage");
    return Api.ok(gateway.saveTags(body));
  }

  /**
   * 读取指定书目的主题标签，需要馆藏管理权限。
   */
  @GetMapping("/admin/book-tags")
  Object bookTags(@RequestParam long bookId) {
    actors.staff("library.manage");
    return Api.ok(gateway.tags(bookId));
  }
}

/**
 * 供 Python 工作流回调的内部数据接口。
 * 服务级认证由内部过滤链完成；每次调用仍需核验任务令牌，防止跨用户或跨 Agent 使用。
 */
@RestController
@RequestMapping("/internal/ai")
class AiInternalController {
  final AiAccess access;
  final AnalyticsService analytics;
  final RecommendationService recommendations;

  AiInternalController(
      AiAccess access, AnalyticsService analytics, RecommendationService recommendations) {
    this.access = access;
    this.analytics = analytics;
    this.recommendations = recommendations;
  }

  /**
   * 核验管理员任务令牌后执行确定性统计。
   */
  @PostMapping("/analytics/attendance")
  Object attendance(@RequestHeader(value = "X-AI-Task", required = false) String task,
                    @RequestBody Map<String,Object> body) {
    access.require(task, "admin");
    return Api.ok(analytics.attendance(body));
  }

  @PostMapping("/analytics/query")
  Object statistics(
      @RequestHeader(value = "X-AI-Task", required = false) String task,
      @RequestBody Map<String, Object> body) {
    access.require(task, "admin");
    return Api.ok(analytics.query(body));
  }

  /**
   * 核验读者任务令牌并使用绑定用户计算推荐。
   */
  @PostMapping("/recommendations/compute")
  Object recommend(
      @RequestHeader(value = "X-AI-Task", required = false) String task,
      @RequestBody Map<String, Object> body) {
    return Api.ok(recommendations.compute(access.require(task, "user").user(), body));
  }
}
