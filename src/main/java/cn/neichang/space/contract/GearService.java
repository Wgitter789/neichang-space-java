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

/**
 * 设备库存、借用申请状态机与幂等创建服务。
 * 修改设备或申请前获取相应行锁；创建请求记录指纹和响应，审核、领取、归还按允许的状态迁移执行。
 */
@Service
class GearService {
  /**
   * 创建或幂等回放结果，同时保存 HTTP 状态与响应数据。
   */
  record Created(int http, Object data) {}

  private final GearMapper store;
  private final ObjectMapper mapper;
  private final Clock clock;

  GearService(GearMapper store, ObjectMapper mapper, Clock clock) {
    this.store = store;
    this.mapper = mapper;
    this.clock = clock;
  }

  /**
   * 在只读快照中分页查询设备，并批量计算指定区间或时点的占用数量。
   */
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

  /**
   * 检查管理角色，通过幂等包装创建设备；同名同型号冲突转换为业务错误。
   */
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

  /**
   * 锁定设备后应用部分更新，校验报废不可逆及有效申请限制。
   * 存在有效申请时禁止减库存或报废；空正文保留原信息，返回视图仍计算当前占用。
   */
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

  /**
   * 在幂等事务内校验借用数量、时间窗口、设备状态及剩余容量，创建待审核申请。
   * 设备行锁覆盖库存查询和新增申请，避免多个并发申请同时消费同一份剩余数量。
   */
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

  /**
   * 在一致的只读快照中分页查询申请，并用统一当前时间计算响应视图。
   */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Page<BorrowView> borrows(BorrowQuery query) {
    var now = now();
    return page(
        store.borrows(query).stream().map(item -> item.view(now)).toList(),
        store.borrowCount(query),
        query.paging());
  }

  /**
   * 读取申请后校验本人或管理角色可见性，返回借用详情。
   */
  public BorrowView detail(Actor actor, long id) {
    var entry = borrow(id);
    owner(actor, entry.userId());
    return entry.view(now());
  }

  /**
   * 按取消、审核、领取和归还动作驱动设备借用状态机。
   * 先锁设备再锁申请；审核不得处理自己的申请，各目标状态只接受指定前置状态，失败不更新记录。
   */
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
    // 状态机使用目标状态反查允许的当前状态；不能跳过审核直接领取，也不能重复归还。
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

  /**
   * 将创建请求的路径与规范化 JSON 计算为指纹，并锁定用户的幂等键记录。
   * 有效期内相同指纹回放 HTTP 200 缓存，不同指纹报冲突；首次执行保存 24 小时响应并返回 HTTP 201。
   */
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
      // 有效幂等记录必须核对请求指纹；相同请求返回缓存结果，不再次扣减可用数量。
      if (existing.expiresAt() != null && existing.expiresAt().isAfter(now())) {
        if (!fingerprint.equals(existing.fingerprint())) throw IDEMPOTENCY_KEY_CONFLICT.fail();
        return new Created(200, mapper.readTree(existing.responseJson()));
      }
      // 创建动作与结果缓存处于外层同一事务，异常回滚时两者一起撤销。
      Object data = create.get();
      store.saveIdempotency(
          actor.id(), keyBytes, fingerprint, mapper.writeValueAsString(data), now().plusHours(24));
      return new Created(201, data);
    } catch (JacksonException | NoSuchAlgorithmException failure) {
      throw new IllegalStateException(failure);
    }
  }

  /**
   * 递归排序对象字段且保留数组顺序，生成稳定的请求正文表示。
   */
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

  /**
   * 查询并锁定设备，记录不存在时返回资源未找到错误。
   */
  private Equipment equipment(long id) {
    var item = store.lockEquipment(id);
    if (item == null) throw RESOURCE_NOT_FOUND.fail();
    return item;
  }

  /**
   * 查询借用详情，记录不存在时返回资源未找到错误。
   */
  private Borrow borrow(long id) {
    var item = store.borrow(id);
    if (item == null) throw RESOURCE_NOT_FOUND.fail();
    return item;
  }

  /**
   * 汇总指定设备在查询窗口或时点的有效申请占用数量。
   */
  private long used(long id, Window window) {
    return store.occupancy(List.of(id), window.start(), window.end()).stream()
        .mapToLong(Usage::used)
        .sum();
  }

  /**
   * 解析带时区的起止时间并校验区间；无起止参数表示查询当前时点。
   * 创建借用时允许起点最多早于当前五分钟，单次区间最长七天；查询与创建的附加约束分别处理。
   */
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

  /**
   * 根据创建或部分更新模式构造设备草稿，逐字段应用校验与回退值。
   */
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

  /**
   * 已提供字段或必填字段使用解析器，其余部分更新字段保留原值。
   */
  private static <T> T field(
      JsonNode body, String name, T fallback, Function<JsonNode, T> parse, boolean required) {
    return body.has(name) || required ? parse.apply(body.get(name)) : fallback;
  }

  /**
   * 学生只能访问本人的申请，管理角色允许查看管理范围内记录。
   */
  private static void owner(Actor actor, long userId) {
    if (!actor.manager() && actor.id() != userId) throw NOT_OWNER.fail();
  }

  /**
   * 要求设备管理员或系统管理员角色。
   */
  static void requireManager(Actor actor) {
    if (!actor.manager()) throw FORBIDDEN.fail();
  }

  /**
   * 将列表、总数和规范化分页参数包装为契约分页响应。
   */
  private static <T> Page<T> page(List<T> list, long total, PageArgs args) {
    return new Page<>(list, total, args.page(), args.size());
  }

  /**
   * 从统一 Clock 获取 UTC 时间并截断到微秒，与数据库时间精度对齐。
   */
  private LocalDateTime now() {
    return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
  }
}
