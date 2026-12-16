package cn.neichang.space;

import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 运营模块的分页、时间、通知和幂等写入公共能力。
 * mutate 在同一事务内执行用户加锁、幂等键核验、业务操作与结果缓存，供多个业务模块复用。
 */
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

  /**
   * 分页相关的数据记录，集中携带页码、每页数量或列表结果。
   */
  record Page(int page, int size) {
    /**
     * 将从一开始的页码换算为 SQL 偏移量，使用 long 参与乘法。
     */
    long offset() {
      return (long) (page - 1) * size;
    }
  }

  /**
   * 规范化页码与每页数量，页码至少一、单页最多五十条。
   */
  static Page paging(int page, int size) {
    return new Page(Math.max(1, page), size < 1 ? 10 : Math.min(50, size));
  }

  /**
   * 组合列表、总数和规范化分页参数。
   */
  static Object page(List<?> list, long total, Page p) {
    return Api.map("list", list, "total", total, "page", p.page(), "size", p.size());
  }

  /**
   * 将可为空的毫秒时间转换为 UTC ISO-8601 字符串。
   */
  static String iso(Object value) {
    return value == null ? null : Instant.ofEpochMilli(((Number) value).longValue()).toString();
  }

  /**
   * 要求带偏移量的 ISO-8601 输入并转换为毫秒，避免由服务器默认时区解释时间。
   */
  static long time(Object value) {
    if (!(value instanceof String s) || !s.matches("\\d{4}-\\d{2}-\\d{2}T.+(Z|[+-]\\d{2}:\\d{2})"))
      throw Api.fail(400, "时间必须使用带偏移的 ISO-8601 格式");
    try {
      return OffsetDateTime.parse(s).toInstant().toEpochMilli();
    } catch (Exception e) {
      throw Api.fail(400, "时间格式无效");
    }
  }

  /**
   * 构造状态流转不允许的 409 业务异常。
   */
  static Api.Failure state(String message) {
    return new Api.Failure(409, "INVALID_STATE_TRANSITION", message);
  }

  /**
   * 构造只能操作本人记录的 403 业务异常。
   */
  static Api.Failure owner() {
    return new Api.Failure(403, "NOT_OWNER", "只能操作自己的记录");
  }

  /**
   * 插入站内通知，使用用户与事件键的唯一约束防止重复通知。
   */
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

  /**
   * 递归排序 JSON 对象键，保留数组顺序，为请求指纹提供稳定表示。
   */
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

  /**
   * 在 READ_COMMITTED 事务中执行写操作及幂等结果记录。
   * 先锁用户；有键时核对作用域与规范化正文指纹。同键同内容在有效期内返回缓存，不同内容拒绝；首次结果保存 24 小时。
   */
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
    // 作用域参与指纹，避免同一个幂等键在不同业务动作之间被误用；对象字段顺序不影响指纹。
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
    // 只在缓存仍有效时回放；回放沿用当前实现的普通成功响应，不再次执行业务动作。
    if (Api.num(entry, "expires_at") > clock.millis()) {
      if (!fingerprint.equals(entry.get("fingerprint")))
        throw new Api.Failure(409, "IDEMPOTENCY_KEY_CONFLICT", "同一幂等键不能用于不同操作或内容");
      return Api.ok(json.readTree(Api.str(entry, "response_json")));
    }
    // 业务写入与幂等响应在同一事务提交；业务异常时不会留下成功响应缓存。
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

  /**
   * 按入口指定的状态在 201 创建响应和普通成功响应之间选择。
   */
  ResponseEntity<Api.Envelope> response(int status, Object value) {
    return status == 201 ? Api.created(value) : Api.ok(value);
  }
}
