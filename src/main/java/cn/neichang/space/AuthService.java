package cn.neichang.space;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.bouncycastle.crypto.generators.SCrypt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/**
 * 学习空间账号的认证、验证码与密码维护。
 * 密码验证兼容历史编码；JWT 关联 Redis 或数据库会话。验证码按账号与来源地址限流，并在事务内校验和消费。
 */
@org.springframework.stereotype.Service
class AuthService {
  @org.springframework.beans.factory.annotation.Autowired LibRedis redis;
  private static final Duration CODE_VALIDITY = Duration.ofMinutes(10);
  final Store db;
  final Actors actors;
  final JwtEncoder encoder;
  final TransactionTemplate tx;
  final Clock clock;
  final VerificationDelivery delivery;
  final boolean demo;
  final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();
  final javax.crypto.SecretKey codeKey;
  // 账号不存在时也参与一次密码校验，减少明显的耗时差异。
  final String dummy = bcrypt.encode("invalid-account");
  final SecureRandom random = new SecureRandom();

  AuthService(
      Store db,
      Actors actors,
      JwtEncoder encoder,
      TransactionTemplate tx,
      Clock clock,
      javax.crypto.SecretKey codeKey,
      VerificationDelivery delivery,
      @Value("${app.demo}") boolean demo) {
    this.db = db;
    this.actors = actors;
    this.encoder = encoder;
    this.tx = tx;
    this.clock = clock;
    this.delivery = delivery;
    this.demo = demo;
    this.codeKey = codeKey;
  }

  /**
   * 对 UTF-8 文本计算 SHA-256，并输出十六进制摘要。
   */
  static String hash(String s) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * 使用服务端密钥计算验证码材料的 HMAC-SHA256 摘要。
   * 调用时组合挑战编号与验证码，使不同挑战的相同验证码得到不同存储值。
   */
  String codeHash(String value) {
    try {
      var mac = javax.crypto.Mac.getInstance("HmacSHA256");
      mac.init(codeKey);
      return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * 规范化邮箱或手机号；国内手机号码补充国家区号。
   */
  static String contact(String raw) {
    String s = raw.trim().toLowerCase(Locale.ROOT);
    if (isEmail(s)) return s;
    s = s.replace(" ", "").replace("-", "");
    if (s.matches("1[3-9][0-9]{9}")) return "+86" + s;
    if (s.matches("\\+[1-9][0-9]{7,14}")) return s;
    throw Api.fail(400, "请输入有效邮箱或手机号");
  }

  /**
   * 按验证码用途校验联系方式；注册只接受邮箱，其余用途复用通用联系方式规则。
   */
  private static String verificationContact(String raw, String purpose) {
    if (!purpose.equals("register")) return contact(raw);
    String email = raw.trim().toLowerCase(Locale.ROOT);
    if (!isEmail(email)) throw Api.fail(400, "请输入有效邮箱");
    return email;
  }

  /**
   * 按当前实现的长度上限及基本邮箱格式规则判断输入。
   */
  private static boolean isEmail(String value) {
    return value.length() <= 254 && value.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
  }

  /**
   * 验证当前或历史密码编码，兼容 bcrypt-sha256、bcrypt 和 scrypt。
   * 编码损坏或验证异常按不匹配处理，登录成功后再由登录方法执行历史编码升级。
   */
  boolean matches(String password, String encoded) {
    try {
      if (encoded.startsWith("{bcrypt-sha256}"))
        return bcrypt.matches(hash(password), encoded.substring(15));
      if (encoded.startsWith("$2")) return bcrypt.matches(password, encoded);
      String[] parts = encoded.split(":", 2);
      return MessageDigest.isEqual(
          SCrypt.generate(
              password.getBytes(StandardCharsets.UTF_8),
              parts[0].getBytes(StandardCharsets.UTF_8),
              16384,
              8,
              1,
              64),
          HexFormat.of().parseHex(parts[1]));
    } catch (Exception e) {
      return false;
    }
  }

  /**
   * 创建 12 小时有效的 JWT，并将其 jti 保存为可撤销会话。
   * 令牌中携带用户编号；响应使用公开用户视图附加 accessToken。
   */
  Object loginResult(Map<String, Object> user) {
    long now = clock.millis();
    String jti = (redis.enabled() ? "r:" : "") + UUID.randomUUID();
    if (redis.enabled()) {
      long uid = Api.num(user,"id");
      tx.executeWithoutResult(t -> {
        var current = db.required("SELECT password FROM users WHERE id=? FOR UPDATE",uid);
        if (!Objects.equals(current.get("password"),user.get("password")))
          throw Api.fail(401,"密码已变更，请重新登录");
        redis.login(uid,jti,now);
      });
    } else {
      db.exec("INSERT INTO auth_tokens VALUES(?,?,?)", jti, user.get("id"), now + 43200000);
    }
    var claims =
        JwtClaimsSet.builder()
            .issuer("neichang-space")
            .id(jti)
            .subject(String.valueOf(user.get("id")))
            .issuedAt(Instant.ofEpochMilli(now))
            .expiresAt(Instant.ofEpochMilli(now + 43200000))
            .build();
    String token =
        encoder
            .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
    var result = actors.view(user);
    result.put("accessToken", token);
    return result;
  }

  /**
   * 规范化账号并校验密码，成功后升级历史密码编码并签发登录结果。
   * 不存在的账号也执行一次密码匹配，以减少账号是否存在造成的耗时差异。
   */
  ResponseEntity<Api.Envelope> login(Map<String, Object> body, String address) {
    String input = Api.text(body, "account", 254);
    String account =
        input.contains("@") || input.startsWith("+") || input.matches("[0-9]{11}")
            ? contact(input)
            : input;
    String password = Api.text(body, "password", 64);
    String bucket = codeHash("login:"+address+":"+account.toLowerCase(Locale.ROOT));
    if (redis.enabled()) redis.reserveAttempt(bucket);
    var user = db.one("SELECT * FROM users WHERE account=?", account);
    if (!matches(password, user == null ? dummy : Api.str(user, "password")) || user == null)
      throw Api.fail(401, "账号或密码有误");
    if (redis.enabled()) redis.clearAttempts(bucket);
    // 旧编码仅在密码验证成功后迁移，保持已有账号仍可登录。
    if (!Api.str(user, "password").startsWith("{bcrypt-sha256}")) {
      String migrated = "{bcrypt-sha256}" + bcrypt.encode(hash(password));
      db.exec(
          "UPDATE users SET password=? WHERE id=? AND password=?",
          migrated, user.get("id"),user.get("password"));
      user.put("password", migrated);
    }
    return Api.ok(loginResult(user));
  }

  /**
   * 返回当前有效会话对应的公开用户资料。
   */
  ResponseEntity<Api.Envelope> me() {
    return Api.ok(actors.view(actors.current()));
  }

  /**
   * 删除 JWT 对应的会话记录，使后续会话检查无法通过。
   */
  ResponseEntity<Api.Envelope> logout(Jwt jwt) {
    if (jwt.getId().startsWith("r:")) redis.revoke(Long.parseLong(jwt.getSubject()),jwt.getId());
    else db.exec("DELETE FROM auth_tokens WHERE jti=?", jwt.getId());
    return Api.ok(Api.map("ok", true));
  }

  /**
   * 校验用途、发送渠道及频率后创建验证码挑战。
   * 事务内依次锁定账号与来源地址的限流记录；同用途旧挑战失效，新挑战存储摘要和有效期。实际发送在事务后执行，发送失败删除新挑战。
   */
  ResponseEntity<Api.Envelope> sendCode(Map<String, Object> body, HttpServletRequest request) {
    String purpose = Api.text(body, "purpose", 16);
    if (!Set.of("reset", "register").contains(purpose)) throw Api.fail(400, "验证码用途无效");
    String account = verificationContact(Api.text(body, "contact", 254), purpose);
    String channel = account.contains("@") ? "email" : "sms";
    if (!demo && !delivery.configured(channel))
      throw Api.fail(503, "验证码发送渠道尚未配置");
    long now = clock.millis();
    String id = UUID.randomUUID().toString(), code = String.format("%06d", random.nextInt(1000000));
    boolean exists = db.one("SELECT id FROM users WHERE account=?", account) != null;
    // 重置仅向已存在账号、注册仅向尚不存在账号发送；统一受理响应减少账号存在性泄露。
    boolean deliver = purpose.equals("reset") == exists;
    String emailKey = codeHash("account:"+account);
    String ipKey = codeHash("address:"+request.getRemoteAddr());
    if (redis.enabled()) redis.issue(emailKey,ipKey,purpose,id,codeHash(id+code),deliver);
    else tx.executeWithoutResult(
        t -> {
          // 账号限流锁和来源地址限流锁共同覆盖随后的计数与插入，防止并发请求绕过频率检查。
          for (String lock : List.of("account:" + account, "address:" + request.getRemoteAddr())) {
            db.exec("INSERT IGNORE INTO verification_locks(id) VALUES(?)", lock);
            db.required("SELECT id FROM verification_locks WHERE id=? FOR UPDATE", lock);
          }
          db.exec("DELETE FROM verification_challenges WHERE expires_at<=?", now - 3600000);
          if (db.count(
                      "SELECT COUNT(*) FROM verification_challenges WHERE account=? AND"
                          + " issued_at>?",
                      account,
                      now - 60000)
                  > 0
              || db.count(
                      "SELECT COUNT(*) FROM verification_challenges WHERE account=? AND"
                          + " issued_at>?",
                      account,
                      now - 3600000)
                  >= 5
              || db.count(
                      "SELECT COUNT(*) FROM verification_challenges WHERE address=? AND"
                          + " issued_at>?",
                      request.getRemoteAddr(),
                      now - 3600000)
                  >= 25) throw Api.fail(429, "验证码发送太频繁");
          db.exec(
              "UPDATE verification_challenges SET used=TRUE WHERE account=? AND purpose=?",
              account,
              purpose);
          db.exec(
              "INSERT INTO"
                  + " verification_challenges(id,account,purpose,code_hash,issued_at,expires_at,delivered,address)"
                  + " VALUES(?,?,?,?,?,?,?,?)",
              id,
              account,
              purpose,
              codeHash(id + code),
              now,
              now + CODE_VALIDITY.toMillis(),
              deliver,
              request.getRemoteAddr());
        });
    // 挑战先入库再发送；传输失败删除该挑战，使客户端不会持有一个无法收到验证码的有效挑战。
    if (deliver && !demo) {
      try {
        delivery.send(channel, account, code, purpose, CODE_VALIDITY.toMinutes());
      } catch (Exception e) {
        if (redis.enabled()) redis.cancel(emailKey,ipKey,purpose,id);
        else db.exec("DELETE FROM verification_challenges WHERE id=?", id);
        if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        throw Api.fail(503, "验证码发送失败，请重试");
      }
    }
    var result =
        Api.map("challengeId", id, "expiresInSeconds", CODE_VALIDITY.toSeconds(), "retryAfterSeconds", 60);
    if (demo && deliver) result.put("demoCode", code);
    return Api.accepted(result);
  }

  /**
   * 消费验证码并执行注册或密码重置。
   * 事务内锁定挑战，限制失败次数并防止重复使用；错误验证码通过返回错误文本提交失败计数，事务结束后再抛业务异常。重置成功会撤销该用户现存会话。
   */
  ResponseEntity<Api.Envelope> register(Map<String, Object> body, HttpServletRequest request) {
    String purpose = request.getRequestURI().endsWith("register") ? "register" : "reset";
    String account = verificationContact(Api.text(body, "contact", 254), purpose);
    String password = Api.text(body, "password", 64);
    if (password.length() < 8 || !password.equals(body.get("confirmPassword")))
      throw Api.fail(400, "密码至少8位且两次输入需一致");
    String id = Api.text(body, "challengeId", 64), code = Api.text(body, "code", 6);
    // 错误验证码用返回值带出事务，确保失败计数能够提交；事务结束后再抛给接口层。
    String name = purpose.equals("register") ? Api.text(body, "name", 30) : null;
    // 先一次性消费，数据库写入异常时必须重新申请，不能让同一凭证再次生效。
    if (redis.enabled()) redis.consume(codeHash("account:"+account),purpose,id,codeHash(id+code));
    String error =
        tx.execute(
            t -> {
              if (!redis.enabled()) {
                var row = db.one("SELECT * FROM verification_challenges WHERE id=? FOR UPDATE", id);
                if (row == null
                    || !account.equals(row.get("account"))
                    || !purpose.equals(row.get("purpose"))
                    || Boolean.TRUE.equals(row.get("used"))
                    || Api.num(row, "failures") >= 5
                    || Api.num(row, "expires_at") <= clock.millis()) return "验证码已失效";
                if (!Boolean.TRUE.equals(row.get("delivered"))
                    || !codeHash(id + code).equals(row.get("code_hash"))) {
                  db.exec("UPDATE verification_challenges SET failures=failures+1 WHERE id=?", id);
                  return "验证码不正确";
                }
                db.exec("UPDATE verification_challenges SET used=TRUE WHERE id=?", id);
              }
              if (purpose.equals("register")) {
                if (db.one("SELECT id FROM users WHERE account=?", account) != null)
                  throw Api.fail(409, "账号已注册");
                db.exec(
                    "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'member')",
                    account,
                    name,
                    "{bcrypt-sha256}" + bcrypt.encode(hash(password)));
              } else {
                var user = db.required("SELECT id FROM users WHERE account=? FOR UPDATE", account);
                db.exec(
                    "UPDATE users SET password=? WHERE id=?",
                    "{bcrypt-sha256}" + bcrypt.encode(hash(password)),
                    user.get("id"));
                redis.revoke(Api.num(user,"id"),null);
                db.exec("DELETE FROM auth_tokens WHERE user_id=?", user.get("id"));
              }
              return null;
            });
    if (error != null) throw Api.fail(400, error);
    return purpose.equals("register")
        ? Api.created(loginResult(db.required("SELECT * FROM users WHERE account=?", account)))
        : Api.ok(Api.map("ok", true));
  }
}
