package cn.neichang.space;

import java.util.*;
import org.springframework.web.bind.annotation.*;

/**
 * 馆藏检索、书目维护与读者借阅接口。
 * 主要委托 LibraryService；归还相关操作成功返回后发布庄园同步事件。
 */
@RestController
@RequestMapping("/api")
class LibraryController {
  final LibraryService service;
  final org.springframework.context.ApplicationEventPublisher events;

  LibraryController(LibraryService service,org.springframework.context.ApplicationEventPublisher events) {
    this.service = service;
    this.events=events;
  }

  /**
   * 检索馆藏书目。
   */
  @GetMapping({"/library/books", "/admin/books"})
  Object books(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "") String category,
      jakarta.servlet.http.HttpServletRequest req) {
    return service.books(q, category, req);
  }

  /**
   * 读取书目详情。
   */
  @GetMapping({"/library/books/{id}", "/admin/books/{id}"})
  Object detail(@PathVariable long id, jakarta.servlet.http.HttpServletRequest req) {
    return service.detail(id, req);
  }

  /**
   * 新建或更新馆藏书目。
   */
  @PostMapping({"/admin/books", "/admin/books/{id}"})
  Object save(@PathVariable(required = false) Long id, @RequestBody Map<String, Object> body) {
    return service.save(id, body);
  }

  /**
   * 办理书目下架或恢复。
   */
  @PostMapping("/admin/books/{id}/{action:delete|restore}")
  Object archive(
      @PathVariable long id, @PathVariable String action, @RequestBody Map<String, Object> body) {
    return service.archive(id, action, body);
  }

  /**
   * 为当前用户申请借阅。
   */
  @PostMapping("/library/books/{id}/borrow")
  Object borrow(@PathVariable long id) {
    return service.borrow(id);
  }

  /**
   * 读取可见借阅记录。
   */
  @GetMapping({"/library/loans", "/admin/loans"})
  Object loans(jakarta.servlet.http.HttpServletRequest req) {
    return service.loans(req);
  }

  /**
   * 办理借阅操作并按归还动作发布庄园事件。
   */
  @PostMapping({"/library/loans/{id}/{action}", "/admin/loans/{id}/{action}"})
  Object action(
      @PathVariable long id,
      @PathVariable String action,
      @RequestBody Map<String, Object> body,
      jakarta.servlet.http.HttpServletRequest req) {
    var result=service.action(id, action, body, req);
    if(action.equals("request-return")||action.equals("return"))events.publishEvent(new IslandLoanChanged(id));
    return result;
  }
}
