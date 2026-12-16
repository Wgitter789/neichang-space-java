package cn.neichang.space;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

/**
 * Java 调用 Python AI 服务的网关。
 * 负责签发临时任务、HTTP 调用、调用记录及可用的规则降级；统计数值与候选书目的最终计算仍由 Java 完成。
 */
@Service
class AiGateway {
  @org.springframework.beans.factory.annotation.Autowired LibRedis redis;
  private static final Logger LOG = LoggerFactory.getLogger(AiGateway.class);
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

  /**
   * 签发临时任务令牌，将请求与服务端时间发送给 Python 工作流。
   * 422 保留为不支持或条件不明的业务错误；其他调用失败进入上层降级逻辑，finally 始终回收任务令牌。
   */
  @SuppressWarnings("unchecked")
  Map<String, Object> remote(String agent, Map<String, Object> body) {
    String task = access.issue(agent);
    String phase = "request";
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
      phase = "http";
      var response = http.send(req, HttpResponse.BodyHandlers.ofString());
      phase = "response_" + response.statusCode();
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
      LOG.warn("ai_remote agent={} phase={} failureType={}", agent, phase, ex.getClass().getSimpleName());
      throw new IllegalStateException("AI service unavailable");
    } finally {
      access.finish(task);
    }
  }

  /**
   * 请求管理员自然语言分析；远程故障时按固定计划返回 Java 统计。
   * 降级结果明确标注状态及限制，避免将固定条件统计描述成已理解用户问题。
   */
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

  /**
   * 无自然语言时直接计算推荐；有文本时调用工作流，远程故障则按原文规则检索。
   * 不支持的业务条件仍作为异常返回；每次成功取得结果后附加请求编号并记录耗时。
   */
  Map<String, Object> recommend(Map<String, Object> body) {
    long user = actors.id(), began = clock.millis();
    String id = UUID.randomUUID().toString();
    Map<String, Object> result;
    String text = Api.optional(body, "text", 500);
    if (text.isEmpty()) result = recommendations.compute(user, body);
    else
      try {
        var request = Api.map(
                    "text",
                    text,
                    "searchHints",
                    recommendations.searchHints(),
                    "limit",
                    body.getOrDefault("limit", 6),
                    "availableOnly",
                    Boolean.TRUE.equals(body.get("availableOnly")),
                    "excludeBorrowed",
                    Boolean.TRUE.equals(body.get("excludeBorrowed")));
        // 只复用模型提取的查询，不复用旧任务凭证和 runId。
        String cacheKey = "intent:"+AuthService.hash(user+"|"+json.writeValueAsString(request));
        String cached = redis.read(cacheKey);
        if (cached != null) {
          var query = json.readValue(cached, Map.class);
          result = recommendations.compute(user,query);
          result.putIfAbsent("extractedPreferences",query);
          result.put("status","complete");
          result.put("executionSteps",List.of("preferences_cached","ranked","complete"));
        } else {
          result = remote("user",request);
          Object query = result.remove("_parsedQuery");
          if (query instanceof Map && "complete".equals(result.get("status")))
            redis.cache(cacheKey,json.writeValueAsString(query),600);
        }
      } catch (Api.Failure ex) {
        throw ex;
      } catch (Exception ex) {
        result = recommendations.computeLiteral(user, body, text);
        result.put("status", "degraded");
        result.put("notice", "AI 暂时不可用，已使用主题词表和规则检索。"+Api.str(result,"notice"));
      }
    result.put("requestId", id);
    log(id, user, "user", Api.str(result, "status"), began);
    return result;
  }

  /**
   * 记录 AI 运行编号、用户、Agent、结果状态和耗时，供调用追踪使用。
   */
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

  /**
   * 确认书目存在后读取按名称排序的主题标签。
   */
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

  /**
   * 在事务中校验标签列表，整体替换指定书目的主题标签。
   */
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
