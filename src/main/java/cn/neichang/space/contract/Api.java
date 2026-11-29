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

final class Api {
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

    Failure fail() {
      return new Failure(this);
    }
  }

  static final class Failure extends RuntimeException {
    final Error error;

    Failure(Error error) {
      super(error.message);
      this.error = error;
    }
  }

  record Envelope(String code, String message, Object data, String traceId) {}

  private static final String TRACE = "traceId";
  private static final Pattern OFFSET_TIME =
      Pattern.compile(
          "\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d{1,9})?)?(?:Z|[+-]\\d{2}:\\d{2})");

  static ResponseEntity<Envelope> ok(int http, Object data) {
    return ResponseEntity.status(http)
        .header("Cache-Control", "no-store")
        .body(new Envelope("OK", "success", data, MDC.get(TRACE)));
  }

  static Envelope error(Error error) {
    return new Envelope(error.name(), error.message, null, MDC.get(TRACE));
  }

  static void writeError(HttpServletResponse response, ObjectMapper mapper, Error error)
      throws IOException {
    response.setStatus(error.http);
    response.setContentType("application/json;charset=UTF-8");
    response.setHeader("Cache-Control", "no-store");
    mapper.writeValue(response.getOutputStream(), error(error));
  }

  static JsonNode object(JsonNode input) {
    if (input == null || !input.isObject()) throw Error.VALIDATION_FAILED.fail();
    return input;
  }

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

  static int integer(JsonNode node, int min, int max) {
    if (node == null || !node.isIntegralNumber() || !node.canConvertToInt())
      throw Error.VALIDATION_FAILED.fail();
    int value = node.intValue();
    if (value < min || value > max) throw Error.VALIDATION_FAILED.fail();
    return value;
  }

  static long id(JsonNode node) {
    if (node == null
        || !node.isIntegralNumber()
        || !node.canConvertToLong()
        || node.longValue() < 1) throw Error.VALIDATION_FAILED.fail();
    return node.longValue();
  }

  static Long queryId(String raw) {
    if (raw == null) return null;
    try {
      long value = Long.parseLong(raw);
      if (value > 0) return value;
    } catch (NumberFormatException ignored) {
    }
    throw Error.VALIDATION_FAILED.fail();
  }

  static <T extends Enum<T>> T choice(Class<T> type, String value) {
    if (value == null) return null;
    try {
      return Enum.valueOf(type, value);
    } catch (IllegalArgumentException ignored) {
      throw Error.VALIDATION_FAILED.fail();
    }
  }

  static Domain.PageArgs paging(String rawPage, String rawSize) {
    try {
      int page = rawPage == null ? 1 : Integer.parseInt(rawPage);
      int size = rawSize == null ? 10 : Integer.parseInt(rawSize);
      return new Domain.PageArgs(Math.max(1, page), size < 1 ? 10 : Math.min(50, size));
    } catch (NumberFormatException ignored) {
      throw Error.VALIDATION_FAILED.fail();
    }
  }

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

  @Component
  @Order(Ordered.HIGHEST_PRECEDENCE)
  static class TraceFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(
        HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
      try (var ignored = MDC.putCloseable(TRACE, UUID.randomUUID().toString().replace("-", ""))) {
        chain.doFilter(request, response);
      }
    }
  }

  @Order(-10)
  @RestControllerAdvice(basePackageClasses = GearController.class)
  static class Errors {
    @ExceptionHandler(Failure.class)
    ResponseEntity<Envelope> business(Failure failure) {
      return respond(failure.error);
    }

    @ExceptionHandler({
      HttpMessageNotReadableException.class,
      MethodArgumentTypeMismatchException.class,
      HttpMediaTypeNotSupportedException.class,
      HttpRequestMethodNotSupportedException.class
    })
    ResponseEntity<Envelope> invalid(Exception failure) {
      return respond(Error.VALIDATION_FAILED);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Envelope> missing(Exception failure) {
      return respond(Error.RESOURCE_NOT_FOUND);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Envelope> unexpected(Exception failure) {
      LoggerFactory.getLogger(Errors.class)
          .error("Request failure traceId={}", MDC.get(TRACE), failure);
      return respond(Error.INTERNAL_ERROR);
    }

    private ResponseEntity<Envelope> respond(Error error) {
      return ResponseEntity.status(error.http)
          .header("Cache-Control", "no-store")
          .body(Api.error(error));
    }
  }
}
