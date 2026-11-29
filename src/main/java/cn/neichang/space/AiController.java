package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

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

  @PostMapping("/admin/statistics")
  Object statistics(@RequestBody Map<String, Object> body) {
    actors.staff("reports.view");
    return Api.ok(analytics.query(body));
  }

  @PostMapping("/admin/analysis")
  Object analysis(@RequestBody Map<String, Object> body) {
    actors.staff("reports.view");
    return Api.ok(gateway.analyze(body));
  }

  @PostMapping("/user/recommendations")
  Object recommend(@RequestBody Map<String, Object> body) {
    actors.current();
    return Api.ok(gateway.recommend(body));
  }

  @GetMapping("/user/preferences")
  Object preferences() {
    return Api.ok(recommendations.preferences(actors.id()));
  }

  @PostMapping("/user/preferences")
  Object preferences(@RequestBody Map<String, Object> body) {
    return Api.ok(recommendations.savePreferences(actors.id(), body));
  }

  @PostMapping("/user/preferences/reset")
  Object reset() {
    return Api.ok(recommendations.reset(actors.id()));
  }

  @PostMapping("/user/favorites")
  Object favorite(@RequestBody Map<String, Object> body) {
    if (!(body.get("selected") instanceof Boolean)) throw Api.fail(400, "selected 必须为布尔值");
    return Api.ok(
        recommendations.favorite(
            actors.id(),
            Api.number(body.get("bookId")),
            Boolean.TRUE.equals(body.get("selected"))));
  }

  @PostMapping("/user/feedback")
  Object feedback(@RequestBody Map<String, Object> body) {
    return Api.ok(recommendations.feedback(actors.id(), body));
  }

  @PostMapping("/admin/book-tags")
  Object bookTags(@RequestBody Map<String, Object> body) {
    actors.staff("library.manage");
    return Api.ok(gateway.saveTags(body));
  }

  @GetMapping("/admin/book-tags")
  Object bookTags(@RequestParam long bookId) {
    actors.staff("library.manage");
    return Api.ok(gateway.tags(bookId));
  }
}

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

  @PostMapping("/analytics/query")
  Object statistics(
      @RequestHeader(value = "X-AI-Task", required = false) String task,
      @RequestBody Map<String, Object> body) {
    access.require(task, "admin");
    return Api.ok(analytics.query(body));
  }

  @PostMapping("/recommendations/compute")
  Object recommend(
      @RequestHeader(value = "X-AI-Task", required = false) String task,
      @RequestBody Map<String, Object> body) {
    return Api.ok(recommendations.compute(access.require(task, "user").user(), body));
  }
}
