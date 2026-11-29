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
class OperationsTest {
  @Autowired Store db;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired WaitlistService waits;
  @Autowired OperationsSupport ops;
  @Autowired SpaceWaitlistService spaces;

  @SuppressWarnings("unchecked")
  Map<String, Object> call(
      String method, String path, Object body, String token, String key, int status, String code)
      throws Exception {
    var req =
        switch (method) {
          case "POST" -> post("/api" + path);
          case "PATCH" -> patch("/api" + path);
          default -> get("/api" + path);
        };
    if (body != null)
      req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
    if (token != null) req.header("Authorization", "Bearer " + token);
    if (key != null) req.header("Idempotency-Key", key);
    var response = mvc.perform(req).andReturn().getResponse();
    assertEquals(status, response.getStatus(), path + " " + response.getContentAsString());
    var data = json.readValue(response.getContentAsString(), Map.class);
    assertEquals(code, data.get("code"), path);
    assertTrue(data.get("traceId").toString().length() >= 8);
    Object result = data.get("data");
    return result instanceof Map<?, ?> ? (Map<String, Object>) result : Api.map("list", result);
  }

  Map<String, Object> ok(
      String method, String path, Object body, String token, String key, int status)
      throws Exception {
    return call(method, path, body, token, key, status, "OK");
  }

  String user(String role) throws Exception {
    String account = "operations-" + UUID.randomUUID();
    db.exec(
        "INSERT INTO users(account,name,password,role) VALUES(?,?,?,?)",
        account,
        account,
        new BCryptPasswordEncoder().encode("Test2026!"),
        role);
    return (String)
        ok("POST", "/login", Api.map("account", account, "password", "Test2026!"), null, null, 200)
            .get("accessToken");
  }

  long uid(String token) throws Exception {
    return ((Number) ok("GET", "/profile", null, token, null, 200).get("id")).longValue();
  }

  String key() {
    return UUID.randomUUID().toString();
  }

  @Test
  void equipmentV1Contract() throws Exception {
    call("GET", "/equipments", null, null, null, 401, "UNAUTHORIZED");
    call(
        "POST",
        "/auth/login",
        Api.map("username", "stu_a", "password", "wrong-password"),
        null,
        null,
        401,
        "UNAUTHORIZED");
    var login =
        ok(
            "POST",
            "/auth/login",
            Api.map("username", "stu_a", "password", "StuA@12345"),
            null,
            null,
            200);
    assertEquals("Bearer", login.get("tokenType"));
    assertTrue(((Number) login.get("expiresIn")).longValue() >= 7200);
    String student = (String) login.get("accessToken"),
        other =
            (String)
                ok(
                        "POST",
                        "/auth/login",
                        Api.map("username", "stu_b", "password", "StuB@12345"),
                        null,
                        null,
                        200)
                    .get("accessToken"),
        admin =
            (String)
                ok(
                        "POST",
                        "/auth/login",
                        Api.map("username", "admin", "password", "Admin@12345"),
                        null,
                        null,
                        200)
                    .get("accessToken");
    var page = ok("GET", "/equipments?page=-2&size=999", null, student, null, 200);
    assertEquals(1, ((Number) page.get("page")).intValue());
    assertEquals(50, ((Number) page.get("size")).intValue());
    call("POST", "/equipments", Map.of(), student, null, 403, "FORBIDDEN");
    var body = Api.map("name", "契约-" + key(), "model", "test", "totalQuantity", 1);
    call("POST", "/equipments", body, admin, null, 400, "IDEMPOTENCY_KEY_REQUIRED");
    String request = key();
    var equipment = ok("POST", "/equipments", body, admin, request, 201);
    long id = ((Number) equipment.get("id")).longValue();
    assertEquals(equipment, ok("POST", "/equipments", body, admin, request, 200));
    call(
        "POST",
        "/borrow-requests",
        Api.map("equipmentId", id),
        admin,
        request,
        409,
        "IDEMPOTENCY_KEY_CONFLICT");
    long now = System.currentTimeMillis();
    var borrow =
        Api.map(
            "equipmentId",
            id,
            "quantity",
            1,
            "purpose",
            "契约验证",
            "startTime",
            java.time.Instant.ofEpochMilli(now + 3600000).toString(),
            "endTime",
            java.time.Instant.ofEpochMilli(now + 7200000).toString());
    String borrowKey = key();
    var loan = ok("POST", "/borrow-requests", borrow, student, borrowKey, 201);
    long loanId = ((Number) loan.get("id")).longValue();
    assertEquals(loan, ok("POST", "/borrow-requests", borrow, student, borrowKey, 200));
    call("POST", "/borrow-requests", borrow, other, key(), 409, "INSUFFICIENT_AVAILABILITY");
    call("GET", "/borrow-requests/" + loanId, null, other, null, 403, "NOT_OWNER");
    call(
        "PATCH",
        "/equipments/" + id,
        Api.map("status", "RETIRED"),
        admin,
        null,
        409,
        "ACTIVE_REQUESTS_EXIST");
    assertEquals(
        "APPROVED",
        ok(
                "POST",
                "/borrow-requests/" + loanId + "/review",
                Api.map("decision", "APPROVED"),
                admin,
                null,
                200)
            .get("state"));
    assertEquals(
        "BORROWED",
        ok("POST", "/borrow-requests/" + loanId + "/pickup", null, admin, null, 200).get("state"));
    assertEquals(
        "RETURNED",
        ok("POST", "/borrow-requests/" + loanId + "/return", null, admin, null, 200).get("state"));
    call(
        "POST",
        "/borrow-requests/" + loanId + "/return",
        null,
        admin,
        null,
        409,
        "INVALID_STATE_TRANSITION");
  }

  @Test
  void phaseOneAtomicChangesNotificationsAndPermissions() throws Exception {
    String a = user("member"), b = user("member"), admin = user("admin");
    long user = uid(a);
    String day = java.time.LocalDate.now(Catalog.ZONE).plusDays(1).toString();
    var one =
        ok(
            "POST",
            "/bookings",
            Api.map(
                "resourceId",
                "a2-s01",
                "date",
                day,
                "start",
                "09:13",
                "end",
                "10:13",
                "requestKey",
                key()),
            a,
            null,
            201);
    var two =
        ok(
            "POST",
            "/bookings",
            Api.map(
                "resourceId",
                "a2-s02",
                "date",
                day,
                "start",
                "09:13",
                "end",
                "10:13",
                "requestKey",
                key()),
            b,
            null,
            201);
    String id = one.get("id").toString();
    var change =
        Api.map(
            "resourceId",
            "a2-s02",
            "startTime",
            day + "T09:13:00+08:00",
            "endTime",
            day + "T10:13:00+08:00");
    String moveKey = key();
    call(
        "POST",
        "/space/bookings/" + id + "/reschedule",
        change,
        a,
        moveKey,
        409,
        "INSUFFICIENT_AVAILABILITY");
    assertEquals(
        "a2-s01",
        db.required("SELECT resource_id FROM bookings WHERE id=?", id).get("resource_id"));
    change.put("resourceId", "a2-s03");
    var moved = ok("POST", "/space/bookings/" + id + "/reschedule", change, a, moveKey, 200);
    assertEquals(
        moved, ok("POST", "/space/bookings/" + id + "/reschedule", change, a, moveKey, 200));
    assertEquals(1, db.count("SELECT COUNT(*) FROM booking_changes WHERE booking_id=?", id));
    var calendar =
        Api.map(
            "scopeType",
            "resource",
            "scopeId",
            "a2-s03",
            "kind",
            "CLOSE",
            "startTime",
            day + "T08:00:00+08:00",
            "endTime",
            day + "T12:00:00+08:00",
            "reason",
            "检修");
    call("POST", "/space/calendar", calendar, a, key(), 403, "FORBIDDEN");
    call("POST", "/space/calendar", calendar, admin, key(), 409, "ACTIVE_REQUESTS_EXIST");
    calendar.put("force", true);
    String closeKey = key();
    ok("POST", "/space/calendar", calendar, admin, closeKey, 201);
    ok("POST", "/space/calendar", calendar, admin, closeKey, 200);
    assertEquals(
        1,
        db.count("SELECT COUNT(*) FROM notifications WHERE user_id=? AND title='预约受开放安排影响'", user));
    assertEquals(
        "cancelled", db.required("SELECT status FROM bookings WHERE id=?", id).get("status"));
    ok(
        "POST",
        "/space/staff/" + user + "/permissions",
        Api.map("permissions", List.of("space.manage")),
        admin,
        key(),
        200);
    assertTrue(
        ((Collection<?>) ok("GET", "/profile", null, a, null, 200).get("permissions"))
            .contains("space.manage"));
    call("GET", "/space/staff", null, a, null, 403, "FORBIDDEN");
    String current = key();
    long now = System.currentTimeMillis();
    db.exec(
        "INSERT INTO"
            + " bookings(id,resource_id,user_id,start_at,end_at,planned_end_at,people,status,created_at)"
            + " VALUES(?,'a2-s04',?,?,?,?,1,'checked_in',?)",
        current,
        user,
        now - 60000,
        now + 3600000,
        now + 3600000,
        now);
    ok("POST", "/space/bookings/" + current + "/end", Map.of(), a, null, 200);
    call(
        "POST",
        "/space/bookings/" + current + "/end",
        Map.of(),
        a,
        null,
        409,
        "INVALID_STATE_TRANSITION");
    assertNotNull(db.required("SELECT ended_at FROM bookings WHERE id=?", current).get("ended_at"));
  }

  @Test
  void copyReturnShelvingAndFifoWaitlist() throws Exception {
    String admin = user("admin"), a = user("member"), b = user("member"), c = user("member");
    long reader = uid(a);
    var rows =
        Api.map(
            "rows",
            List.of(
                Api.map(
                    "title",
                    "单册测试-" + key(),
                    "author",
                    "作者",
                    "category",
                    "技术",
                    "location",
                    "A-01",
                    "quantity",
                    1)));
    String importKey = key();
    var imported = ok("POST", "/space/library/imports", rows, admin, importKey, 201);
    assertEquals(imported, ok("POST", "/space/library/imports", rows, admin, importKey, 200));
    long book = ((Number) ((List<?>) imported.get("bookIds")).getFirst()).longValue();
    call("GET", "/space/library/copies", null, a, null, 403, "FORBIDDEN");
    var copy = db.required("SELECT * FROM library_copies WHERE book_id=?", book);
    long copyId = Api.num(copy, "id");
    String barcode = Api.str(copy, "barcode");
    ok("POST", "/library/books/" + book + "/borrow", Map.of(), a, null, 201);
    long loan = db.count("SELECT active_loan_id FROM library_copies WHERE id=?", copyId);
    var first = ok("POST", "/space/waitlist", Api.map("bookId", book), b, key(), 201);
    var second = ok("POST", "/space/waitlist", Api.map("bookId", book), c, key(), 201);
    var pickup =
        Api.map("barcode", barcode, "action", "pickup", "readerId", uid(b), "reason", "核验取书");
    call("POST", "/space/library/scan", pickup, admin, null, 403, "NOT_OWNER");
    pickup.put("readerId", reader);
    ok("POST", "/space/library/scan", pickup, admin, null, 200);
    call("POST", "/space/library/scan", pickup, admin, null, 409, "INVALID_STATE_TRANSITION");
    var returned = Api.map("barcode", barcode, "action", "return", "reason", "已验收完好");
    ok("POST", "/space/library/scan", returned, admin, null, 200);
    call("POST", "/space/library/scan", returned, admin, null, 409, "INVALID_STATE_TRANSITION");
    assertEquals(
        "AWAITING_SHELF",
        db.required("SELECT status FROM library_copies WHERE id=?", copyId).get("status"));
    ops.mutate(
        uid(b),
        null,
        "test",
        Map.of(),
        false,
        200,
        () -> waits.allocate(uncheckedUid(b), Api.num(first, "id")));
    assertEquals(
        "WAITING",
        db.required("SELECT status FROM library_waitlist WHERE id=?", first.get("id"))
            .get("status"));
    ok(
        "POST",
        "/space/library/copies/" + copyId + "/state",
        Api.map("status", "AVAILABLE", "location", "A-02", "reason", "上架完成"),
        admin,
        null,
        200);
    call(
        "POST",
        "/library/books/" + book + "/borrow",
        Map.of(),
        a,
        null,
        409,
        "INVALID_STATE_TRANSITION");
    ops.mutate(
        uid(c),
        null,
        "test",
        Map.of(),
        false,
        200,
        () -> waits.allocate(uncheckedUid(c), Api.num(second, "id")));
    assertEquals(
        "WAITING",
        db.required("SELECT status FROM library_waitlist WHERE id=?", second.get("id"))
            .get("status"));
    ops.mutate(
        uid(b),
        null,
        "test",
        Map.of(),
        false,
        200,
        () -> waits.allocate(uncheckedUid(b), Api.num(first, "id")));
    assertEquals(
        "OFFERED",
        db.required("SELECT status FROM library_waitlist WHERE id=?", first.get("id"))
            .get("status"));
    assertEquals(
        1,
        db.count(
            "SELECT COUNT(*) FROM library_loans WHERE copy_id=? AND status='requested'", copyId));
    assertEquals(
        "returned", db.required("SELECT status FROM library_loans WHERE id=?", loan).get("status"));
    ok("POST", "/space/waitlist/" + first.get("id") + "/cancel", Map.of(), b, null, 200);
    ops.mutate(
        uid(c),
        null,
        "test",
        Map.of(),
        false,
        200,
        () -> waits.allocate(uncheckedUid(c), Api.num(second, "id")));
    assertEquals(
        "OFFERED",
        db.required("SELECT status FROM library_waitlist WHERE id=?", second.get("id"))
            .get("status"));
  }

  long uncheckedUid(String token) {
    try {
      return uid(token);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  @Test
  void ticketsOwnershipProgressAndModerationFeedback() throws Exception {
    String a = user("member"), b = user("member"), admin = user("admin");
    call(
        "POST",
        "/space/tickets",
        Api.map("type", "APPEAL", "title", "申诉", "body", "情况说明"),
        a,
        key(),
        400,
        "VALIDATION_FAILED");
    String requestKey = key();
    var input = Api.map("type", "FAULT", "title", "插座故障", "body", "电源不通，请检修");
    var ticket = ok("POST", "/space/tickets", input, a, requestKey, 201);
    assertEquals(ticket, ok("POST", "/space/tickets", input, a, requestKey, 200));
    String path = "/space/tickets/" + ticket.get("id");
    call("GET", path, null, b, null, 403, "NOT_OWNER");
    call("GET", "/space/tickets?staff=true", null, a, null, 403, "FORBIDDEN");
    ok(
        "POST",
        path + "/events",
        Api.map("status", "IN_PROGRESS", "body", "已安排排查"),
        admin,
        key(),
        200);
    ok(
        "POST",
        path + "/events",
        Api.map("status", "WAITING_USER", "body", "请补充位置"),
        admin,
        key(),
        200);
    ok("POST", path + "/events", Api.map("status", "IN_PROGRESS", "body", "三楼A区"), a, key(), 200);
    ok("POST", path + "/events", Api.map("status", "RESOLVED", "body", "已修复插座"), admin, key(), 200);
    ok("POST", path + "/events", Api.map("status", "CLOSED", "body", "已确认恢复"), a, key(), 200);
    call(
        "POST",
        path + "/events",
        Api.map("status", "IN_PROGRESS", "body", "重复办理"),
        admin,
        null,
        409,
        "INVALID_STATE_TRANSITION");
    var post =
        ok(
            "POST",
            "/forum/posts",
            Api.map("category", "study", "title", "内容测试", "body", "被审核内容"),
            a,
            null,
            201);
    long postId = Api.num(post, "id");
    ok("POST", "/forum/posts/" + postId + "/report", Api.map("reason", "审核测试"), b, null, 200);
    long report = db.count("SELECT id FROM forum_reports WHERE post_id=?", postId);
    ok(
        "POST",
        "/admin/forum-reports/" + report,
        Api.map("decision", "hide", "reason", "违规内容已隐藏"),
        admin,
        null,
        200);
    assertEquals(
        1,
        db.count(
            "SELECT COUNT(*) FROM notifications WHERE user_id=? AND event_key=?",
            uid(b),
            "forum.report:" + report));
    assertEquals(
        "违规内容已隐藏",
        db.required("SELECT response FROM forum_reports WHERE id=?", report).get("response"));
    assertEquals(
        1,
        db.count(
            "SELECT COUNT(*) FROM forum_actions WHERE post_id=? AND user_id=?", postId, uid(a)));
    call(
        "GET",
        "/space/reports?startTime=2026-11-01T00:00:00Z&endTime=2026-11-30T00:00:00Z",
        null,
        a,
        null,
        403,
        "FORBIDDEN");
    ok(
        "GET",
        "/space/reports?startTime=2026-11-01T00:00:00Z&endTime=2026-11-30T00:00:00Z",
        null,
        admin,
        null,
        200);
  }

  @Test
  void importValidationIsAtomic() throws Exception {
    String admin = user("admin");
    long count = db.count("SELECT COUNT(*) FROM library_books");
    var good =
        Api.map("title", "导入", "author", "作者", "category", "技术", "location", "A-01", "quantity", 2);
    var bad =
        Api.map(
            "title", "错误", "author", "作者", "category", "技术", "location", "A-01", "quantity", -1);
    var input = Api.map("rows", List.of(good, bad));
    call("POST", "/space/library/imports", input, admin, key(), 400, "VALIDATION_FAILED");
    assertEquals(count, db.count("SELECT COUNT(*) FROM library_books"));
  }

  @Test
  void spaceQueueReservesOnlyAfterRelease() throws Exception {
    String a = user("member"), b = user("member"), c = user("member");
    long user = uid(b);
    String day = java.time.LocalDate.now(Catalog.ZONE).plusDays(1).toString();
    var body =
        Api.map(
            "resourceId",
            "a2-s18",
            "date",
            day,
            "start",
            "09:43",
            "end",
            "10:43",
            "requestKey",
            key());
    var booked = ok("POST", "/bookings", body, a, null, 201);
    var input =
        Api.map(
            "resourceId",
            "a2-s18",
            "startTime",
            day + "T09:43:00+08:00",
            "endTime",
            day + "T10:43:00+08:00",
            "autoReserve",
            false);
    call("POST", "/space/space-waitlist", input, b, key(), 400, "VALIDATION_FAILED");
    input.put("autoReserve", true);
    var waiting = ok("POST", "/space/space-waitlist", input, b, key(), 201);
    long id = Api.num(waiting, "id");
    ops.mutate(user, null, "test", Map.of(), false, 200, () -> spaces.allocate(user, id));
    assertEquals(
        "WAITING", db.required("SELECT status FROM space_waitlist WHERE id=?", id).get("status"));
    ok("POST", "/bookings/" + booked.get("id") + "/cancel", Map.of(), a, null, 200);
    body.put("requestKey", key());
    call("POST", "/bookings", body, c, null, 409, "INVALID_STATE_TRANSITION");
    ops.mutate(user, null, "test", Map.of(), false, 200, () -> spaces.allocate(user, id));
    assertEquals(
        "FULFILLED", db.required("SELECT status FROM space_waitlist WHERE id=?", id).get("status"));
    assertEquals(
        1,
        db.count(
            "SELECT COUNT(*) FROM bookings WHERE user_id=? AND resource_id='a2-s18' AND"
                + " status='booked'",
            user));
    call(
        "POST",
        "/space/space-waitlist/" + id + "/cancel",
        Map.of(),
        b,
        null,
        409,
        "INVALID_STATE_TRANSITION");
  }

  @Test
  void copyMovementAndLossDoNotInventAReturn() throws Exception {
    String admin = user("admin"), reader = user("member");
    var imported =
        ok(
            "POST",
            "/space/library/imports",
            Api.map(
                "rows",
                List.of(
                    Api.map(
                        "title",
                        "异常单册-" + key(),
                        "author",
                        "作者",
                        "category",
                        "技术",
                        "location",
                        "A-01",
                        "quantity",
                        1))),
            admin,
            key(),
            201);
    long book = ((Number) ((List<?>) imported.get("bookIds")).getFirst()).longValue();
    var copy = db.required("SELECT * FROM library_copies WHERE book_id=?", book);
    long id = Api.num(copy, "id");
    var move = Api.map("status", "AVAILABLE", "location", "B-03", "reason", "调整存放书架");
    ok("POST", "/space/library/copies/" + id + "/state", move, admin, null, 200);
    call(
        "POST",
        "/space/library/copies/" + id + "/state",
        move,
        admin,
        null,
        409,
        "INVALID_STATE_TRANSITION");
    assertEquals(
        "B-03", db.required("SELECT location FROM library_copies WHERE id=?", id).get("location"));
    ok("POST", "/library/books/" + book + "/borrow", Map.of(), reader, null, 201);
    long loan = db.count("SELECT active_loan_id FROM library_copies WHERE id=?", id);
    ok(
        "POST",
        "/space/library/scan",
        Api.map(
            "action",
            "pickup",
            "barcode",
            copy.get("barcode"),
            "readerId",
            uid(reader),
            "reason",
            "本人核验"),
        admin,
        null,
        200);
    ok(
        "POST",
        "/space/library/scan",
        Api.map(
            "action",
            "return",
            "barcode",
            copy.get("barcode"),
            "condition",
            "LOST",
            "reason",
            "已核实遗失"),
        admin,
        null,
        200);
    var row = db.required("SELECT * FROM library_loans WHERE id=?", loan);
    assertEquals("lost", row.get("status"));
    assertNull(row.get("returned_at"));
    assertEquals(
        "LOST", db.required("SELECT status FROM library_copies WHERE id=?", id).get("status"));
    call(
        "POST",
        "/space/library/copies/" + id + "/state",
        Api.map("status", "AVAILABLE", "reason", "试图绕过验收"),
        admin,
        null,
        409,
        "INVALID_STATE_TRANSITION");
    ok(
        "POST",
        "/space/library/copies/" + id + "/state",
        Api.map("status", "AWAITING_SHELF", "reason", "已找回，等待验收"),
        admin,
        null,
        200);
    ok(
        "POST",
        "/space/library/copies/" + id + "/state",
        Api.map("status", "AVAILABLE", "reason", "验收后上架"),
        admin,
        null,
        200);
  }
}
