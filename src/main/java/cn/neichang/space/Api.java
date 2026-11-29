package cn.neichang.space;

import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

final class Api {
  record Envelope(String code, String message, Object data, String traceId) {}

  static ResponseEntity<Envelope> ok(Object data) {
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(new Envelope("OK", "success", data, UUID.randomUUID().toString()));
  }

  static ResponseEntity<Envelope> created(Object data) {
    return ResponseEntity.status(201)
        .header("Cache-Control", "no-store")
        .body(new Envelope("OK", "success", data, UUID.randomUUID().toString()));
  }

  static ResponseEntity<Envelope> accepted(Object data) {
    return ResponseEntity.status(202)
        .header("Cache-Control", "no-store")
        .body(new Envelope("OK", "success", data, UUID.randomUUID().toString()));
  }

  static class Failure extends RuntimeException {
    final int status;
    final String code;

    Failure(int status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }

  static Failure fail(int status, String message) {
    return new Failure(
        status,
        status == 401
            ? "UNAUTHORIZED"
            : status == 403
                ? "FORBIDDEN"
                : status == 404
                    ? "RESOURCE_NOT_FOUND"
                    : status == 500
                        ? "INTERNAL_ERROR"
                        : status == 409 ? "INVALID_STATE_TRANSITION" : "VALIDATION_FAILED",
        message);
  }

  static String text(Map<String, Object> data, String key, int max) {
    Object value = data.get(key);
    if (!(value instanceof String)) throw fail(400, "请填写" + key);
    String s = ((String) value).trim();
    if (s.isEmpty() || s.codePointCount(0, s.length()) > max)
      throw fail(400, key + "长度应为1–" + max + "字");
    return s;
  }

  static String optional(Map<String, Object> data, String key, int max) {
    if (data.get(key) == null || "".equals(data.get(key))) return "";
    return text(data, key, max);
  }

  static long number(Object value) {
    if (!(value instanceof Number n) || n.doubleValue() != n.longValue()) throw fail(400, "请输入整数");
    return n.longValue();
  }

  static long num(Map<String, Object> map, String key) {
    return map.get(key) == null ? 0 : ((Number) map.get(key)).longValue();
  }

  static String str(Map<String, Object> map, String key) {
    return Objects.toString(map.get(key), "");
  }

  static Map<String, Object> map(Object... pairs) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
    return out;
  }
}

@RestControllerAdvice
class Errors {
  @ExceptionHandler(Api.Failure.class)
  ResponseEntity<Api.Envelope> failure(Api.Failure e) {
    return ResponseEntity.status(e.status)
        .body(new Api.Envelope(e.code, e.getMessage(), null, UUID.randomUUID().toString()));
  }

  @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
  ResponseEntity<Api.Envelope> invalid(Exception e) {
    return failure(Api.fail(400, "请求格式有误"));
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  ResponseEntity<Api.Envelope> conflict(Exception e) {
    return failure(Api.fail(409, "数据状态冲突，请刷新后重试"));
  }

  @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
  ResponseEntity<Api.Envelope> notFound(Exception e) {
    return failure(Api.fail(404, "页面或接口不存在"));
  }

  @ExceptionHandler({
    org.springframework.web.bind.MissingServletRequestParameterException.class,
    org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<Api.Envelope> missingParameter(Exception e) {
    return failure(Api.fail(400, "请求参数缺失或格式有误"));
  }

  @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
  ResponseEntity<Api.Envelope> unsupportedMethod(Exception e) {
    return failure(new Api.Failure(405, "METHOD_NOT_ALLOWED", "请求方法不支持"));
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<Api.Envelope> unexpected(Exception e) {
    org.slf4j.LoggerFactory.getLogger(Errors.class).error("Request failed", e);
    return failure(Api.fail(500, "服务暂时不可用，请重试"));
  }
}
