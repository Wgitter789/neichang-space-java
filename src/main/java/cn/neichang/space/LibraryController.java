package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class LibraryController {
  final LibraryService service;

  LibraryController(LibraryService service) {
    this.service = service;
  }

  @GetMapping({"/library/books", "/admin/books"})
  Object books(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "") String category,
      jakarta.servlet.http.HttpServletRequest req) {
    return service.books(q, category, req);
  }

  @GetMapping({"/library/books/{id}", "/admin/books/{id}"})
  Object detail(@PathVariable long id, jakarta.servlet.http.HttpServletRequest req) {
    return service.detail(id, req);
  }

  @PostMapping({"/admin/books", "/admin/books/{id}"})
  Object save(@PathVariable(required = false) Long id, @RequestBody Map<String, Object> body) {
    return service.save(id, body);
  }

  @PostMapping("/admin/books/{id}/{action:delete|restore}")
  Object archive(
      @PathVariable long id, @PathVariable String action, @RequestBody Map<String, Object> body) {
    return service.archive(id, action, body);
  }

  @PostMapping("/library/books/{id}/borrow")
  Object borrow(@PathVariable long id) {
    return service.borrow(id);
  }

  @GetMapping({"/library/loans", "/admin/loans"})
  Object loans(jakarta.servlet.http.HttpServletRequest req) {
    return service.loans(req);
  }

  @PostMapping({"/library/loans/{id}/{action}", "/admin/loans/{id}/{action}"})
  Object action(
      @PathVariable long id,
      @PathVariable String action,
      @RequestBody Map<String, Object> body,
      jakarta.servlet.http.HttpServletRequest req) {
    return service.action(id, action, body, req);
  }
}
