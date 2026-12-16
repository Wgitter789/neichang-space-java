package cn.neichang.space;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** Catalog-backed positive/negative cases; no database or paid model, no business writes. */
class RecommendationSearchTest {
  final ObjectMapper json=new ObjectMapper();
  final Clock clock=Clock.fixed(Instant.parse("2026-12-02T04:00:00Z"),ZoneOffset.UTC);
  class Dataset extends AiAnalyticsTest.MemoryStore {
    final List<Map<String,Object>> tags=new ArrayList<>(), feedback=new ArrayList<>(), favorites=new ArrayList<>();
    final Map<String,Long> ids=new HashMap<>();
    @Override List<Map<String,Object>> list(String sql,Object... args) {
      if(sql.equals("SELECT book_id,tag FROM book_tags")) return tags;
      if(sql.startsWith("SELECT book_id,action")) return feedback;
      if(sql.startsWith("SELECT book_id,created_at")) return favorites;
      return super.list(sql,args);
    }
    Map<String,Object> book(String key) { return books.stream().filter(b->Api.num(b,"id")==ids.get(key)).findFirst().orElseThrow(); }
  }
  @SuppressWarnings("unchecked") Dataset data() throws Exception {
    var db=new Dataset();
    var catalog=json.readValue(Files.readString(Path.of("examples/catalog.json")),Map.class);
    long id=0;
    for(var b:(List<Map<String,Object>>)catalog.get("books")) {
      long book=++id; db.ids.put(Api.str(b,"key"),book);
      db.books.add(Api.map("id",book,"title",b.get("title"),"author",b.get("author"),"category",b.get("category"),
          "summary",b.get("summary"),"created_at",clock.millis()-86400000,"available",((Number)b.get("total")).longValue(),"popularity",0L,"is_demo",1L));
      for(String tag:(List<String>)b.get("tags")) db.tags.add(Api.map("book_id",book,"tag",tag));
    }
    return db;
  }
  RecommendationService service(Dataset db) { return new RecommendationService(db,clock,json,3,4,6,90); }
  @SuppressWarnings("unchecked") List<Map<String,Object>> items(Map<String,Object> result) { return (List<Map<String,Object>>)result.get("items"); }
  Set<Long> ids(Map<String,Object> result) { var set=new HashSet<Long>(); for(var b:items(result))set.add(Api.num(b,"bookId")); return set; }
  Map<String,Object> query(Dataset db,String text) { return service(db).computeLiteral(1,Map.of("limit",12),text); }

  @Test void categoryAliasRecallsItsActualCategory() throws Exception {
    var db=data();var result=query(db,"计算机");
    assertFalse(items(result).isEmpty());
    assertTrue(items(result).stream().allMatch(b->"计算机与技术".equals(b.get("category"))));
    assertTrue(items(result).stream().allMatch(b->"直接相关".equals(b.get("lane"))));
    assertFalse(db.writes.stream().anyMatch(s->s.contains("user_interest_preferences")));
  }
  @Test void backendRanksAllCoreBooksAheadOfFoundationsWithoutUnrelatedComputing() throws Exception {
    var db=data(); var result=query(db,"后端开发相关内容"); var found=ids(result);
    for(String key:List.of("backend-spring","backend-api","backend-javaweb","backend-fastapi","backend-node")) assertTrue(found.contains(db.ids.get(key)),key);
    for(String key:List.of("frontend-vue","computer-graphics","java","alive")) assertFalse(found.contains(db.ids.get(key)),key);
    boolean support=false;
    for(var b:items(result)) {
      if("相关基础".equals(b.get("lane"))) support=true;
      else assertFalse(support,"Direct/core results cannot follow auxiliary results");
      assertFalse(((List<?>)b.get("matchEvidence")).isEmpty());
    }
  }
  @Test void javaBackendIsConjunctiveAndNegativesArePreservedFromOriginalText() throws Exception {
    var db=data();var result=service(db).compute(1,Api.map("text","Java 后端，不要 Python，只看当前可借",
        "positiveTags",List.of("计算机"),"negativeTags",List.of(),"limit",12));
    assertEquals(Set.of(db.ids.get("backend-spring"),db.ids.get("backend-javaweb")),ids(result));
    var p=(Map<?,?>)result.get("extractedPreferences");
    assertEquals(List.of("Python"),p.get("negativeTags"));assertEquals(true,p.get("availableOnly"));
  }
  @Test void languageNamesHaveBoundariesAndNfkcNormalization() throws Exception {
    var db=data();var result=query(db,"ＪＡＶＡ");
    assertTrue(ids(result).contains(db.ids.get("java")));
    assertFalse(ids(result).contains(db.ids.get("backend-node")));
    assertFalse(ids(result).contains(db.ids.get("frontend-vue")));
  }
  @Test void explicitOrAndAllProduceDifferentSets() throws Exception {
    var db=data();var any=ids(query(db,"Java 或 Python"));var all=ids(query(db,"Java 和 后端"));
    assertTrue(any.contains(db.ids.get("backend-fastapi")));
    assertFalse(all.contains(db.ids.get("backend-fastapi")));
    assertEquals(Set.of(db.ids.get("backend-spring"),db.ids.get("backend-javaweb")),all);
    assertThrows(Api.Failure.class,()->query(db,"Java 后端或 Python 后端"));
  }
  @Test void suspenseExcludesHorrorByMetadataEvenInFallback() throws Exception {
    var db=data();var result=query(db,"最近想看悬疑推理，但不太喜欢恐怖题材");
    assertTrue(ids(result).contains(db.ids.get("fiction-mystery")));
    assertFalse(ids(result).contains(db.ids.get("fiction-horror")));
  }
  @Test void availabilityActiveLoansHistoryAndFeedbackApplyBeforeExpansion() throws Exception {
    var db=data();
    db.book("backend-spring").put("available",0L);
    db.loans.add(Api.map("book_id",db.ids.get("backend-api"),"status","requested","borrowed_at",null));
    db.loans.add(Api.map("book_id",db.ids.get("backend-javaweb"),"status","returned","borrowed_at",clock.millis()-1000));
    db.feedback.add(Api.map("book_id",db.ids.get("backend-fastapi"),"action","not_interested"));
    var found=ids(query(db,"后端开发，只看当前可借，排除历史借过"));
    for(String key:List.of("backend-spring","backend-api","backend-javaweb","backend-fastapi"))assertFalse(found.contains(db.ids.get(key)),key);
    assertTrue(found.contains(db.ids.get("backend-node")));
  }
  @Test void currentIntentDominatesAnUnrelatedLongTermProfile() throws Exception {
    var db=data();db.prefs=Api.map("positive_tags","[\"前端开发\"]","negative_tags","[]","reset_at",0L);
    assertFalse(ids(query(db,"后端开发相关内容")).contains(db.ids.get("frontend-vue")));
  }
  @Test void foundationsAloneAreExplicitlyLabelledAndUnknownTopicsAreEmpty() throws Exception {
    var db=data();db.books.removeIf(b->Api.str(b,"title").contains("后端")||Api.str(b,"title").contains("服务端")
        ||Api.str(b,"title").contains("REST API")||Api.str(b,"title").contains("FastAPI")||Api.str(b,"title").contains("Express"));
    var result=query(db,"后端开发相关内容");
    assertFalse(items(result).isEmpty());assertTrue(Api.str(result,"notice").contains("未找到直接介绍"));
    assertTrue(items(result).stream().allMatch(b->"相关基础".equals(b.get("lane"))));
    assertTrue(items(query(db,"深海考古潜水装备史")).isEmpty());
  }
  @Test void emptyOrAmbiguousConditionsNeverFallBackToPopularBooks() throws Exception {
    var db=data();for(String text:List.of("相关内容","后端不要","不是不喜欢恐怖","Java 或","后端除了 Python","后端不要 Python 但要 Java"))
      assertThrows(Api.Failure.class,()->query(db,text),text);
  }
  @Test void summaryOnlyCoreEvidenceIsGroundedAndNoTextStillWorks() throws Exception {
    var db=data();var b=db.book("backend-spring"); b.put("title","服务开发指南");b.put("summary","使用 SpringBoot 构建应用");
    db.tags.removeIf(t->Objects.equals(t.get("book_id"),b.get("id")));
    var result=query(db,"后端开发");var item=items(result).stream().filter(r->Objects.equals(r.get("bookId"),b.get("id"))).findFirst().orElseThrow();
    assertTrue(Api.str(item,"reason").contains("简介命中“Spring Boot”"));
    assertFalse(items(service(db).compute(1,Map.of("limit",6))).isEmpty());
  }
  @Test void resetCutoffAndExplicitHistoricalExclusionRemainDifferent() throws Exception {
    var db=data();db.prefs=Api.map("positive_tags","[]","negative_tags","[]","reset_at",clock.millis());
    db.loans.add(Api.map("book_id",db.ids.get("backend-spring"),"status","returned","borrowed_at",clock.millis()-1000));
    assertTrue(ids(query(db,"后端开发")).contains(db.ids.get("backend-spring")));
    assertFalse(ids(query(db,"后端开发，排除历史借过")).contains(db.ids.get("backend-spring")));
  }
}
