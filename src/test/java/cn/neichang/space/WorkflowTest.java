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
      "app.jwt-key=integration-test-signing-key-must-be-at-least-32-bytes"
    })
@AutoConfigureMockMvc
@Transactional
class WorkflowTest {
  @Autowired Store db;
  @Autowired AuthService authService;
  @Autowired LibRedis redis;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;

  String token(String account) throws Exception {
    var r = call("/login", Api.map("account", account, "password", "Test2026!"), null, 200);
    return (String) r.get("accessToken");
  }

  @SuppressWarnings("unchecked")
  Map<String, Object> call(String path, Object body, String token, int status) throws Exception {
    var request =
        body == null
            ? get("/api" + path)
            : post("/api" + path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body));
    if (token != null) request.header("Authorization", "Bearer " + token);
    if (body != null && status == 200) {
      if (path.equals("/auth/send-code")) status = 202;
      else if (path.equals("/register")
          || path.equals("/bookings")
          || path.equals("/forum/posts")
          || path.matches("/forum/posts/\\d+/reply")
          || path.equals("/admin/books")
          || path.matches("/library/books/\\d+/borrow")) status = 201;
    }
    var result = mvc.perform(request).andReturn();
    assertEquals(
        status,
        result.getResponse().getStatus(),
        path + " " + result.getResponse().getContentAsString());
    var envelope = json.readValue(result.getResponse().getContentAsString(), Map.class);
    assertNotNull(envelope.get("traceId"));
    return envelope.get("data") instanceof Map<?, ?>
        ? (Map<String, Object>) envelope.get("data")
        : Api.map("items", envelope.get("data"));
  }

  @Test
  void forumRepliesKeepTheirContextAcrossPagesAndRespectDeletion() throws Exception {
    String suffix = UUID.randomUUID().toString();
    String authorAccount = "forum-author-" + suffix, readerAccount = "forum-reader-" + suffix;
    String password = new BCryptPasswordEncoder().encode("Test2026!");
    long authorId =
        db.insert(
            "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'member')",
            authorAccount,
            "评论作者",
            password);
    db.insert(
        "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'member')",
        readerAccount,
        "回复作者",
        password);
    String author = token(authorAccount), reader = token(readerAccount);
    var post =
        call(
            "/forum/posts",
            Api.map("category", "study", "title", "评论串", "body", "正文"),
            author,
            201);
    String path = "/forum/posts/" + post.get("id");
    var parent = call(path + "/reply", Api.map("body", "这条评论稍后被删除"), author, 201);
    var another =
        call(
            "/forum/posts",
            Api.map("category", "study", "title", "另一个帖子", "body", "正文"),
            reader,
            201);
    call(
        "/forum/posts/" + another.get("id") + "/reply",
        Api.map("body", "跨帖回复", "parentReplyId", parent.get("id")),
        reader,
        404);

    for (int i = 1; i < 40; i++) {
      db.exec(
          "INSERT INTO forum_replies(post_id,author_id,body,created_at) VALUES(?,?,?,?)",
          post.get("id"),
          authorId,
          "占用第一页 " + i,
          1);
    }
    var child =
        call(
            path + "/reply",
            Api.map("body", "第二页的回复", "parentReplyId", parent.get("id")),
            reader,
            201);
    var anchored = call(path + "?replyId=" + child.get("id"), null, reader, 200);
    assertEquals(2, anchored.get("page"));
    var shown = (Map<?, ?>) ((List<?>) anchored.get("replies")).getFirst();
    var quoted = (Map<?, ?>) shown.get("inReplyTo");
    assertEquals(child.get("id"), shown.get("id"));
    assertEquals(parent.get("id"), quoted.get("id"));
    assertEquals("评论作者", quoted.get("author"));
    assertEquals("这条评论稍后被删除", quoted.get("excerpt"));

    var first = call(path + "?replyId=" + parent.get("id"), null, reader, 200);
    assertEquals(1, first.get("page"));
    assertTrue((Boolean) first.get("hasMore"));
    assertFalse(((Map<?, ?>) ((List<?>) first.get("replies")).getFirst()).containsKey("inReplyTo"));

    call("/forum/replies/" + parent.get("id") + "/delete", Api.map("reason", "作者删除"), author, 200);
    call(
        path + "/reply", Api.map("body", "原评论已删除", "parentReplyId", parent.get("id")), reader, 404);
    call(path + "?replyId=" + parent.get("id"), null, reader, 404);
    var remaining = call(path + "?replyId=" + child.get("id"), null, reader, 200);
    var last = (Map<?, ?>) ((List<?>) remaining.get("replies")).getLast();
    assertEquals(child.get("id"), last.get("id"));
    assertEquals(Map.of("available", false), last.get("inReplyTo"));
  }

  @Test
  void completeWorkflowsRollback() throws Exception {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    String member = "test-member-" + suffix,
        other = "test-other-" + suffix,
        admin = "test-admin-" + suffix;
    var passwords = new BCryptPasswordEncoder();
    long user =
        db.insert(
            "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'member')",
            member,
            "测试读者",
            passwords.encode("Test2026!"));
    db.exec(
        "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'member')",
        other,
        "另一读者",
        passwords.encode("Test2026!"));
    db.exec(
        "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'admin')",
        admin,
        "测试馆员",
        passwords.encode("Test2026!"));
    String reader = token(member), second = token(other), staff = token(admin);
    call("/profile", null, null, 401);
    call("/admin/books", null, reader, 403);
    var profile = call("/profile", Api.map("name", "青禾", "role", "admin"), reader, 200);
    assertEquals("member", profile.get("role"));
    assertEquals("青禾", profile.get("name"));
    var post =
        call(
            "/forum/posts",
            Api.map("category", "study", "title", "测试帖子", "body", "正文"),
            reader,
            200);
    long postId = ((Number) post.get("id")).longValue();
    call("/forum/posts/" + postId + "/delete", Api.map("reason", "越权"), second, 403);
    var reply = call("/forum/posts/" + postId + "/reply", Api.map("body", "回复"), second, 200);
    call("/forum/replies/" + reply.get("id") + "/delete", Api.map("reason", "作者删除"), second, 200);
    call("/forum/posts/" + postId + "/delete", Api.map("reason", "作者删除"), reader, 200);
    call("/forum/posts/" + postId, null, reader, 404);
    call("/forum/posts/" + postId + "/restore", Api.map("reason", "恢复"), reader, 403);
    call("/forum/posts/" + postId + "/restore", Api.map("reason", "恢复"), staff, 200);
    var restored = call("/forum/posts/" + postId, null, reader, 200);
    assertTrue(((List<?>) restored.get("replies")).isEmpty());
    String date = java.time.LocalDate.now(Catalog.ZONE).plusDays(1).toString();
    String key = UUID.randomUUID().toString();
    var bookingBody =
        Api.map(
            "resourceId",
            "a2-s01",
            "date",
            date,
            "start",
            "10:17",
            "end",
            "11:42",
            "requestKey",
            key);
    var booking = call("/bookings", bookingBody, reader, 200);
    assertEquals(booking.get("id"), call("/bookings", bookingBody, reader, 200).get("id"));
    call(
        "/bookings",
        Api.map(
            "resourceId",
            "a2-s01",
            "date",
            date,
            "start",
            "10:17",
            "end",
            "11:42",
            "requestKey",
            UUID.randomUUID().toString()),
        second,
        409);
    call("/admin/bookings/" + booking.get("id") + "/delete", Api.map("reason", "有效预约"), staff, 409);
    call(
        "/admin/bookings/" + booking.get("id") + "/release", Api.map("reason", "处理占用"), staff, 200);
    call("/admin/bookings/" + booking.get("id") + "/delete", Api.map("reason", "归档"), staff, 200);
    call("/admin/bookings/" + booking.get("id") + "/restore", Api.map("reason", "恢复"), staff, 200);
    var book =
        call(
            "/admin/books",
            Api.map(
                "title", "测试馆藏", "author", "作者", "category", "计算机", "location", "A-1", "total", 1),
            staff,
            200);
    long bookId = ((Number) book.get("id")).longValue();
    call("/admin/books/" + bookId, null, reader, 403);
    var loan = call("/library/books/" + bookId + "/borrow", Map.of(), reader, 200);
    String loanId = loan.get("id").toString();
    call("/library/books/" + bookId + "/borrow", Map.of(), second, 409);
    call("/library/loans/" + loanId + "/cancel", Map.of(), second, 404);
    call("/admin/loans/" + loanId + "/approve", Api.map("reason", "已交书"), reader, 403);
    call("/admin/loans/" + loanId + "/approve", Api.map("reason", "已交书"), staff, 200);
    call("/library/loans/" + loanId + "/renew", Map.of(), reader, 200);
    call("/library/loans/" + loanId + "/renew", Map.of(), reader, 409);
    call("/library/loans/" + loanId + "/request-return", Map.of(), reader, 200);
    assertEquals(
        0,
        ((Number) call("/library/books/" + bookId, null, reader, 200).get("available")).intValue());
    call("/admin/loans/" + loanId + "/return", Api.map("reason", "已收到实体书"), staff, 200);
    assertEquals(
        0,
        ((Number) call("/library/books/" + bookId, null, reader, 200).get("available")).intValue());
    long copyId = db.count("SELECT copy_id FROM library_loans WHERE id=?", loanId);
    call(
        "/space/library/copies/" + copyId + "/state",
        Api.map("status", "AVAILABLE", "reason", "验收后上架"),
        staff,
        200);
    assertEquals(
        1,
        ((Number) call("/library/books/" + bookId, null, reader, 200).get("available")).intValue());
    call("/admin/books/" + bookId + "/delete", Api.map("reason", "下架"), staff, 200);
    call("/library/books/" + bookId + "/borrow", Map.of(), reader, 409);
    call("/admin/books/" + bookId + "/restore", Api.map("reason", "恢复"), staff, 200);
    call("/logout", Map.of(), reader, 200);
    call("/profile", null, reader, 401);
    assertTrue(
        db.count(
                "SELECT COUNT(*) FROM admin_audit WHERE actor_id=(SELECT id FROM users WHERE"
                    + " account=?)",
                admin)
            > 0);
  }

  @Test
  void registrationCodesAndAvatar() throws Exception {
    String contact = "java-test-" + UUID.randomUUID() + "@example.test";
    var issued =
        call("/auth/send-code", Api.map("contact", contact, "purpose", "register"), null, 200);
    call("/auth/send-code", Api.map("contact", contact, "purpose", "register"), null, 429);
    String password = "新密码Test2026!";
    var body =
        Api.map(
            "contact",
            contact,
            "name",
            "注册测试",
            "password",
            password,
            "confirmPassword",
            password,
            "challengeId",
            issued.get("challengeId"),
            "code",
            issued.get("demoCode"));
    var registered = call("/register", body, null, 200);
    String bearer = (String) registered.get("accessToken");
    if (System.getenv("APP_REDIS_URL") != null && !System.getenv("APP_REDIS_URL").isBlank())
      assertTrue(redis.enabled());
    call("/register", body, null, 400);
    var image = new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB);
    var out = new java.io.ByteArrayOutputStream();
    javax.imageio.ImageIO.write(image, "png", out);
    var profile =
        call(
            "/profile",
            Api.map(
                "name",
                "图像测试",
                "avatar",
                "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray())),
            bearer,
            200);
    var result =
        mvc.perform(get((String) profile.get("avatar")).header("Authorization", "Bearer " + bearer))
            .andReturn();
    assertEquals(200, result.getResponse().getStatus());
    assertArrayEquals(out.toByteArray(), result.getResponse().getContentAsByteArray());
    call("/profile", Api.map("name", "图像测试", "avatar", null), bearer, 200);
    var reset = call("/auth/send-code", Api.map("contact", contact, "purpose", "reset"), null, 429);
    if (redis.enabled()) {
      // 仅清除该随机测试邮箱的冷却，保留跨用途限流断言。
      try (var client = new redis.clients.jedis.JedisPooled(java.net.URI.create(
          System.getenv("APP_REDIS_URL")))) {
        client.del(redis.prefix+"cool:"+authService.codeHash("account:"+contact));
      }
    } else db.exec(
        "UPDATE verification_challenges SET issued_at=issued_at-61000 WHERE account=?", contact);
    reset = call("/auth/send-code", Api.map("contact", contact, "purpose", "reset"), null, 200);
    call(
        "/auth/reset-password",
        Api.map(
            "contact",
            contact,
            "password",
            "Changed2026!",
            "confirmPassword",
            "Changed2026!",
            "challengeId",
            reset.get("challengeId"),
            "code",
            reset.get("demoCode")),
        null,
        200);
    call("/profile", null, bearer, 401);
    call("/login", Api.map("account", contact, "password", password), null, 401);
    call("/login", Api.map("account", contact, "password", "Changed2026!"), null, 200);
  }

  @Test
  @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
  void concurrentInventoryAndReservations() throws Exception {
    String suffix = UUID.randomUUID().toString();
    var passwords = new BCryptPasswordEncoder();
    long first =
        db.insert(
            "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'member')",
            "race-a-" + suffix,
            "并发A",
            passwords.encode("Test2026!"));
    long second =
        db.insert(
            "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'member')",
            "race-b-" + suffix,
            "并发B",
            passwords.encode("Test2026!"));
    long book =
        db.insert(
            "INSERT INTO"
                + " library_books(title,author,isbn,category,location,summary,total,created_at,updated_at)"
                + " VALUES('并发测试','作者','','测试','测试','',1,?,?)",
            System.currentTimeMillis(),
            System.currentTimeMillis());
    String a = token("race-a-" + suffix), b = token("race-b-" + suffix);
    var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
    try {
      var start = new java.util.concurrent.CountDownLatch(1);
      var tasks = new ArrayList<java.util.concurrent.Future<Integer>>();
      for (String token : List.of(a, b))
        tasks.add(
            pool.submit(
                () -> {
                  start.await();
                  return mvc.perform(
                          post("/api/library/books/" + book + "/borrow")
                              .header("Authorization", "Bearer " + token)
                              .contentType(MediaType.APPLICATION_JSON)
                              .content("{}"))
                      .andReturn()
                      .getResponse()
                      .getStatus();
                }));
      start.countDown();
      var results = new ArrayList<Integer>();
      for (var task : tasks) results.add(task.get(20, java.util.concurrent.TimeUnit.SECONDS));
      Collections.sort(results);
      assertEquals(List.of(201, 409), results);
      tasks.clear();
      String date = java.time.LocalDate.now(Catalog.ZONE).plusDays(1).toString();
      for (String token : List.of(a, b)) {
        String body =
            json.writeValueAsString(
                Api.map(
                    "resourceId",
                    "a2-s01",
                    "date",
                    date,
                    "start",
                    "09:17",
                    "end",
                    "10:17",
                    "requestKey",
                    "race-" + suffix + token.substring(token.length() - 8)));
        tasks.add(
            pool.submit(
                () ->
                    mvc.perform(
                            post("/api/bookings")
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn()
                        .getResponse()
                        .getStatus()));
      }
      results.clear();
      for (var task : tasks) results.add(task.get(20, java.util.concurrent.TimeUnit.SECONDS));
      Collections.sort(results);
      assertEquals(List.of(201, 409), results);
    } finally {
      pool.shutdownNow();
      db.exec("DELETE FROM library_loans WHERE book_id=?", book);
      db.exec(
          "DELETE FROM copy_events WHERE copy_id IN (SELECT id FROM library_copies WHERE"
              + " book_id=?)",
          book);
      db.exec("DELETE FROM library_copies WHERE book_id=?", book);
      db.exec("DELETE FROM library_books WHERE id=?", book);
      db.exec("DELETE FROM notifications WHERE user_id IN (?,?)", first, second);
      db.exec("DELETE FROM bookings WHERE user_id IN (?,?)", first, second);
      db.exec("DELETE FROM auth_tokens WHERE user_id IN (?,?)", first, second);
      db.exec("DELETE FROM users WHERE id IN (?,?)", first, second);
    }
  }

  @Test
  void legacyPasswordAndSeatQrWorkflow() throws Exception {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    String account = "legacy-" + suffix;
    String salt = "e91aa6b261d043b18c7b7ad188735e2a";
    var utf8 = java.nio.charset.StandardCharsets.UTF_8;
    String legacy =
        salt
            + ":"
            + HexFormat.of()
                .formatHex(
                    org.bouncycastle.crypto.generators.SCrypt.generate(
                        "Test2026!".getBytes(utf8), salt.getBytes(utf8), 16384, 8, 1, 64));
    long user =
        db.insert(
            "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'admin')",
            account,
            "二维码测试",
            legacy);
    String staff = token(account);
    assertTrue(
        Api.str(db.required("SELECT password FROM users WHERE id=?", user), "password")
            .startsWith("{bcrypt-sha256}"));
    var tag = call("/admin/seat-tag", Api.map("resourceId", "a2-s01"), staff, 200);
    assertTrue(Api.str(tag, "image").startsWith("data:image/png;base64,"));
    String seatToken = Api.str(tag, "href").split("/#checkin/")[1];
    call("/check-in/" + seatToken, null, staff, 200);
    String booking = UUID.randomUUID().toString();
    long now = System.currentTimeMillis();
    db.exec(
        "INSERT INTO bookings(id,resource_id,user_id,start_at,end_at,people,status,created_at)"
            + " VALUES(?,'a2-s01',?,?,?,1,'booked',?)",
        booking,
        user,
        now - 60000,
        now + 3600000,
        now);
    call("/bookings/" + booking + "/check-in", Map.of(), staff, 409);
    call("/check-in/" + seatToken, Map.of(), staff, 200);
    call("/check-in/" + seatToken, Map.of(), staff, 200);
    assertEquals(
        "seat_qr",
        db.required("SELECT source FROM booking_checkins WHERE booking_id=?", booking)
            .get("source"));
    assertEquals(1, db.count("SELECT COUNT(*) FROM booking_checkins WHERE booking_id=?", booking));
    var rotated =
        call("/admin/seat-tag", Api.map("resourceId", "a2-s01", "rotate", true), staff, 200);
    assertNotEquals(tag.get("href"), rotated.get("href"));
    call("/check-in/" + seatToken, null, staff, 404);
    call(
        "/admin/closure",
        Api.map("resourceId", "a2-s01", "closed", true, "reason", "测试检修"),
        staff,
        409);
    call(
        "/admin/closure",
        Api.map("resourceId", "a2-s01", "closed", true, "reason", "测试检修", "force", true),
        staff,
        200);
    assertEquals(
        "completed", db.required("SELECT status FROM bookings WHERE id=?", booking).get("status"));
    call("/admin/closure", Api.map("resourceId", "a2-s01", "closed", false), staff, 200);
  }

  @Test
  void contentCategoriesSearchAndExampleMarkers() throws Exception {
    var config = call("/config", null, null, 200);
    var categories = (Map<?, ?>) config.get("contentCategories");
    assertEquals(6, ((List<?>) categories.get("books")).size());
    assertEquals(5, ((List<?>) categories.get("forum")).size());
    String suffix = UUID.randomUUID().toString().substring(0, 8), account = "content-" + suffix;
    long user =
        db.insert(
            "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'member')",
            account,
            "分类测试",
            new BCryptPasswordEncoder().encode("Test2026!"));
    String reader = token(account);
    var reading =
        call(
            "/forum/posts",
            Api.map(
                "category", "reading", "title", "reading-" + suffix, "body", "unique-" + suffix),
            reader,
            200);
    call(
        "/forum/posts",
        Api.map("category", "tech", "title", "tech-" + suffix, "body", "unique-" + suffix),
        reader,
        200);
    call(
        "/forum/posts",
        Api.map("category", "notice", "title", "不应发布", "body", "权限验证"),
        reader,
        403);
    call("/forum/posts?category=invalid", null, reader, 400);
    var results = call("/forum/posts?category=reading&q=unique-" + suffix, null, reader, 200);
    assertEquals(1, ((List<?>) results.get("items")).size());
    assertEquals(
        2,
        ((List<?>) call("/forum/posts?q=unique-" + suffix, null, reader, 200).get("items")).size());
    assertTrue(
        ((List<?>)
                call("/forum/posts?category=help&q=unique-" + suffix, null, reader, 200)
                    .get("items"))
            .isEmpty());
    db.exec(
        "INSERT INTO demo_content(seed_key,kind,entity_id,created_at) VALUES(?,'post',?,?)",
        "test-post-" + suffix,
        reading.get("id"),
        System.currentTimeMillis());
    var detail = call("/forum/posts/" + reading.get("id"), null, reader, 200);
    assertEquals(true, ((Map<?, ?>) detail.get("post")).get("isDemo"));
    long book =
        db.insert(
            "INSERT INTO"
                + " library_books(title,author,category,location,summary,total,created_at,updated_at)"
                + " VALUES(?,?,?,?,'',3,?,?)",
            "示例-" + suffix,
            "作者",
            "计算机与技术",
            "3 楼 · A-01 书架",
            System.currentTimeMillis(),
            System.currentTimeMillis());
    db.exec(
        "INSERT INTO demo_content(seed_key,kind,entity_id,created_at) VALUES(?,'book',?,?)",
        "test-book-" + suffix,
        book,
        System.currentTimeMillis());
    var bookView = call("/library/books/" + book, null, reader, 200);
    assertEquals(true, bookView.get("isDemo"));
    assertEquals(3, ((Number) bookView.get("total")).intValue());
    call("/library/books/" + book + "/borrow", Map.of(), reader, 200);
    assertEquals(
        2,
        ((Number) call("/library/books/" + book, null, reader, 200).get("available")).intValue());
    db.exec("UPDATE library_books SET archived=1 WHERE id=?", book);
    assertEquals(
        1,
        db.count("SELECT COUNT(*) FROM library_loans WHERE book_id=? AND user_id=?", book, user));
    call("/library/books/" + book + "/borrow", Map.of(), reader, 409);
    db.exec(
        "INSERT INTO users(account,name,password,role)"
            + " VALUES(?,'系统示例','!disabled:demo-content','member')",
        "disabled-" + suffix);
    call("/login", Api.map("account", "disabled-" + suffix, "password", "Test2026!"), null, 401);
  }

  @Test
  void missingResourceAndMalformedRequests() throws Exception {
    assertEquals(
        404, mvc.perform(get("/assets/does-not-exist.js")).andReturn().getResponse().getStatus());
    assertEquals(405, mvc.perform(get("/api/login")).andReturn().getResponse().getStatus());
    call("/login", Api.map("account", "nobody", "password", 123), null, 400);
  }

  @Test
  void timeAndSqlBindings() {
    assertEquals(3600000, Catalog.at("2026-11-21", "11:00") - Catalog.at("2026-11-21", "10:00"));
    assertTrue(
        SqlMapper.Provider.sql(new SqlMapper.Command("SELECT ?", 1))
            .contains("javaType=java.lang.Object"));
    assertThrows(Api.Failure.class, () -> Catalog.at("bad", "10:00"));
  }
}
