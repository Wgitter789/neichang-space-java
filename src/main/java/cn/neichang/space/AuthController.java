package cn.neichang.space;

import jakarta.servlet.http.HttpServletRequest;
import java.net.http.*;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.bind.annotation.*;

/**
 * 账号认证相关 HTTP 入口。
 * 负责分派登录、当前用户、登出、验证码以及注册或重置请求；设备契约账号使用独立的登录实现。
 */
@RestController
@RequestMapping("/api")
class AuthController {
  final AuthService service;
  final cn.neichang.space.contract.ContractGateway contract;

  AuthController(AuthService service, cn.neichang.space.contract.ContractGateway contract) {
    this.service = service;
    this.contract = contract;
  }

  /**
   * 根据请求字段分派学习空间或设备契约登录。
   */
  @PostMapping({"/login", "/auth/login"})
  ResponseEntity<?> login(@RequestBody Map<String, Object> body, HttpServletRequest request) {
    if (request.getRequestURI().equals("/api/auth/login") && body.containsKey("username"))
      return contract.login(body);
    return service.login(body,request.getRemoteAddr());
  }

  /**
   * 读取当前登录用户。
   */
  @GetMapping("/me")
  ResponseEntity<Api.Envelope> me() {
    return service.me();
  }

  /**
   * 撤销当前登录会话。
   */
  @PostMapping("/logout")
  ResponseEntity<Api.Envelope> logout(@AuthenticationPrincipal Jwt jwt) {
    return service.logout(jwt);
  }

  /**
   * 申请注册或重置验证码。
   */
  @PostMapping("/auth/send-code")
  ResponseEntity<Api.Envelope> sendCode(
      @RequestBody Map<String, Object> body, HttpServletRequest request) {
    return service.sendCode(body, request);
  }

  /**
   * 分派账号注册或密码重置。
   */
  @PostMapping({"/register", "/auth/reset-password"})
  ResponseEntity<Api.Envelope> register(
      @RequestBody Map<String, Object> body, HttpServletRequest request) {
    return service.register(body, request);
  }
}
