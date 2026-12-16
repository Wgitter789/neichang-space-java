package cn.neichang.space.contract;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.stereotype.Component;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 设备借用契约的响应、参数校验、追踪与异常工具。
 * 与学习空间 Api 分属不同包，保持设备契约既有错误枚举、时间精度和响应语义。
 */
final class Api {
  /**
   * 设备契约错误码及对应 HTTP 状态和用户消息。
   */
  enum Error {
    VALIDATION_FAILED(400, "请检查填写内容或查询参数"),
    INVALID_TIME_RANGE(400, "请选择有效的借用时段"),
    IDEMPOTENCY_KEY_REQUIRED(400, "创建请求缺少幂等键"),
    UNAUTHORIZED(401, "登录信息无效或已过期"),
    FORBIDDEN(403, "当前账号没有此操作权限"),
    NOT_OWNER(403, "这不是你的申请"),
    SELF_APPROVAL_FORBIDDEN(403, "不能审批自己提交的申请"),
    RESOURCE_NOT_FOUND(404, "未找到该资源"),
    INSUFFICIENT_AVAILABILITY(409, "该时段可借数量不足，请调整时段或数量"),
    EQUIPMENT_UNAVAILABLE(409, "器材当前不可预约"),
    INVALID_STATE_TRANSITION(409, "当前状态不允许此操作"),
    DUPLICATE_EQUIPMENT(409, "同名同型号器材已存在"),
    QUANTITY_REDUCTION_NOT_ALLOWED(409, "存在有效申请，不能减少库存"),
    ACTIVE_REQUESTS_EXIST(409, "存在有效申请，不能报废器材"),
    IDEMPOTENCY_KEY_CONFLICT(409, "此请求编号已用于其他内容"),
    INTERNAL_ERROR(500, "服务暂时无法完成操作，请稍后重试");

    final int http;
    final String message;

    Error(int http, String message) {
      this.http = http;
      this.message = message;
    }

    /**
     * 根据当前错误枚举创建携带 HTTP 状态和业务消息的异常。
     */
    Failure fail() {
      return new Failure(this);
    }
  }

  /**
   * 携带业务错误信息的运行时异常，由对应异常处理器转换为 HTTP 响应。
   */
  static final class Failure extends RuntimeException {
    final Error error;

    Failure(Error error) {
      super(error.message);
      this.error = error;
    }
  }

  /**
   * 统一响应结构：业务码、消息、数据与请求追踪编号。
   */
  record Envelope(String code, String message, Object data, String traceId) {}

  private static final String TRACE = "traceId";
  private static final Pattern OFFSET_TIME =
      Pattern.compile(
          "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d{1,9})?)?(?:Z|[+-]\\d{2}:\\d{2})");

  /**
   * 按调用方指定的 HTTP 状态返回成功响应，追踪编号来自当前 MDC 上下文。
   */
  static ResponseEntity<Envelope> ok(int http, Object data) {
    return ResponseEntity.status(http)
        .header("Cache-Control", "no-store")
        .body(new Envelope("OK", "success", data, MDC.get(TRACE)));
  }

  /**
   * 使用契约错误枚举生成错误响应，保留当前请求的追踪编号。
   */
  static Envelope error(Error error) {
    return new Envelope(error.name(), error.message, null, MDC.get(TRACE));
  }

  /**
   * 在过滤器等直接写响应的场景输出统一 JSON 错误及缓存头。
   */
  static void writeError(HttpServletResponse response, ObjectMapper mapper, Error error)
      throws IOException {
    response.setStatus(error.http);
    response.setContentType("application/json;charset=UTF-8");
    response.setHeader("Cache-Control", "no-store");
    mapper.writeValue(response.getOutputStream(), error(error));
  }

  /**
   * 要求请求正文为 JSON 对象，拒绝空值及其他 JSON 类型。
   */
  static JsonNode object(JsonNode input) {
    if (input == null || !input.isObject()) throw Error.VALIDATION_FAILED.fail();
    return input;
  }

  /**
   * 按可空标记、Unicode 码点长度和非空白规则校验文本，保持原文本值。
   */
  static String text(JsonNode node, int min, int max, boolean nullable) {
    if (node == null || node.isNull()) {
      if (nullable) return null;
      throw Error.VALIDATION_FAILED.fail();
    }
    if (!node.isTextual()) throw Error.VALIDATION_FAILED.fail();
    String value = node.textValue();
    int length = value.codePointCount(0, value.length());
    if (length < min || length > max || (min > 0 && value.isBlank()))
      throw Error.VALIDATION_FAILED.fail();
    return value;
  }

  /**
   * 要求可转换为 int 的 JSON 整数，并检查闭区间上下限。
   */
  static int integer(JsonNode node, int min, int max) {
    if (node == null || !node.isIntegralNumber() || !node.canConvertToInt())
      throw Error.VALIDATION_FAILED.fail();
    int value = node.intValue();
    if (value < min || value > max) throw Error.VALIDATION_FAILED.fail();
    return value;
  }

  /**
   * 要求正的、可转换为 long 的 JSON 整数编号。
   */
  static long id(JsonNode node) {
    if (node == null
        || !node.isIntegralNumber()
        || !node.canConvertToLong()
        || node.longValue() < 1) throw Error.VALIDATION_FAILED.fail();
    return node.longValue();
  }

  /**
   * 将可选查询参数转换为正整数编号，未提供时返回 null。
   */
  static Long queryId(String raw) {
    if (raw == null) return null;
    try {
      long value = Long.parseLong(raw);
      if (value > 0) return value;
    } catch (NumberFormatException ignored) {
    }
    throw Error.VALIDATION_FAILED.fail();
  }

  /**
   * 将文本严格匹配到枚举名称，未知值转换为参数校验错误。
   */
  static <T extends Enum<T>> T choice(Class<T> type, String value) {
    if (value == null) return null;
    try {
      return Enum.valueOf(type, value);
    } catch (IllegalArgumentException ignored) {
      throw Error.VALIDATION_FAILED.fail();
    }
  }

  /**
   * 解析分页查询参数，页码至少一、默认十条、单页最多五十条。
   */
  static Domain.PageArgs paging(String rawPage, String rawSize) {
    try {
      int page = rawPage == null ? 1 : Integer.parseInt(rawPage);
      int size = rawSize == null ? 10 : Integer.parseInt(rawSize);
      return new Domain.PageArgs(Math.max(1, page), size < 1 ? 10 : Math.min(50, size));
    } catch (NumberFormatException ignored) {
      throw Error.VALIDATION_FAILED.fail();
    }
  }

  /**
   * 解析带偏移时间为 UTC 语义的 LocalDateTime，并截断到微秒。
   * 限制年份范围以适配数据库，避免依赖机器默认时区。
   */
  static LocalDateTime time(String raw) {
    if (!OFFSET_TIME.matcher(raw).matches()) throw Error.VALIDATION_FAILED.fail();
    try {
      var utc = LocalDateTime.ofInstant(OffsetDateTime.parse(raw).toInstant(), ZoneOffset.UTC);
      if (utc.getYear() < 1000 || utc.getYear() > 9999) throw Error.VALIDATION_FAILED.fail();
      return utc.truncatedTo(ChronoUnit.MICROS);
    } catch (DateTimeParseException ignored) {
      throw Error.VALIDATION_FAILED.fail();
    }
  }

  /**
   * 为每次请求设置并清理 MDC 追踪编号的过滤器。
   */
  @Component
  @Order(Ordered.HIGHEST_PRECEDENCE)
  static class TraceFilter extends OncePerRequestFilter {
    /**
     * 为请求创建追踪编号并放入 MDC，过滤链执行结束时自动清理，避免线程复用串号。
     */
    @Override
    protected void doFilterInternal(
        HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
      try (var ignored = MDC.putCloseable(TRACE, UUID.randomUUID().toString().replace("-", ""))) {
        chain.doFilter(request, response);
      }
    }
  }

  /**
   * 仅作用于设备契约控制器包的优先异常处理器。
   * 按契约错误枚举生成响应，并沿用请求 MDC 中的追踪编号。
   */
  @Order(-10)
  @RestControllerAdvice(basePackageClasses = GearController.class)
  static class Errors {
    /**
     * 按契约业务异常中的错误枚举返回响应。
     */
    @ExceptionHandler(Failure.class)
    ResponseEntity<Envelope> business(Failure failure) {
      return respond(failure.error);
    }

    /**
     * 将请求格式、类型、媒体类型或方法不符映射为契约参数错误。
     */
    @ExceptionHandler({
      HttpMessageNotReadableException.class,
      MethodArgumentTypeMismatchException.class,
      HttpMediaTypeNotSupportedException.class,
      HttpRequestMethodNotSupportedException.class
    })
    ResponseEntity<Envelope> invalid(Exception failure) {
      return respond(Error.VALIDATION_FAILED);
    }

    /**
     * 将缺失资源映射为契约的资源未找到错误。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Envelope> missing(Exception failure) {
      return respond(Error.RESOURCE_NOT_FOUND);
    }

    /**
     * 将异常详情记录到服务端并附带追踪编号，对外返回通用内部错误。
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<Envelope> unexpected(Exception failure) {
      LoggerFactory.getLogger(Errors.class)
          .error("Request failure traceId={}", MDC.get(TRACE), failure);
      return respond(Error.INTERNAL_ERROR);
    }

    /**
     * 从错误枚举生成对应 HTTP 状态及禁止缓存的响应。
     */
    private ResponseEntity<Envelope> respond(Error error) {
      return ResponseEntity.status(error.http)
          .header("Cache-Control", "no-store")
          .body(Api.error(error));
    }
  }
}
