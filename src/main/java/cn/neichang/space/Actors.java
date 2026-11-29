package cn.neichang.space;

import java.util.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

@Service
class Actors {
  static final Set<String> PERMISSIONS =
      Set.of("space.manage", "library.manage", "forum.moderate", "support.manage", "reports.view");
  final Store db;

  Actors(Store db) {
    this.db = db;
  }

  Map<String, Object> current() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) throw Api.fail(401, "请先登录");
    if (!jwt.getSubject().matches("[0-9]+")) throw Api.fail(401, "请使用学习空间账号登录");
    if (db.one(
            "SELECT jti FROM auth_tokens WHERE jti=? AND expires_at>?",
            jwt.getId(),
            System.currentTimeMillis())
        == null) throw Api.fail(401, "登录已失效");
    return db.required("SELECT * FROM users WHERE id=?", Long.parseLong(jwt.getSubject()));
  }

  Map<String, Object> optional() {
    try {
      return current();
    } catch (Api.Failure e) {
      return null;
    }
  }

  Map<String, Object> admin() {
    var user = current();
    if (!"admin".equals(user.get("role"))) throw Api.fail(403, "仅管理员可操作");
    return user;
  }

  Set<String> permissions(Map<String, Object> user) {
    if ("admin".equals(user.get("role"))) return PERMISSIONS;
    var result = new HashSet<String>();
    db.list("SELECT permission FROM staff_permissions WHERE user_id=?", user.get("id"))
        .forEach(r -> result.add(Api.str(r, "permission")));
    return result;
  }

  boolean allowed(Map<String, Object> user, String permission) {
    return permissions(user).contains(permission);
  }

  Map<String, Object> staff(String permission) {
    var user = current();
    if (!allowed(user, permission)) throw Api.fail(403, "没有此项工作人员权限");
    return user;
  }

  long id() {
    return Api.num(current(), "id");
  }

  Map<String, Object> view(Map<String, Object> row) {
    return Api.map(
        "id",
        row.get("id"),
        "account",
        row.get("account"),
        "name",
        row.get("name"),
        "role",
        row.get("role"),
        "permissions",
        permissions(row),
        "avatar",
        row.get("avatar_version") == null
            ? null
            : "/api/users/" + row.get("id") + "/avatar?v=" + row.get("avatar_version"));
  }
}
