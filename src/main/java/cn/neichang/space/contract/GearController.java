package cn.neichang.space.contract;

import static cn.neichang.space.contract.Domain.*;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/**
 * 设备借用 v1 契约的接口适配层。
 * 从 JWT 解析设备域身份，校验查询参数，并把设备维护和借用申请交给 GearService。
 */
@RestController
@RequestMapping("/api")
class GearController {
  private final GearService gear;

  GearController(GearService gear) {
    this.gear = gear;
  }

  /**
   * 按条件分页检索设备及可借数量。
   */
  @GetMapping("/equipments")
  ResponseEntity<Api.Envelope> equipments(
      @AuthenticationPrincipal Jwt jwt,
      @RequestParam(required = false) String keyword,
      @RequestParam(required = false) String category,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String startTime,
      @RequestParam(required = false) String endTime,
      @RequestParam(required = false) String page,
      @RequestParam(required = false) String size) {
    ContractIdentity.actor(jwt);
    if (keyword != null && keyword.codePointCount(0, keyword.length()) > 64)
      throw Api.Error.VALIDATION_FAILED.fail();
    var query =
        new EquipmentQuery(
            keyword, category, Api.choice(Status.class, status), Api.paging(page, size));
    return Api.ok(200, gear.equipments(query, startTime, endTime));
  }

  /**
   * 按幂等键创建设备。
   */
  @PostMapping("/equipments")
  ResponseEntity<Api.Envelope> addEquipment(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody(required = false) JsonNode body) {
    var result = gear.addEquipment(ContractIdentity.actor(jwt), key, body);
    return Api.ok(result.http(), result.data());
  }

  /**
   * 部分更新设备信息。
   */
  @PatchMapping("/equipments/{id}")
  ResponseEntity<Api.Envelope> updateEquipment(
      @AuthenticationPrincipal Jwt jwt, @PathVariable long id, @RequestBody JsonNode body) {
    return Api.ok(200, gear.updateEquipment(ContractIdentity.actor(jwt), id, body));
  }

  /**
   * 按幂等键创建借用申请。
   */
  @PostMapping("/borrow-requests")
  ResponseEntity<Api.Envelope> addBorrow(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody(required = false) JsonNode body) {
    var result = gear.addBorrow(ContractIdentity.actor(jwt), key, body);
    return Api.ok(result.http(), result.data());
  }

  /**
   * 分页读取本人的设备借用申请。
   */
  @GetMapping("/borrow-requests/me")
  ResponseEntity<Api.Envelope> mine(
      @AuthenticationPrincipal Jwt jwt,
      @RequestParam(required = false) String state,
      @RequestParam(required = false) String page,
      @RequestParam(required = false) String size) {
    return list(null, ContractIdentity.actor(jwt).id(), state, page, size);
  }

  /**
   * 由管理角色查询设备借用申请。
   */
  @GetMapping("/borrow-requests")
  ResponseEntity<Api.Envelope> all(
      @AuthenticationPrincipal Jwt jwt,
      @RequestParam(required = false) String equipmentId,
      @RequestParam(required = false) String userId,
      @RequestParam(required = false) String state,
      @RequestParam(required = false) String page,
      @RequestParam(required = false) String size) {
    GearService.requireManager(ContractIdentity.actor(jwt));
    return list(Api.queryId(equipmentId), Api.queryId(userId), state, page, size);
  }

  /**
   * 统一解析申请筛选条件并调用查询服务。
   */
  private ResponseEntity<Api.Envelope> list(
      Long equipmentId, Long userId, String state, String page, String size) {
    return Api.ok(
        200,
        gear.borrows(
            new BorrowQuery(
                equipmentId, userId, Api.choice(State.class, state), Api.paging(page, size))));
  }

  /**
   * 读取经过归属或管理权限校验的申请详情。
   */
  @GetMapping("/borrow-requests/{id}")
  ResponseEntity<Api.Envelope> detail(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
    return Api.ok(200, gear.detail(ContractIdentity.actor(jwt), id));
  }

  /**
   * 办理申请取消、审核、领取或归还。
   */
  @PostMapping("/borrow-requests/{id}/{action:cancel|review|pickup|return}")
  ResponseEntity<Api.Envelope> action(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable long id,
      @PathVariable String action,
      @RequestBody(required = false) JsonNode body) {
    return Api.ok(200, gear.action(ContractIdentity.actor(jwt), id, action, body));
  }
}
