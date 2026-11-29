package cn.neichang.space;

import java.io.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class AccountController {
  final AccountService service;

  AccountController(AccountService service) {
    this.service = service;
  }

  @GetMapping("/profile")
  Object profile() {
    return service.profile();
  }

  @PostMapping("/profile")
  @Transactional
  Object save(@RequestBody Map<String, Object> body) throws IOException {
    return service.save(body);
  }

  @GetMapping("/users/{id}/avatar")
  ResponseEntity<byte[]> avatar(@PathVariable long id) {
    return service.avatar(id);
  }
}
