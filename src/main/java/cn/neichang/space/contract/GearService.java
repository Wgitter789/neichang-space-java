package cn.neichang.space.contract;

import static cn.neichang.space.contract.Api.Error.*;
import static cn.neichang.space.contract.Domain.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class GearService {
  record Created(int http, Object data) {}

  private final GearMapper store;
  private final ObjectMapper mapper;
  private final Clock clock;

  GearService(GearMapper store, ObjectMapper mapper, Clock clock) {
    this.store = store;
    this.mapper = mapper;
    this.clock = clock;
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Page<EquipmentView> equipments(EquipmentQuery query, String start, String end) {
    Window window = window(start, end, false);
    var list = store.equipments(query);
    var byId =
        list.isEmpty()
            ? Map.<Long, Long>of()
            : store
                .occupancy(list.stream().map(Equipment::id).toList(), window.start(), window.end())
                .stream()
                .collect(Collectors.toMap(Usage::equipmentId, Usage::used));
    return page(
        list.stream().map(item -> item.view(byId.getOrDefault(item.id(), 0L))).toList(),
        store.equipmentCount(query),
        query.paging());
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Created addEquipment(Actor actor, String key, JsonNode body) {
    requireManager(actor);
    return idempotent(
        actor,
        key,
        "/equipments",
        body,
        () -> {
          var now = now();
          var draft = equipmentDraft(null, body, now);
          Map<String, Object> values = new HashMap<>();
          values.put("name", draft.name());
          values.put("model", draft.model());
          values.put("category", draft.category());
          values.put("status", draft.status());
          values.put("totalQuantity", draft.totalQuantity());
          values.put("remark", draft.remark());
          values.put("createdAt", now);
          values.put("updatedAt", now);
          try {
            store.addEquipment(values);
          } catch (DuplicateKeyException ignored) {
            throw DUPLICATE_EQUIPMENT.fail();
          }
          return equipment(((Number) values.get("id")).longValue()).view(0);
        });
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public EquipmentView updateEquipment(Actor actor, long id, JsonNode input) {
    requireManager(actor);
    var body = Api.object(input);
    var existing = equipment(id);
    var now = now();
    var updated = equipmentDraft(existing, body, now);
    if (existing.status() == Status.RETIRED && updated.status() != Status.RETIRED)
      throw INVALID_STATE_TRANSITION.fail();
    boolean retire = existing.status() != Status.RETIRED && updated.status() == Status.RETIRED;
    boolean reduce = updated.totalQuantity() < existing.totalQuantity();
    if ((retire || reduce) && store.activeCount(id) > 0)
      throw (reduce ? QUANTITY_REDUCTION_NOT_ALLOWED : ACTIVE_REQUESTS_EXIST).fail();
    if (!body.isEmpty()) {
      try {
        store.updateEquipment(updated);
      } catch (DuplicateKeyException ignored) {
        throw DUPLICATE_EQUIPMENT.fail();
      }
    }
    return (body.isEmpty() ? existing : updated).view(used(id, new Window(now, null)));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Created addBorrow(Actor actor, String key, JsonNode body) {
    return idempotent(
        actor,
        key,
        "/borrow-requests",
        body,
        () -> {
          long equipmentId = Api.id(body.get("equipmentId"));
          int quantity = body.has("quantity") ? Api.integer(body.get("quantity"), 1, 999) : 1;
          String purpose = Api.text(body.get("purpose"), 1, 200, false);
          Window window =
              window(
                  Api.text(body.get("startTime"), 1, 64, false),
                  Api.text(body.get("endTime"), 1, 64, false),
                  true);
          var equipment = equipment(equipmentId);
          if (quantity > equipment.totalQuantity()) throw VALIDATION_FAILED.fail();
          if (equipment.status() != Status.AVAILABLE) throw EQUIPMENT_UNAVAILABLE.fail();
          if (equipment.totalQuantity() - used(equipmentId, window) < quantity)
            throw INSUFFICIENT_AVAILABILITY.fail();
          var now = now();
          Map<String, Object> values =
              new HashMap<>(
                  Map.of(
                      "equipmentId",
                      equipmentId,
                      "userId",
                      actor.id(),
                      "quantity",
                      quantity,
                      "start",
                      window.start(),
                      "end",
                      window.end(),
                      "purpose",
                      purpose,
                      "now",
                      now));
          store.addBorrow(values);
          return borrow(((Number) values.get("id")).longValue()).view(now);
        });
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Page<BorrowView> borrows(BorrowQuery query) {
    var now = now();
    return page(
        store.borrows(query).stream().map(item -> item.view(now)).toList(),
        store.borrowCount(query),
        query.paging());
  }

  public BorrowView detail(Actor actor, long id) {
    var entry = borrow(id);
    owner(actor, entry.userId());
    return entry.view(now());
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public BorrowView action(Actor actor, long id, String action, JsonNode input) {
    if (!action.equals("cancel")) requireManager(actor);
    State next =
        switch (action) {
          case "cancel" -> State.CANCELLED;
          case "pickup" -> State.BORROWED;
          case "return" -> State.RETURNED;
          case "review" ->
              Api.choice(State.class, Api.text(Api.object(input).get("decision"), 1, 16, false));
          default -> throw RESOURCE_NOT_FOUND.fail();
        };
    boolean reviewing = action.equals("review");
    if (reviewing && next != State.APPROVED && next != State.REJECTED)
      throw VALIDATION_FAILED.fail();
    String reason =
        reviewing && next == State.REJECTED ? Api.text(input.get("reason"), 1, 200, false) : null;
    Long equipmentId = store.borrowEquipmentId(id);
    if (equipmentId == null) throw RESOURCE_NOT_FOUND.fail();
    equipment(equipmentId);
    var current = store.lockBorrow(id);
    if (current == null) throw RESOURCE_NOT_FOUND.fail();
    if (next == State.CANCELLED) owner(actor, current.userId());
    if (reviewing && current.userId() == actor.id()) throw SELF_APPROVAL_FORBIDDEN.fail();
    boolean allowed =
        switch (next) {
          case CANCELLED -> current.state() == State.PENDING || current.state() == State.APPROVED;
          case APPROVED, REJECTED -> current.state() == State.PENDING;
          case BORROWED -> current.state() == State.APPROVED;
          case RETURNED -> current.state() == State.BORROWED;
          default -> false;
        };
    if (!allowed) throw INVALID_STATE_TRANSITION.fail();
    var now = now();
    store.setBorrowState(id, next, now, reviewing ? actor.id() : null, reason);
    return borrow(id).view(now);
  }

  private Created idempotent(
      Actor actor, String key, String scope, JsonNode input, Supplier<Object> create) {
    if (key == null || key.isBlank()) throw IDEMPOTENCY_KEY_REQUIRED.fail();
    byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
    if (keyBytes.length > 255) throw VALIDATION_FAILED.fail();
    JsonNode body = Api.object(input);
    try {
      byte[] request =
          ("POST " + scope + "\n" + mapper.writeValueAsString(canonical(body)))
              .getBytes(StandardCharsets.UTF_8);
      String fingerprint =
          HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(request));
      store.ensureIdempotency(actor.id(), keyBytes, fingerprint);
      var existing = store.lockIdempotency(actor.id(), keyBytes);
      if (existing.expiresAt() != null && existing.expiresAt().isAfter(now())) {
        if (!fingerprint.equals(existing.fingerprint())) throw IDEMPOTENCY_KEY_CONFLICT.fail();
        return new Created(200, mapper.readTree(existing.responseJson()));
      }
      Object data = create.get();
      store.saveIdempotency(
          actor.id(), keyBytes, fingerprint, mapper.writeValueAsString(data), now().plusHours(24));
      return new Created(201, data);
    } catch (JacksonException | NoSuchAlgorithmException failure) {
      throw new IllegalStateException(failure);
    }
  }

  private JsonNode canonical(JsonNode node) {
    if (node.isObject()) {
      var sorted = new TreeMap<String, JsonNode>();
      node.properties().forEach(entry -> sorted.put(entry.getKey(), canonical(entry.getValue())));
      return mapper.createObjectNode().setAll(sorted);
    }
    if (node.isArray()) {
      var array = mapper.createArrayNode();
      node.forEach(item -> array.add(canonical(item)));
      return array;
    }
    return node;
  }

  private Equipment equipment(long id) {
    var item = store.lockEquipment(id);
    if (item == null) throw RESOURCE_NOT_FOUND.fail();
    return item;
  }

  private Borrow borrow(long id) {
    var item = store.borrow(id);
    if (item == null) throw RESOURCE_NOT_FOUND.fail();
    return item;
  }

  private long used(long id, Window window) {
    return store.occupancy(List.of(id), window.start(), window.end()).stream()
        .mapToLong(Usage::used)
        .sum();
  }

  private Window window(String rawStart, String rawEnd, boolean booking) {
    if (rawStart == null && rawEnd == null) return new Window(now(), null);
    if (rawStart == null || rawEnd == null) throw INVALID_TIME_RANGE.fail();
    var start = Api.time(rawStart);
    var end = Api.time(rawEnd);
    if (!end.isAfter(start)
        || (booking && (start.isBefore(now().minusMinutes(5)) || end.isAfter(start.plusDays(7)))))
      throw INVALID_TIME_RANGE.fail();
    return new Window(start, end);
  }

  private Equipment equipmentDraft(Equipment existing, JsonNode body, LocalDateTime now) {
    boolean create = existing == null;
    Status status =
        body.has("status")
            ? Api.choice(Status.class, Api.text(body.get("status"), 1, 16, false))
            : create ? Status.AVAILABLE : existing.status();
    if (create && status == Status.RETIRED) throw VALIDATION_FAILED.fail();
    return new Equipment(
        create ? 0 : existing.id(),
        field(
            body,
            "name",
            create ? null : existing.name(),
            value -> Api.text(value, 1, 64, false),
            create),
        field(
            body,
            "model",
            create ? null : existing.model(),
            value -> Api.text(value, 1, 64, false),
            create),
        field(
            body,
            "category",
            create ? null : existing.category(),
            value -> Api.text(value, 0, 32, true),
            false),
        status,
        field(
            body,
            "totalQuantity",
            create ? 0 : existing.totalQuantity(),
            value -> Api.integer(value, 1, 999),
            create),
        field(
            body,
            "remark",
            create ? null : existing.remark(),
            value -> Api.text(value, 0, 255, true),
            false),
        create ? now : existing.createdAt(),
        now);
  }

  private static <T> T field(
      JsonNode body, String name, T fallback, Function<JsonNode, T> parse, boolean required) {
    return body.has(name) || required ? parse.apply(body.get(name)) : fallback;
  }

  private static void owner(Actor actor, long userId) {
    if (!actor.manager() && actor.id() != userId) throw NOT_OWNER.fail();
  }

  static void requireManager(Actor actor) {
    if (!actor.manager()) throw FORBIDDEN.fail();
  }

  private static <T> Page<T> page(List<T> list, long total, PageArgs args) {
    return new Page<>(list, total, args.page(), args.size());
  }

  private LocalDateTime now() {
    return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
  }
}
