package cn.neichang.space;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    properties = {
      "app.demo=true",
      "app.jwt-key=integration-test-signing-key-must-be-at-least-32-bytes",
      "app.ai.service-key=integration-service-key-must-be-at-least-32-bytes"
    })
@AutoConfigureMockMvc
@Transactional
class AiIntegrationTest {
  @Autowired Store db;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired AnalyticsService analytics;
  @Autowired Catalog catalog;
  @Autowired RecommendationService recommendations;

  @Test
  void ragValidatesCatalogEvidenceAndPersistsOnlyCurrentBooks() {
    long uid = db.insert("INSERT INTO users(account,name,password,role) VALUES(?,?,?,?)",
        UUID.randomUUID().toString(),"QA","unused","member");
    long now=System.currentTimeMillis();
    long book = db.insert("INSERT INTO library_books(title,author,category,location,summary,total,created_at,updated_at)"
        + " VALUES(?,?,?,?,?,?,?,?)","认知天性","测试作者","学习","测试书架","长期记忆和复习安排",0,now,now);
    var request = recommendations.ragRequest(uid, Map.of(), "我看完书就忘");
    var choice = Api.map("bookId",book,"quote","长期记忆","reason","介绍复习安排");
    var response = Api.map("status","complete","intent",Map.of("positiveTags",List.of("学习")),
        "items",List.of(Api.map("bookId",-1),choice,choice),"dense",true);
    var result = recommendations.acceptRag(uid,request,response);
    assertEquals(1,((List<?>)result.get("items")).size());
    assertEquals(1,db.count("SELECT COUNT(*) FROM recommendation_items WHERE run_id=?",result.get("runId")));
    choice.put("quote","没有这句话");
    assertTrue(((List<?>)recommendations.acceptRag(uid,request,response).get("items")).isEmpty());
    choice.put("quote","长期记忆");
    request.put("availableOnly",true);
    assertTrue(((List<?>)recommendations.acceptRag(uid,request,response).get("items")).isEmpty());
    request.put("availableOnly",false);
    db.exec("UPDATE library_books SET archived=1 WHERE id=?",book);
    assertTrue(((List<?>)recommendations.acceptRag(uid,request,response).get("items")).isEmpty());
  }

  @Test
  void attendanceUsesShanghaiHourAndExcludesCancelled() {
    long uid=db.insert("INSERT INTO users(account,name,password,role) VALUES(?,?,?,?)",
        UUID.randomUUID().toString(),"QA","unused","member");
    String seat=Api.str(catalog.resources.stream()
        .filter(r -> "seat".equals(r.get("kind"))).findFirst().orElseThrow(),"id");
    long start=Catalog.at("2025-01-01","08:30");
    for(String status:List.of("missed","cancelled"))
      db.exec("INSERT INTO bookings(id,resource_id,user_id,start_at,end_at,people,status,created_at)"
          + " VALUES(?,?,?,?,?,?,?,?)",UUID.randomUUID().toString(),seat,uid,start,start+3600000,1,status,start-3600000);
    var plan=Api.map("domain","space","spaceType","seat","startTime","2025-01-01T00:00:00+08:00",
        "endTime","2025-01-02T00:00:00+08:00");
    var evidence=(Map<?,?>)analytics.attendance(plan).get("evidence");
    var row=(Map<?,?>)evidence.get("space.hours:0");
    assertTrue(row.get("label").toString().contains("08:00"));
    assertEquals(1L,row.get("eligible"));
    assertEquals(1L,row.get("missed"));
    var summary=(Map<?,?>)analytics.query(plan).get("evidence");
    assertEquals(1L,((Map<?,?>)summary.get("space.eligible")).get("value"));
  }

  @Test
  void vocabularyIsAvailableThroughTheTransactionalServiceProxy() {
    var hints = recommendations.searchHints();
    assertFalse(hints.isEmpty());
    assertTrue(hints.stream().anyMatch(hint -> "后端开发".equals(hint.get("name"))));
    assertTrue(hints.stream().allMatch(hint -> hint.keySet().equals(Set.of("name", "aliases", "category"))));
  }

  @Test
  void recommendationFeedbackAndResetUseRealDatabase() throws Exception {
    String member = user("member");
    String topic = "主题-" + UUID.randomUUID();
    long now = System.currentTimeMillis();
    long book = db.insert(
        "INSERT INTO library_books(title,author,category,location,summary,total,created_at,updated_at)"
            + " VALUES(?,?,?,?,?,?,?,?)",
        "推荐闭环测试", "测试作者", "测试分类", "测试书架", "测试简介", 0, now, now);
    db.exec("INSERT INTO book_tags(book_id,tag) VALUES(?,?)", book, topic);
    post("/api/ai/user/preferences", Map.of("positiveTags", List.of(topic)), member, 200);
    var response = post("/api/ai/user/recommendations", Map.of("limit", 1), member, 200);
    var run = (Map<?, ?>) response.get("data");
    var first = (Map<?, ?>) ((List<?>) run.get("items")).getFirst();
    assertEquals(book, ((Number) first.get("bookId")).longValue());
    var feedback = Api.map("runId", run.get("runId"), "bookId", book, "action", "favorite");
    post("/api/ai/user/feedback", feedback, member, 200);
    assertEquals(1L, db.count("SELECT COUNT(*) FROM user_book_favorites WHERE book_id=?", book));
    feedback.put("action", "not_interested");
    post("/api/ai/user/feedback", feedback, member, 200);
    var next = (Map<?, ?>) post("/api/ai/user/recommendations", Map.of("limit", 12), member, 200).get("data");
    assertTrue(((List<?>) next.get("items")).stream()
        .noneMatch(item -> ((Number) ((Map<?, ?>) item).get("bookId")).longValue() == book));
    // Separate reset from previous feedback even on millisecond-resolution clocks.
    db.exec("UPDATE recommendation_feedback SET created_at=created_at-1000 WHERE book_id=?", book);
    post("/api/ai/user/preferences/reset", Map.of(), member, 200);
    var reset = (Map<?, ?>) post("/api/ai/user/recommendations",
        Map.of("limit", 1, "positiveTags", List.of(topic)), member, 200).get("data");
    assertEquals(book, ((Number) ((Map<?, ?>) ((List<?>) reset.get("items")).getFirst()).get("bookId")).longValue());
    assertEquals(1L, db.count("SELECT COUNT(*) FROM user_book_favorites WHERE book_id=?", book));
  }

  @SuppressWarnings("unchecked")
  Map<String, Object> post(String path, Object body, String token, int status) throws Exception {
    var req =
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(body));
    if (token != null) req.header("Authorization", "Bearer " + token);
    var res = mvc.perform(req).andReturn().getResponse();
    assertEquals(status, res.getStatus(), res.getContentAsString());
    return json.readValue(res.getContentAsString(), Map.class);
  }

  String user(String role) throws Exception {
    String account = "ai-test-" + UUID.randomUUID();
    db.exec(
        "INSERT INTO users(account,name,password,role) VALUES(?,?,?,?)",
        account,
        "AI测试",
        new BCryptPasswordEncoder().encode("Test2026!"),
        role);
    return (String)
        ((Map<?, ?>)
                post("/api/login", Api.map("account", account, "password", "Test2026!"), null, 200)
                    .get("data"))
            .get("accessToken");
  }

  @Test
  void scalarExpressionsDoNotBecomeNestedMaps() {
    assertEquals(1L, db.count("SELECT COUNT(DISTINCT u.id) FROM (SELECT 1 AS id) u"));
    assertEquals(0L, db.count("SELECT SUM(u.id) FROM (SELECT 1 AS id) u WHERE u.id=?", 2));
    assertEquals(0L, db.count("SELECT id FROM users WHERE id=?", -1));
  }

  @Test
  void authenticationAndInternalBoundary() throws Exception {
    post("/api/ai/admin/statistics", Map.of(), null, 401);
    String member = user("member");
    post("/api/ai/admin/statistics", Map.of("domain", "book"), member, 403);
    post("/api/ai/admin/analysis", Map.of("question", "借阅情况"), member, 403);
    post("/internal/ai/analytics/query", Map.of("domain", "book"), member, 401);
    var req =
        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                "/internal/ai/analytics/query")
            .header("X-AI-Service-Key", "integration-service-key-must-be-at-least-32-bytes")
            .header("X-AI-Task", "unknown")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}");
    assertEquals(403, mvc.perform(req).andReturn().getResponse().getStatus());
    post("/api/ai/admin/statistics", Map.of("domain", "integrated", "days", 7), user("admin"), 200);
  }

  @Test
  void profileAndFeedbackStayWithinCurrentAccount() throws Exception {
    String member = user("member");
    post(
        "/api/ai/user/preferences",
        Map.of("positiveTags", List.of("科幻"), "negativeTags", List.of("恐怖")),
        member,
        200);
    post("/api/ai/user/recommendations", Map.of("limit", 4), member, 200);
    post(
        "/api/ai/user/feedback",
        Api.map("runId", "not-owned", "bookId", 1, "action", "favorite"),
        member,
        403);
    post("/api/ai/user/preferences/reset", Map.of(), member, 200);
  }

  @Test
  void actualPickupBoundariesAndCategoryComparisonUseSql() throws Exception {
    String category = "边界测试-" + UUID.randomUUID();
    long start = Catalog.at("2026-10-01", "00:00"),
        end = Catalog.at("2026-10-08", "00:00"),
        week = end - start;
    long owner =
        db.insert(
            "INSERT INTO users(account,name,password,role) VALUES(?,?,?,?)",
            "ai-boundary-" + UUID.randomUUID(),
            "边界测试",
            "unused",
            "member");
    long book =
        db.insert(
            "INSERT INTO"
                + " library_books(title,author,category,location,summary,total,created_at,updated_at)"
                + " VALUES(?,?,?,?,?,?,?,?)",
            "统计边界",
            "测试作者",
            category,
            "测试书架",
            "",
            0,
            start,
            start);
    for (var entry :
        List.of(
            Api.map("status", "requested", "borrowed", null),
            Api.map("status", "returned", "borrowed", start),
            Api.map("status", "returned", "borrowed", end - 1),
            Api.map("status", "borrowed", "borrowed", end),
            Api.map("status", "returned", "borrowed", start - 1)))
      db.exec(
          "INSERT INTO library_loans(book_id,user_id,status,requested_at,pickup_by,borrowed_at)"
              + " VALUES(?,?,?,?,?,?)",
          book,
          owner,
          entry.get("status"),
          start,
          start + 3600000L,
          entry.get("borrowed"));
    var p =
        analytics.plan(
            Api.map(
                "domain",
                "book",
                "startTime",
                OperationsSupport.iso(start),
                "endTime",
                OperationsSupport.iso(end)));
    var row =
        analytics.categoryRows(p, start - week).stream()
            .filter(r -> category.equals(r.get("label")))
            .findFirst()
            .orElseThrow();
    assertEquals(2L, row.get("value"));
    assertEquals(1L, row.get("previous"));
    assertEquals(100d, row.get("changePercent"));
  }
}
