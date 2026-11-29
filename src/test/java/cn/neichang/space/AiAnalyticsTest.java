package cn.neichang.space;

import static org.junit.jupiter.api.Assertions.*;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import tools.jackson.databind.ObjectMapper;

/** Deterministic unit checks independent of a live MySQL or a paid model. */
class AiAnalyticsTest {
  final Clock clock = Clock.fixed(Instant.parse("2026-11-26T04:00:00Z"), ZoneOffset.UTC);
  final ObjectMapper json = new ObjectMapper();

  static class MemoryStore extends Store {
    final List<Map<String, Object>> books = new ArrayList<>(),
        loans = new ArrayList<>(),
        bookings = new ArrayList<>();
    final List<String> writes = new ArrayList<>();
    Map<String, Object> prefs;

    MemoryStore() {
      super(null);
    }

    @Override
    List<Map<String, Object>> list(String sql, Object... args) {
      if (sql.startsWith("SELECT b.id,b.title,b.author"))
        return books.stream().map(LinkedHashMap::new).map(x -> (Map<String, Object>) x).toList();
      if (sql.startsWith("SELECT book_id,status,borrowed_at")) return loans;
      if (sql.startsWith("SELECT b.*,c.checked_at")) return bookings;
      return new ArrayList<>();
    }

    @Override
    long count(String sql, Object... args) {
      return sql.contains("coverage_start") ? clockStart() : 0;
    }

    long clockStart() {
      return Instant.parse("2026-11-01T00:00:00Z").toEpochMilli();
    }

    @Override
    Map<String, Object> one(String sql, Object... args) {
      if (sql.contains("user_interest_preferences")) return prefs;
      if (sql.contains("auth_tokens")) return Api.map("jti", "session");
      if (sql.contains("FROM users")) return Api.map("id", 1L, "role", "admin");
      return null;
    }

    @Override
    int exec(String sql, Object... args) {
      writes.add(sql);
      return 1;
    }
  }

  Catalog catalog() throws Exception {
    return new Catalog(json);
  }

  RecommendationService recommendations(MemoryStore db) {
    return new RecommendationService(db, clock, json, 3, 4, 6, 90);
  }

  Map<String, Object> book(long id, String category, String summary) {
    return Api.map(
        "id",
        id,
        "title",
        "图书" + id,
        "author",
        "作者" + id,
        "category",
        category,
        "summary",
        summary,
        "created_at",
        clock.millis() - 86400000,
        "available",
        1L,
        "popularity",
        0L,
        "is_demo",
        0L);
  }

  @Test
  void halfOpenIntervalsMergeAndSubtract() {
    var merged =
        AnalyticsService.merge(
            List.of(
                new AnalyticsService.Span(0, 10),
                new AnalyticsService.Span(8, 20),
                new AnalyticsService.Span(20, 30)));
    assertEquals(30, AnalyticsService.length(merged));
    assertEquals(
        20,
        AnalyticsService.length(
            AnalyticsService.subtract(merged, List.of(new AnalyticsService.Span(5, 15)))));
    assertEquals(
        10,
        AnalyticsService.length(
            AnalyticsService.intersect(
                merged,
                List.of(new AnalyticsService.Span(25, 50), new AnalyticsService.Span(20, 30)))));
    assertNull(AnalyticsService.ratio(1, 0));
  }

  @Test
  void plansUseShanghaiAndRejectInvalidRanges() throws Exception {
    var service = new AnalyticsService(new MemoryStore(), catalog(), clock);
    var p = service.plan(Map.of("domain", "book", "days", 7));
    assertEquals("2026-11-18T16:00:00Z", Instant.ofEpochMilli(p.start()).toString());
    assertEquals("2026-11-25T16:00:00Z", Instant.ofEpochMilli(p.end()).toString());
    assertThrows(Api.Failure.class, () -> service.plan(Map.of("domain", "sql")));
    assertThrows(Api.Failure.class, () -> service.plan(Map.of("days", 91)));
  }

  @Test
  void noBookingsStillIncludeEveryAreaAndRoom() throws Exception {
    var service = new AnalyticsService(new MemoryStore(), catalog(), clock);
    var rows = service.spaceRows(service.plan(Map.of("domain", "space", "days", 7)));
    assertEquals(12, rows.size());
    assertEquals(3, rows.stream().filter(r -> "seat".equals(r.get("kind"))).count());
    assertTrue(rows.stream().allMatch(r -> Api.num(r, "requests") == 0));
    assertTrue(rows.stream().allMatch(r -> Double.valueOf(0).equals(r.get("planCoverage"))));
  }

  @Test
  void duplicatePlannedIntervalsDoNotDoubleCountCapacity() throws Exception {
    var db = new MemoryStore();
    long start = Catalog.at("2026-11-25", "09:00"), end = Catalog.at("2026-11-25", "11:00");
    for (int i = 0; i < 2; i++)
      db.bookings.add(
          Api.map(
              "resource_id",
              "a2-s01",
              "start_at",
              start,
              "end_at",
              end,
              "planned_end_at",
              end,
              "status",
              "missed"));
    var service = new AnalyticsService(db, catalog(), clock);
    var rows =
        service.spaceRows(service.plan(Map.of("domain", "space", "days", 1, "spaceType", "seat")));
    var a2 = rows.stream().filter(r -> "a2".equals(r.get("groupId"))).findFirst().orElseThrow();
    assertEquals(2d, ((Number) a2.get("plannedHours")).doubleValue());
    assertEquals(2L, a2.get("requests"));
    assertEquals(100d, a2.get("noShowRate"));
    assertEquals(false, a2.get("belowPeerAverage"));
    var a3 = rows.stream().filter(r -> "a3".equals(r.get("groupId"))).findFirst().orElseThrow();
    assertEquals(true, a3.get("belowPeerAverage"));
    assertEquals(a2.get("peerCoverage"), a3.get("peerCoverage"));
  }

  @Test
  void recommendationExcludesActiveLoansAndNegativeMetadata() {
    var db = new MemoryStore();
    db.books.add(book(1, "文学与小说", "恐怖故事"));
    db.books.add(book(2, "文学与小说", "悬疑推理"));
    db.books.add(book(3, "自然与科普", "自然探索"));
    db.loans.add(Api.map("book_id", 2L, "status", "requested", "borrowed_at", null));
    var result = recommendations(db).compute(1, Map.of("negativeTags", List.of("恐怖")));
    var items = (List<?>) result.get("items");
    assertEquals(1, items.size());
    assertEquals(3L, ((Map<?, ?>) items.getFirst()).get("bookId"));
    assertTrue(db.writes.stream().anyMatch(s -> s.contains("recommendation_runs")));
  }

  @Test
  void temporaryPreferencesNeverWriteLongTermProfile() {
    var db = new MemoryStore();
    db.books.add(book(1, "自然与科普", "天文学"));
    db.books.add(book(2, "文学与小说", "中文小说"));
    var result = recommendations(db).compute(1, Map.of("positiveTags", List.of("天文学")));
    assertFalse(db.writes.stream().anyMatch(s -> s.contains("user_interest_preferences")));
    assertEquals(1, ((List<?>) result.get("items")).size());
  }

  @Test
  void recommendationRequiresTheCurrentTopicAndMatchesLatinTermsIndependently() {
    var db = new MemoryStore();
    db.books.add(book(1, "计算机与技术", "学习 Java 集合"));
    db.books.add(book(2, "计算机与技术", "学习 JavaScript"));
    db.books.add(book(3, "文学与小说", "家庭故事"));
    var result = recommendations(db).compute(1, Map.of("positiveTags", List.of("ＪＡＶＡ")));
    var items = (List<?>) result.get("items");
    assertEquals(1, items.size());
    assertEquals(1L, ((Map<?, ?>) items.getFirst()).get("bookId"));
    assertTrue(((List<?>) recommendations(db).computeLiteral(1, Map.of(), "海洋考古").get("items")).isEmpty());
  }

  @Test
  void feedbackRequiresAnOwnedRecommendation() {
    var db = new MemoryStore();
    assertThrows(
        Api.Failure.class,
        () ->
            recommendations(db)
                .feedback(1, Api.map("runId", "other", "bookId", 1, "action", "favorite")));
    assertTrue(db.writes.isEmpty());
  }

  @Test
  void internalTaskBindsAgentAndActiveSession() {
    var db = new MemoryStore();
    var actors =
        new Actors(db) {
          @Override
          Map<String, Object> current() {
            return Api.map("id", 1L, "role", "admin");
          }
        };
    var access = new AiAccess(db, actors, clock, "test-service-key-with-at-least-thirty-two-bytes");
    var jwt = Jwt.withTokenValue("test").header("alg", "HS256").subject("1").jti("session").build();
    SecurityContextHolder.getContext()
        .setAuthentication(new UsernamePasswordAuthenticationToken(jwt, null, List.of()));
    try {
      String token = access.issue("admin");
      assertEquals(1, access.require(token, "admin").user());
      assertThrows(Api.Failure.class, () -> access.require(token, "user"));
      access.finish(token);
      assertThrows(Api.Failure.class, () -> access.require(token, "admin"));
      assertFalse(access.service("wrong"));
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  @Test
  void categoryComparisonIncludesDisappearedAndNewCategories() throws Exception {
    long boundary = Catalog.at("2026-11-19", "00:00");
    var db =
        new MemoryStore() {
          @Override
          List<Map<String, Object>> list(String sql, Object... args) {
            if (sql.startsWith("SELECT b.category"))
              return ((Number) args[0]).longValue() == boundary
                  ? List.of(
                      Api.map("label", "科幻", "value", 3L), Api.map("label", "新分类", "value", 2L))
                  : List.of(
                      Api.map("label", "科幻", "value", 5L), Api.map("label", "旧分类", "value", 4L));
            return super.list(sql, args);
          }
        };
    var service = new AnalyticsService(db, catalog(), clock);
    var p = service.plan(Map.of("domain", "book", "days", 7));
    var rows = service.categoryRows(p, p.start() - (p.end() - p.start()));
    assertEquals(3, rows.size());
    assertEquals("科幻", rows.getFirst().get("label"));
    assertEquals(-2L, rows.getFirst().get("change"));
    assertEquals(-40d, rows.getFirst().get("changePercent"));
    var added = rows.stream().filter(r -> "新分类".equals(r.get("label"))).findFirst().orElseThrow();
    assertNull(added.get("changePercent"));
    assertEquals("previous_zero", added.get("changeReason"));
    var removed = rows.stream().filter(r -> "旧分类".equals(r.get("label"))).findFirst().orElseThrow();
    assertEquals(0L, removed.get("value"));
    assertEquals(-100d, removed.get("changePercent"));
    var result = service.query(Map.of("domain", "book", "days", 7));
    assertTrue(result.get("insights").toString().contains("上期 5 次"));
    assertNotNull(result.get("snapshotAt"));
  }

  @Test
  void revokedAndBackdatedOpeningRulesDoNotRewriteEarlierHours() throws Exception {
    var service = new AnalyticsService(new MemoryStore(), catalog(), clock);
    var resource = service.catalog.resource("a2-s01");
    long start = Catalog.at("2026-11-25", "00:00"), end = start + 86400000L;
    var createdBeforeDay =
        Api.map(
            "id",
            1L,
            "scope_type",
            "resource",
            "scope_id",
            "a2-s01",
            "kind",
            "OPEN_WINDOW",
            "start_at",
            start + 10 * 3600000L,
            "end_at",
            start + 12 * 3600000L,
            "created_at",
            start - 86400000L,
            "disabled_at",
            start + 13 * 3600000L);
    var spans = service.opening(resource, start, end, List.of(createdBeforeDay), List.of(), start);
    // Window 10:00–12:00 held until revocation at 13:00, then the default 08:00–22:00 resumes.
    assertEquals(11 * 3600000L, AnalyticsService.length(spans));
    assertEquals(
        0,
        AnalyticsService.length(
            AnalyticsService.intersect(
                spans,
                List.of(new AnalyticsService.Span(start + 8 * 3600000L, start + 9 * 3600000L)))));
    var backdated = new LinkedHashMap<>(createdBeforeDay);
    backdated.put("created_at", start + 11 * 3600000L);
    backdated.put("disabled_at", null);
    spans = service.opening(resource, start, end, List.of(backdated), List.of(), start);
    assertEquals(4 * 3600000L, AnalyticsService.length(spans));
  }

  @Test
  void checkinsUseTheirOwnTimestampAndUnexpiredBookingsAreNotNoShows() throws Exception {
    var db = new MemoryStore();
    long boundary = Catalog.at("2026-11-25", "00:00");
    db.bookings.add(
        Api.map(
            "resource_id",
            "a2-s01",
            "start_at",
            boundary - 3600000L,
            "end_at",
            boundary + 3600000L,
            "checked_at",
            boundary - 3600000L,
            "status",
            "completed"));
    db.bookings.add(
        Api.map(
            "resource_id",
            "a2-s02",
            "start_at",
            clock.millis() - 600000L,
            "end_at",
            clock.millis() + 3600000L,
            "status",
            "booked"));
    var service = new AnalyticsService(db, catalog(), clock);
    var p =
        service.plan(
            Api.map(
                "domain",
                "space",
                "startTime",
                Instant.ofEpochMilli(boundary).toString(),
                "endTime",
                clock.instant().toString()));
    var row =
        service.spaceRows(p).stream()
            .filter(r -> "a2".equals(r.get("groupId")))
            .findFirst()
            .orElseThrow();
    assertEquals(0L, row.get("checkins"));
    assertEquals(0L, row.get("eligible"));
    assertNull(row.get("noShowRate"));
    assertEquals(1L, row.get("requests"));
  }

  @Test
  void resetIgnoresHistoricalRankingButExplicitHistoryExclusionStillWorks() {
    var db = new MemoryStore();
    db.prefs = Api.map("positive_tags", "[]", "negative_tags", "[]", "reset_at", clock.millis());
    db.books.add(book(1, "自然", "天文学"));
    db.books.add(book(2, "自然", "天文学"));
    db.loans.add(
        Api.map("book_id", 1L, "status", "returned", "borrowed_at", clock.millis() - 86400000L));
    var result = recommendations(db).compute(1, Map.of());
    var items = (List<?>) result.get("items");
    assertEquals(1L, ((Map<?, ?>) items.getFirst()).get("bookId"));
    assertEquals(List.of(), ((Map<?, ?>) result.get("profile")).get("inferredTags"));
    result = recommendations(db).compute(1, Map.of("excludeBorrowed", true));
    assertEquals(1, ((List<?>) result.get("items")).size());
    assertEquals(2L, ((Map<?, ?>) ((List<?>) result.get("items")).getFirst()).get("bookId"));
  }

  @Test
  void extremeLimitsAndNonBooleanFlagsAreClientErrors() throws Exception {
    var service = new AnalyticsService(new MemoryStore(), catalog(), clock);
    assertThrows(Api.Failure.class, () -> service.plan(Map.of("limit", Long.MAX_VALUE)));
    assertThrows(Api.Failure.class, () -> service.plan(Map.of("days", Long.MAX_VALUE)));
    assertThrows(
        Api.Failure.class,
        () -> recommendations(new MemoryStore()).compute(1, Map.of("limit", Long.MAX_VALUE)));
    assertThrows(
        Api.Failure.class,
        () -> recommendations(new MemoryStore()).compute(1, Map.of("availableOnly", "true")));
  }

  @Test
  void fixedReportReusesCanonicalMetricsAndCompleteSpaceRows() throws Exception {
    var db = new MemoryStore();
    var service = new AnalyticsService(db, catalog(), clock);
    var actors =
        new Actors(db) {
          @Override
          Map<String, Object> current() {
            return Api.map("id", 1L, "role", "admin");
          }
        };
    var report = new ReportService(db, actors, clock, service);
    var result =
        (Map<?, ?>)
            report.report(Catalog.at("2026-11-25", "00:00"), Catalog.at("2026-11-27", "00:00"));
    assertEquals(clock.instant().toString(), result.get("endTime"));
    assertEquals(12, ((List<?>) result.get("demand")).size());
    var unified = (Map<?, ?>) result.get("analytics");
    var metrics = (List<?>) unified.get("metrics");
    var borrowed =
        (Map<?, ?>)
            metrics.stream()
                .filter(m -> "book.borrowCount".equals(((Map<?, ?>) m).get("id")))
                .findFirst()
                .orElseThrow();
    assertEquals(borrowed.get("value"), ((Map<?, ?>) result.get("circulation")).get("pickups"));
    assertTrue(
        ((List<?>) unified.get("tableData"))
            .stream().anyMatch(t -> "book.categories".equals(((Map<?, ?>) t).get("id"))));
  }
}
