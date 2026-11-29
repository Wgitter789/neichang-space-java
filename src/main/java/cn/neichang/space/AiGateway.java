package cn.neichang.space;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
class AiGateway {
  final AiAccess access;
  final AnalyticsService analytics;
  final RecommendationService recommendations;
  final Actors actors;
  final Store db;
  final Clock clock;
  final ObjectMapper json;
  final String url, key;
  final HttpClient http = HttpClient.newBuilder()
      .version(HttpClient.Version.HTTP_1_1)
      .connectTimeout(Duration.ofSeconds(3)).build();

  AiGateway(
      AiAccess access,
      AnalyticsService analytics,
      RecommendationService recommendations,
      Actors actors,
      Store db,
      Clock clock,
      ObjectMapper json,
      @Value("${app.ai.url:http://127.0.0.1:8091}") String url,
      @Value("${app.ai.service-key:}") String key) {
    this.access = access;
    this.analytics = analytics;
    this.recommendations = recommendations;
    this.actors = actors;
    this.db = db;
    this.clock = clock;
    this.json = json;
    this.url = url;
    this.key = key;
  }

  @SuppressWarnings("unchecked")
  Map<String, Object> remote(String agent, Map<String, Object> body) {
    String task = access.issue(agent);
    try {
      var payload =
          Api.map(
              "task",
              task,
              "request",
              body,
              "now",
              Instant.ofEpochMilli(clock.millis()).toString());
      var req =
          HttpRequest.newBuilder(
                  URI.create(
                      url + "/v1/" + agent + (agent.equals("admin") ? "/analyze" : "/recommend")))
              .timeout(Duration.ofSeconds(85))
              .header("Content-Type", "application/json")
              .header("X-AI-Service-Key", key)
              .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
              .build();
      var response = http.send(req, HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() == 422)
        throw new Api.Failure(422, "AI_UNSUPPORTED", "问题超出分析范围或条件不明确，请使用图书、空间或用户运营问题。");
      if (response.statusCode() != 200) throw new IllegalStateException("AI service unavailable");
      return json.readValue(response.body(), Map.class);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("AI request interrupted");
    } catch (Api.Failure ex) {
      throw ex;
    } catch (Exception ex) {
      throw new IllegalStateException("AI service unavailable");
    } finally {
      access.finish(task);
    }
  }

  @SuppressWarnings("unchecked")
  Map<String, Object> analyze(Map<String, Object> body) {
    String question = Api.text(body, "question", 1200);
    long user = actors.id(), began = clock.millis();
    String id = UUID.randomUUID().toString();
    Map<String, Object> result;
    try {
      result = remote("admin", Api.map("question", question, "context", body.get("context")));
    } catch (Api.Failure ex) {
      throw ex;
    } catch (Exception ex) {
      Map<String, Object> fallback =
          body.get("fallbackPlan") instanceof Map<?, ?> m
              ? (Map<String, Object>) m
              : Map.of("domain", "integrated", "days", 30);
      result = analytics.query(fallback);
      result.put("status", "degraded");
      ((List<String>) result.get("limitations")).add("AI 暂时不可用，已展示明确标注的固定条件统计，未声称完成自然语言理解。");
    }
    // Statistics always return from Java; the model cannot replace chart values.
    result.put("requestId", id);
    log(id, user, "admin", Api.str(result, "status"), began);
    return result;
  }

  Map<String, Object> recommend(Map<String, Object> body) {
    long user = actors.id(), began = clock.millis();
    String id = UUID.randomUUID().toString();
    Map<String, Object> result;
    String text = Api.optional(body, "text", 500);
    if (text.isEmpty()) result = recommendations.compute(user, body);
    else
      try {
        result =
            remote(
                "user",
                Api.map(
                    "text",
                    text,
                    "limit",
                    body.getOrDefault("limit", 6),
                    "availableOnly",
                    Boolean.TRUE.equals(body.get("availableOnly")),
                    "excludeBorrowed",
                    Boolean.TRUE.equals(body.get("excludeBorrowed"))));
      } catch (Api.Failure ex) {
        throw ex;
      } catch (Exception ex) {
        result = recommendations.computeLiteral(user, body, text);
        result.put("status", "degraded");
        result.put("notice", "AI 暂时不可用，已按原文在馆藏中严格匹配。可以尝试更短的书名、作者或主题。");
      }
    result.put("requestId", id);
    log(id, user, "user", Api.str(result, "status"), began);
    return result;
  }

  void log(String id, long user, String agent, String status, long start) {
    db.exec(
        "INSERT INTO ai_runs(id,user_id,agent,status,created_at,duration_ms) VALUES(?,?,?,?,?,?)",
        id,
        user,
        agent,
        status,
        start,
        clock.millis() - start);
  }

  Map<String, Object> tags(long book) {
    db.required("SELECT id FROM library_books WHERE id=?", book);
    return Api.map(
        "bookId",
        book,
        "tags",
        db.list("SELECT tag FROM book_tags WHERE book_id=? ORDER BY tag", book).stream()
            .map(r -> Api.str(r, "tag"))
            .toList());
  }

  @org.springframework.transaction.annotation.Transactional
  public Map<String, Object> saveTags(Map<String, Object> body) {
    long book = Api.number(body.get("bookId"));
    db.required("SELECT id FROM library_books WHERE id=?", book);
    var tags = RecommendationService.tags(body.get("tags"));
    db.exec("DELETE FROM book_tags WHERE book_id=?", book);
    for (String tag : tags) db.exec("INSERT INTO book_tags(book_id,tag) VALUES(?,?)", book, tag);
    return Api.map("bookId", book, "tags", tags);
  }
}
