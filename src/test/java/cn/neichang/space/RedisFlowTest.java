package cn.neichang.space;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named="LIBFLOW_TEST_REDIS_URL", matches=".+")
class RedisFlowTest {
  LibRedis r;
  @BeforeEach void open() {
    r = new LibRedis(System.getenv("LIBFLOW_TEST_REDIS_URL"),"test:"+UUID.randomUUID()+":");
  }
  @AfterEach void close() { r.close(); }

  @Test void oneWinner() throws Exception {
    try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
      for (boolean issue : List.of(true,false)) {
        var start=new CountDownLatch(1);
        Callable<Integer> task=() -> {
          start.await();
          try {
            if(issue) r.issue("a","ip","register","id","hash",true);
            else r.consume("a","register","id","hash");
            return 1;
          } catch(Api.Failure e) { assertEquals(issue?429:400,e.status); return 0; }
        };
        var futures=new ArrayList<Future<Integer>>();
        for(int i=0;i<12;i++) futures.add(pool.submit(task));
        start.countDown();
        int wins=0;
        for(var f:futures) wins+=f.get();
        assertEquals(1,wins);
      }
    }
  }

  @Test void codes() {
    r.issue("a","ip","register","1","digest",true);
    r.cancel("a","ip","register","1");
    r.issue("a","ip","register","2","digest",true);
    r.cancel("a","ip","register","1");
    assertThrows(Api.Failure.class,()->r.consume("a","reset","2","digest"));
    for(int i=0;i<5;i++)
      assertEquals("验证码不正确",assertThrows(Api.Failure.class,()->r.consume("a","register","2","wrong")).getMessage());
    assertThrows(Api.Failure.class,()->r.consume("a","register","2","digest"));
    for(int i=1;i<25;i++) r.issue("user"+i,"ip","register","i"+i,"hash",true);
    assertEquals(429,assertThrows(Api.Failure.class,()->r.issue("last","ip","register","last","hash",true)).status);
  }

  @Test void loginCooldown() {
    for(int i=0;i<8;i++) r.reserveAttempt("bucket");
    assertEquals(429,assertThrows(Api.Failure.class,()->r.reserveAttempt("bucket")).status);
    r.clearAttempts("bucket");
    r.reserveAttempt("bucket");
  }

  @Test void sessions() {
    long now=System.currentTimeMillis();
    r.login(1,"r:a",now);
    r.login(1,"r:b",now+1);
    assertTrue(r.valid(1,"r:a",now));
    assertFalse(r.valid(2,"r:a",now));
    assertFalse(r.valid(1,"r:a",now+43200000));
    r.revoke(1,"r:a");
    assertFalse(r.valid(1,"r:a",now));
    assertTrue(r.valid(1,"r:b",now));
    r.revoke(1,null);
    assertFalse(r.valid(1,"r:b",now));
  }

  @Test void ranking() {
    r.publish("top",List.of(Api.map("bookId",12,"value",5),Api.map("bookId",2,"value",5),Api.map("bookId",7,"value",8)));
    assertEquals(List.of(7L,2L),new ArrayList<>(r.ranking("top",2).keySet()));
    assertEquals(5L,r.ranking("top",3).get(12L));
  }

  @Test void sameReaderReusesIntentButAnotherReaderDoesNot() throws Exception {
    var fixture = new RecommendationSearchTest();
    var db = fixture.data();
    var service = fixture.service(db);
    service.redis = r;
    long[] uid={1};
    int[] calls={0};
    var actors = new Actors(db) {
      @Override long id() { return uid[0]; }
    };
    var gateway = new AiGateway(null,null,service,actors,db,fixture.clock,fixture.json,"","") {
      @Override Map<String,Object> remote(String agent,Map<String,Object> request) {
        calls[0]++;
        var book = (Map<?,?>)((List<?>)request.get("catalog")).get(0);
        var item = Api.map("bookId",book.get("bookId"),"reason","匹配本次需求","quote",book.get("title"));
        return Api.map("intent",Api.map("positiveTags",List.of("计算机")), "items",List.of(item),
            "dense",true,"status","complete");
      }
    };
    gateway.redis = r;
    var request = Api.map("text","计算机");
    var first = gateway.recommend(request);
    assertFalse(first.containsKey("_parsedQuery"));
    var again = gateway.recommend(request);
    assertEquals("complete",again.get("status"));
    assertNotEquals(first.get("runId"),again.get("runId"));
    assertEquals(1,calls[0]);
    uid[0]++;
    gateway.recommend(request);
    assertEquals(2,calls[0]);
  }

  @Test void recommendations() throws Exception {
    var fixture=new RecommendationSearchTest();
    var db=fixture.data();
    var service=fixture.service(db);
    service.redis=r;
    var query=Map.<String,Object>of("limit",6,"availableOnly",true);
    var first=service.computeLiteral(1,query,"计算机");
    var second=service.computeLiteral(1,query,"计算机");
    assertNotEquals(first.get("runId"),second.get("runId"));
    assertEquals(fixture.ids(first),fixture.ids(second));
    var id=fixture.ids(first).iterator().next();
    db.books.stream().filter(b->Api.num(b,"id")==id).findFirst().orElseThrow().put("available",0);
    assertFalse(fixture.ids(service.computeLiteral(1,query,"计算机")).contains(id));
  }
}
