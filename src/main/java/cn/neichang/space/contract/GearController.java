package cn.neichang.space.contract;

import static cn.neichang.space.contract.Domain.*;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api")
class GearController {
  private final GearService gear;

  GearController(GearService gear) {
    this.gear = gear;
  }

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

  @PostMapping("/equipments")
  ResponseEntity<Api.Envelope> addEquipment(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody(required = false) JsonNode body) {
    var result = gear.addEquipment(ContractIdentity.actor(jwt), key, body);
    return Api.ok(result.http(), result.data());
  }

  @PatchMapping("/equipments/{id}")
  ResponseEntity<Api.Envelope> updateEquipment(
      @AuthenticationPrincipal Jwt jwt, @PathVariable long id, @RequestBody JsonNode body) {
    return Api.ok(200, gear.updateEquipment(ContractIdentity.actor(jwt), id, body));
  }

  @PostMapping("/borrow-requests")
  ResponseEntity<Api.Envelope> addBorrow(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @RequestBody(required = false) JsonNode body) {
    var result = gear.addBorrow(ContractIdentity.actor(jwt), key, body);
    return Api.ok(result.http(), result.data());
  }

  @GetMapping("/borrow-requests/me")
  ResponseEntity<Api.Envelope> mine(
      @AuthenticationPrincipal Jwt jwt,
      @RequestParam(required = false) String state,
      @RequestParam(required = false) String page,
      @RequestParam(required = false) String size) {
    return list(null, ContractIdentity.actor(jwt).id(), state, page, size);
  }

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

  private ResponseEntity<Api.Envelope> list(
      Long equipmentId, Long userId, String state, String page, String size) {
    return Api.ok(
        200,
        gear.borrows(
            new BorrowQuery(
                equipmentId, userId, Api.choice(State.class, state), Api.paging(page, size))));
  }

  @GetMapping("/borrow-requests/{id}")
  ResponseEntity<Api.Envelope> detail(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
    return Api.ok(200, gear.detail(ContractIdentity.actor(jwt), id));
  }

  @PostMapping("/borrow-requests/{id}/{action:cancel|review|pickup|return}")
  ResponseEntity<Api.Envelope> action(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable long id,
      @PathVariable String action,
      @RequestBody(required = false) JsonNode body) {
    return Api.ok(200, gear.action(ContractIdentity.actor(jwt), id, action, body));
  }
}
