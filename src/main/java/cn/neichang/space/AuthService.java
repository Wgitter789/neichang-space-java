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

@org.springframework.stereotype.Service
class AuthService {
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

  static String hash(String s) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  String codeHash(String value) {
    try {
      var mac = javax.crypto.Mac.getInstance("HmacSHA256");
      mac.init(codeKey);
      return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  static String contact(String raw) {
    String s = raw.trim().toLowerCase(Locale.ROOT);
    if (isEmail(s)) return s;
    s = s.replace(" ", "").replace("-", "");
    if (s.matches("1[3-9][0-9]{9}")) return "+86" + s;
    if (s.matches("\\+[1-9][0-9]{7,14}")) return s;
    throw Api.fail(400, "请输入有效邮箱或手机号");
  }

  private static String verificationContact(String raw, String purpose) {
    if (!purpose.equals("register")) return contact(raw);
    String email = raw.trim().toLowerCase(Locale.ROOT);
    if (!isEmail(email)) throw Api.fail(400, "请输入有效邮箱");
    return email;
  }

  private static boolean isEmail(String value) {
    return value.length() <= 254 && value.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
  }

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

  Object loginResult(Map<String, Object> user) {
    long now = clock.millis();
    String jti = UUID.randomUUID().toString();
    db.exec("INSERT INTO auth_tokens VALUES(?,?,?)", jti, user.get("id"), now + 43200000);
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

  ResponseEntity<Api.Envelope> login(Map<String, Object> body) {
    String input = Api.text(body, "account", 254);
    String account =
        input.contains("@") || input.startsWith("+") || input.matches("[0-9]{11}")
            ? contact(input)
            : input;
    String password = Api.text(body, "password", 64);
    var user = db.one("SELECT * FROM users WHERE account=?", account);
    if (!matches(password, user == null ? dummy : Api.str(user, "password")) || user == null)
      throw Api.fail(401, "账号或密码有误");
    if (!Api.str(user, "password").startsWith("{bcrypt-sha256}"))
      db.exec(
          "UPDATE users SET password=? WHERE id=?",
          "{bcrypt-sha256}" + bcrypt.encode(hash(password)),
          user.get("id"));
    return Api.ok(loginResult(user));
  }

  ResponseEntity<Api.Envelope> me() {
    return Api.ok(actors.view(actors.current()));
  }

  ResponseEntity<Api.Envelope> logout(Jwt jwt) {
    db.exec("DELETE FROM auth_tokens WHERE jti=?", jwt.getId());
    return Api.ok(Api.map("ok", true));
  }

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
    boolean deliver = purpose.equals("reset") == exists;
    tx.executeWithoutResult(
        t -> {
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
    if (deliver && !demo) {
      try {
        delivery.send(channel, account, code, purpose, CODE_VALIDITY.toMinutes());
      } catch (Exception e) {
        db.exec("DELETE FROM verification_challenges WHERE id=?", id);
        if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        throw Api.fail(503, "验证码发送失败，请重试");
      }
    }
    var result =
        Api.map("challengeId", id, "expiresInSeconds", CODE_VALIDITY.toSeconds(), "retryAfterSeconds", 60);
    if (demo && deliver) result.put("demoCode", code);
    return Api.accepted(result);
  }

  ResponseEntity<Api.Envelope> register(Map<String, Object> body, HttpServletRequest request) {
    String purpose = request.getRequestURI().endsWith("register") ? "register" : "reset";
    String account = verificationContact(Api.text(body, "contact", 254), purpose);
    String password = Api.text(body, "password", 64);
    if (password.length() < 8 || !password.equals(body.get("confirmPassword")))
      throw Api.fail(400, "密码至少8位且两次输入需一致");
    String id = Api.text(body, "challengeId", 64), code = Api.text(body, "code", 6);
    String error =
        tx.execute(
            t -> {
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
              if (purpose.equals("register")) {
                if (db.one("SELECT id FROM users WHERE account=?", account) != null)
                  throw Api.fail(409, "账号已注册");
                db.exec(
                    "INSERT INTO users(account,name,password,role) VALUES(?,?,?,'member')",
                    account,
                    Api.text(body, "name", 30),
                    "{bcrypt-sha256}" + bcrypt.encode(hash(password)));
              } else {
                var user = db.required("SELECT id FROM users WHERE account=? FOR UPDATE", account);
                db.exec(
                    "UPDATE users SET password=? WHERE id=?",
                    "{bcrypt-sha256}" + bcrypt.encode(hash(password)),
                    user.get("id"));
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
