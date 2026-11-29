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

@RestController
@RequestMapping("/api")
class AuthController {
  final AuthService service;
  final cn.neichang.space.contract.ContractGateway contract;

  AuthController(AuthService service, cn.neichang.space.contract.ContractGateway contract) {
    this.service = service;
    this.contract = contract;
  }

  @PostMapping({"/login", "/auth/login"})
  ResponseEntity<?> login(@RequestBody Map<String, Object> body, HttpServletRequest request) {
    if (request.getRequestURI().equals("/api/auth/login") && body.containsKey("username"))
      return contract.login(body);
    return service.login(body);
  }

  @GetMapping("/me")
  ResponseEntity<Api.Envelope> me() {
    return service.me();
  }

  @PostMapping("/logout")
  ResponseEntity<Api.Envelope> logout(@AuthenticationPrincipal Jwt jwt) {
    return service.logout(jwt);
  }

  @PostMapping("/auth/send-code")
  ResponseEntity<Api.Envelope> sendCode(
      @RequestBody Map<String, Object> body, HttpServletRequest request) {
    return service.sendCode(body, request);
  }

  @PostMapping({"/register", "/auth/reset-password"})
  ResponseEntity<Api.Envelope> register(
      @RequestBody Map<String, Object> body, HttpServletRequest request) {
    return service.register(body, request);
  }
}
