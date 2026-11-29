package cn.neichang.space;

import java.util.*;
import org.springframework.stereotype.Repository;

@Repository
class Store {
  final SqlMapper mapper;

  Store(SqlMapper mapper) {
    this.mapper = mapper;
  }

  List<Map<String, Object>> list(String sql, Object... args) {
    // Views must not mutate MyBatis' transaction-local cached rows.
    return mapper.query(new SqlMapper.Command(sql, args)).stream()
        .map(row -> (Map<String, Object>) new LinkedHashMap<String, Object>(row))
        .toList();
  }

  Map<String, Object> one(String sql, Object... args) {
    var rows = list(sql, args);
    return rows.isEmpty() ? null : rows.getFirst();
  }

  Map<String, Object> required(String sql, Object... args) {
    var row = one(sql, args);
    if (row == null) throw Api.fail(404, "记录不存在");
    return row;
  }

  long count(String sql, Object... args) {
    // Expressions such as COUNT(DISTINCT l.book_id) contain dots. Mapping them
    // through Map results makes MyBatis interpret the column label as a path.
    Long value = mapper.scalar(new SqlMapper.Command(sql, args));
    return value == null ? 0 : value;
  }

  int exec(String sql, Object... args) {
    return mapper.execute(new SqlMapper.Command(sql, args));
  }

  long insert(String sql, Object... args) {
    var command = new SqlMapper.Command(sql, args);
    mapper.insert(command);
    return command.id;
  }

  void userLock(long id) {
    required("SELECT id FROM users WHERE id=? FOR UPDATE", id);
  }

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
