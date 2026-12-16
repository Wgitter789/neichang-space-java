package cn.neichang.space;

import java.io.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * 个人资料接口入口。
 * 将资料查询、姓名与头像更新、头像读取委托给 AccountService。
 */
@RestController
@RequestMapping("/api")
class AccountController {
  final AccountService service;

  AccountController(AccountService service) {
    this.service = service;
  }

  /**
   * 读取当前用户资料。
   */
  @GetMapping("/profile")
  Object profile() {
    return service.profile();
  }

  /**
   * 更新当前用户姓名及头像。
   */
  @PostMapping("/profile")
  @Transactional
  Object save(@RequestBody Map<String, Object> body) throws IOException {
    return service.save(body);
  }

  /**
   * 读取指定用户头像。
   */
  @GetMapping("/users/{id}/avatar")
  ResponseEntity<byte[]> avatar(@PathVariable long id) {
    return service.avatar(id);
  }
}
