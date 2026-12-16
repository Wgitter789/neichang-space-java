package cn.neichang.space;

import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

/**
 * 学习空间 API 的响应封装与参数校验工具。
 * 集中创建成功响应、业务异常和 Map 数据结构，减少各接口重复拼装响应的代码。
 */
final class Api {
  /**
   * 统一响应结构：业务码、消息、数据与请求追踪编号。
   */
  record Envelope(String code, String message, Object data, String traceId) {}

  /**
   * 创建 HTTP 200 成功响应，并附加禁止存储的缓存头和随机追踪编号。
   */
  static ResponseEntity<Envelope> ok(Object data) {
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .body(new Envelope("OK", "success", data, UUID.randomUUID().toString()));
  }

  /**
   * 创建 HTTP 201 响应，用于表达资源首次创建成功。
   */
  static ResponseEntity<Envelope> created(Object data) {
    return ResponseEntity.status(201)
        .header("Cache-Control", "no-store")
        .body(new Envelope("OK", "success", data, UUID.randomUUID().toString()));
  }

  /**
   * 创建 HTTP 202 响应，用于表示请求已受理。
   */
  static ResponseEntity<Envelope> accepted(Object data) {
    return ResponseEntity.status(202)
        .header("Cache-Control", "no-store")
        .body(new Envelope("OK", "success", data, UUID.randomUUID().toString()));
  }

  /**
   * 携带业务错误信息的运行时异常，由对应异常处理器转换为 HTTP 响应。
   */
  static class Failure extends RuntimeException {
    final int status;
    final String code;

    Failure(int status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }

  /**
   * 根据 HTTP 状态创建既有业务错误码对应的异常。
   */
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

  /**
   * 读取必填字符串，去除首尾空白并按 Unicode 码点检查长度。
   */
  static String text(Map<String, Object> data, String key, int max) {
    Object value = data.get(key);
    if (!(value instanceof String)) throw fail(400, "请填写" + key);
    String s = ((String) value).trim();
    if (s.isEmpty() || s.codePointCount(0, s.length()) > max)
      throw fail(400, key + "长度应为1–" + max + "字");
    return s;
  }

  /**
   * 读取可选文本；未提供或空串返回空串，其余值复用必填文本校验。
   */
  static String optional(Map<String, Object> data, String key, int max) {
    if (data.get(key) == null || "".equals(data.get(key))) return "";
    return text(data, key, max);
  }

  /**
   * 要求输入为整数数值，避免静默截断小数或把字符串当数字使用。
   */
  static long number(Object value) {
    if (!(value instanceof Number n) || n.doubleValue() != n.longValue()) throw fail(400, "请输入整数");
    return n.longValue();
  }

  /**
   * 从数据库结果中读取 long 数值；字段为空时返回零。
   */
  static long num(Map<String, Object> map, String key) {
    return map.get(key) == null ? 0 : ((Number) map.get(key)).longValue();
  }

  /**
   * 从 Map 读取字符串表示；空值转换为空串。
   */
  static String str(Map<String, Object> map, String key) {
    return Objects.toString(map.get(key), "");
  }

  /**
   * 将交替出现的键和值组合为保持插入顺序的 Map。
   * 调用方需提供成对的键值参数，键使用字符串。
   */
  static Map<String, Object> map(Object... pairs) {
    Map<String, Object> out = new LinkedHashMap<>();
    for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
    return out;
  }
}

/**
 * 学习空间接口的全局异常映射。
 * 将业务异常、参数错误、数据冲突和未知异常转换为统一响应；未知异常的详细信息仅记录在服务端。
 */
@RestControllerAdvice
class Errors {
  /**
   * 按业务异常携带的状态和错误码返回统一错误响应。
   */
  @ExceptionHandler(Api.Failure.class)
  ResponseEntity<Api.Envelope> failure(Api.Failure e) {
    return ResponseEntity.status(e.status)
        .body(new Api.Envelope(e.code, e.getMessage(), null, UUID.randomUUID().toString()));
  }

  /**
   * 将请求正文无法读取或参数值非法映射为格式错误。
   */
  @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
  ResponseEntity<Api.Envelope> invalid(Exception e) {
    return failure(Api.fail(400, "请求格式有误"));
  }

  /**
   * 将数据库完整性冲突映射为可供客户端刷新重试的业务冲突。
   */
  @ExceptionHandler(DataIntegrityViolationException.class)
  ResponseEntity<Api.Envelope> conflict(Exception e) {
    return failure(Api.fail(409, "数据状态冲突，请刷新后重试"));
  }

  /**
   * 将缺失的页面或接口资源映射为 404 响应。
   */
  @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
  ResponseEntity<Api.Envelope> notFound(Exception e) {
    return failure(Api.fail(404, "页面或接口不存在"));
  }

  /**
   * 将缺少参数或参数类型不匹配映射为参数错误。
   */
  @ExceptionHandler({
    org.springframework.web.bind.MissingServletRequestParameterException.class,
    org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<Api.Envelope> missingParameter(Exception e) {
    return failure(Api.fail(400, "请求参数缺失或格式有误"));
  }

  /**
   * 对不支持的 HTTP 请求方法返回 405。
   */
  @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
  ResponseEntity<Api.Envelope> unsupportedMethod(Exception e) {
    return failure(new Api.Failure(405, "METHOD_NOT_ALLOWED", "请求方法不支持"));
  }

  /**
   * 记录未预期异常的服务端堆栈，再向客户端返回通用错误消息。
   */
  @ExceptionHandler(Exception.class)
  ResponseEntity<Api.Envelope> unexpected(Exception e) {
    org.slf4j.LoggerFactory.getLogger(Errors.class).error("Request failed", e);
    return failure(Api.fail(500, "服务暂时不可用，请重试"));
  }
}
