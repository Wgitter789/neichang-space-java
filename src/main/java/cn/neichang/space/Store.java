package cn.neichang.space;

import java.util.*;
import org.springframework.stereotype.Repository;

/**
 * 对 MyBatis 的轻量数据库访问封装。
 * 查询结果以 Map 表示；提供必需记录查询、标量、更新、主键回填及用户行锁等基础操作。
 */
@Repository
class Store {
  final SqlMapper mapper;

  Store(SqlMapper mapper) {
    this.mapper = mapper;
  }

  /**
   * 执行查询并复制每行结果，避免修改 MyBatis 事务级缓存中的 Map。
   */
  List<Map<String, Object>> list(String sql, Object... args) {
    // Views must not mutate MyBatis' transaction-local cached rows.
    return mapper.query(new SqlMapper.Command(sql, args)).stream()
        .map(row -> (Map<String, Object>) new LinkedHashMap<String, Object>(row))
        .toList();
  }

  /**
   * 返回查询的第一行，没有记录时返回 null。
   */
  Map<String, Object> one(String sql, Object... args) {
    var rows = list(sql, args);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  /**
   * 要求查询至少返回一行，否则抛出 404 业务异常。
   */
  Map<String, Object> required(String sql, Object... args) {
    var row = one(sql, args);
    if (row == null) throw Api.fail(404, "记录不存在");
    return row;
  }

  /**
   * 使用标量映射读取 long 结果，空值按零处理。
   * 也可读取其他 Long 标量；独立映射避免 COUNT 表达式中的点号被当作嵌套属性路径。
   */
  long count(String sql, Object... args) {
    // Expressions such as COUNT(DISTINCT l.book_id) contain dots. Mapping them
    // through Map results makes MyBatis interpret the column label as a path.
    Long value = mapper.scalar(new SqlMapper.Command(sql, args));
    return value == null ? 0 : value;
  }

  /**
   * 执行参数化写 SQL，返回受影响行数供调用方判断并发状态。
   */
  int exec(String sql, Object... args) {
    return mapper.execute(new SqlMapper.Command(sql, args));
  }

  /**
   * 插入记录并返回 MyBatis 回填的数据库生成主键。
   */
  long insert(String sql, Object... args) {
    var command = new SqlMapper.Command(sql, args);
    mapper.insert(command);
    return command.id;
  }

  /**
   * 用 SELECT FOR UPDATE 锁定用户行，串行化该用户的关键写操作。
   * 锁的生命周期依赖调用方事务，方法本身不单独创建事务。
   */
  void userLock(long id) {
    required("SELECT id FROM users WHERE id=? FOR UPDATE", id);
  }

  /**
   * 记录操作者、动作、目标、原因和时间，供管理操作追溯。
   */
  void audit(long actor, String action, Object target, String reason, long now) {
    exec(
        "INSERT INTO admin_audit(actor_id,action,target,reason,created_at) VALUES(?,?,?,?,?)",
        actor,
        action,
        String.valueOf(target),
        reason,
        now);
  }
}
