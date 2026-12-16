package cn.neichang.space;

import java.util.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

/**
 * 学习空间账号的身份与权限访问入口。
 * 从 Spring Security 上下文解析 JWT，并检查服务端会话与数据库中的用户；管理员角色和工作人员细分权限在此区分。
 */
@Service
class Actors {
  @org.springframework.beans.factory.annotation.Autowired LibRedis redis;
  static final Set<String> PERMISSIONS =
      Set.of("space.manage", "library.manage", "forum.moderate", "support.manage", "reports.view");
  final Store db;

  Actors(Store db) {
    this.db = db;
  }

  /**
   * 解析当前 JWT 并确认数据库会话仍有效，再读取用户记录。
   * JWT 的签名验证由安全过滤链完成；这里额外检查数字用户主题和服务端会话，以支持登出后的会话失效。
   */
  Map<String, Object> current() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) throw Api.fail(401, "请先登录");
    if (!jwt.getSubject().matches("[0-9]+")) throw Api.fail(401, "请使用学习空间账号登录");
    long uid = Long.parseLong(jwt.getSubject());
    if (!session(uid,jwt.getId(),System.currentTimeMillis())) throw Api.fail(401, "登录已失效");
    return db.required("SELECT * FROM users WHERE id=?", uid);
  }

  boolean session(long uid, String id, long now) {
    if (id == null) return false;
    if (id.startsWith("r:")) return redis.valid(uid,id,now);
    return db.one("SELECT jti FROM auth_tokens WHERE jti=? AND user_id=? AND expires_at>?",id,uid,now)!=null;
  }

  /**
   * 尝试取得当前用户；业务身份校验失败时返回 null，供允许匿名的页面配置使用。
   */
  Map<String, Object> optional() {
    try {
      return current();
    } catch (Api.Failure e) {
      return null;
    }
  }

  /**
   * 在已登录基础上要求 admin 角色，返回通过检查的用户记录。
   */
  Map<String, Object> admin() {
    var user = current();
    if (!"admin".equals(user.get("role"))) throw Api.fail(403, "仅管理员可操作");
    return user;
  }

  /**
   * 管理员拥有预定义权限全集，其他用户从工作人员授权表读取权限。
   */
  Set<String> permissions(Map<String, Object> user) {
    if ("admin".equals(user.get("role"))) return PERMISSIONS;
    var result = new HashSet<String>();
    db.list("SELECT permission FROM staff_permissions WHERE user_id=?", user.get("id"))
        .forEach(r -> result.add(Api.str(r, "permission")));
    return result;
  }

  /**
   * 判断用户的实际权限集合是否包含指定权限。
   */
  boolean allowed(Map<String, Object> user, String permission) {
    return permissions(user).contains(permission);
  }

  /**
   * 校验当前用户是否持有指定的工作人员权限；失败返回禁止访问错误。
   */
  Map<String, Object> staff(String permission) {
    var user = current();
    if (!allowed(user, permission)) throw Api.fail(403, "没有此项工作人员权限");
    return user;
  }

  /**
   * 返回当前有效登录用户的数字编号。
   */
  long id() {
    return Api.num(current(), "id");
  }

  /**
   * 将用户数据库记录映射为公开资料，附加权限和头像访问地址。
   * 仅挑选对外字段，避免将密码等用户表内部字段直接返回给前端。
   */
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
