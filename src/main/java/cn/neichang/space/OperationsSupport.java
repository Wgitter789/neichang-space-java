package cn.neichang.space;

import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class OperationsSupport {
  final Store db;
  final ObjectMapper json;
  final Clock clock;

  OperationsSupport(Store db, ObjectMapper json, Clock clock) {
    this.db = db;
    this.json = json;
    this.clock = clock;
  }

  record Page(int page, int size) {
    long offset() {
      return (long) (page - 1) * size;
    }
  }

  static Page paging(int page, int size) {
    return new Page(Math.max(1, page), size < 1 ? 10 : Math.min(50, size));
  }

  static Object page(List<?> list, long total, Page p) {
    return Api.map("list", list, "total", total, "page", p.page(), "size", p.size());
  }

  static String iso(Object value) {
    return value == null ? null : Instant.ofEpochMilli(((Number) value).longValue()).toString();
  }

  static long time(Object value) {
    if (!(value instanceof String s) || !s.matches("\\d{4}-\\d{2}-\\d{2}T.+(Z|[+-]\\d{2}:\\d{2})"))
      throw Api.fail(400, "时间必须使用带偏移的 ISO-8601 格式");
    try {
      return OffsetDateTime.parse(s).toInstant().toEpochMilli();
    } catch (Exception e) {
      throw Api.fail(400, "时间格式无效");
    }
  }

  static Api.Failure state(String message) {
    return new Api.Failure(409, "INVALID_STATE_TRANSITION", message);
  }

  static Api.Failure owner() {
    return new Api.Failure(403, "NOT_OWNER", "只能操作自己的记录");
  }

  void notify(long user, String event, String title, String body, String href) {
    db.exec(
        "INSERT IGNORE INTO notifications(user_id,event_key,title,body,href,created_at)"
            + " VALUES(?,?,?,?,?,?)",
        user,
        event,
        title,
        body,
        href,
        clock.millis());
  }

  JsonNode canonical(JsonNode value) {
    if (value.isObject()) {
      var sorted = new TreeMap<String, JsonNode>();
      value.properties().forEach(e -> sorted.put(e.getKey(), canonical(e.getValue())));
      return json.createObjectNode().setAll(sorted);
    }
    if (value.isArray()) {
      var result = json.createArrayNode();
      value.forEach(v -> result.add(canonical(v)));
      return result;
    }
    return value;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public ResponseEntity<Api.Envelope> mutate(
      long user,
      String key,
      String scope,
      Object body,
      boolean required,
      int initial,
      Supplier<Object> action) {
    if ((key == null || key.isBlank()) && required)
      throw new Api.Failure(400, "IDEMPOTENCY_KEY_REQUIRED", "请提供 Idempotency-Key");
    db.userLock(user);
    if (key == null || key.isBlank()) return response(initial, action.get());
    byte[] bytes = key.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    if (bytes.length > 255) throw Api.fail(400, "幂等键过长");
    String fingerprint =
        AuthService.hash(scope + "\n" + json.writeValueAsString(canonical(json.valueToTree(body))));
    db.exec(
        "INSERT IGNORE INTO operation_keys(user_id,request_key,fingerprint) VALUES(?,?,?)",
        user,
        bytes,
        fingerprint);
    var entry =
        db.required(
            "SELECT * FROM operation_keys WHERE user_id=? AND request_key=? FOR UPDATE",
            user,
            bytes);
    if (Api.num(entry, "expires_at") > clock.millis()) {
      if (!fingerprint.equals(entry.get("fingerprint")))
        throw new Api.Failure(409, "IDEMPOTENCY_KEY_CONFLICT", "同一幂等键不能用于不同操作或内容");
      return Api.ok(json.readTree(Api.str(entry, "response_json")));
    }
    Object result = action.get();
    db.exec(
        "UPDATE operation_keys SET fingerprint=?,response_json=?,expires_at=? WHERE user_id=? AND"
            + " request_key=?",
        fingerprint,
        json.writeValueAsString(result),
        clock.millis() + 86400000,
        user,
        bytes);
    return response(initial, result);
  }

  ResponseEntity<Api.Envelope> response(int status, Object value) {
    return status == 201 ? Api.created(value) : Api.ok(value);
  }
}
