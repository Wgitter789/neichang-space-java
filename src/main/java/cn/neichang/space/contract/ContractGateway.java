package cn.neichang.space.contract;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * 独立设备借用契约的认证与演示初始化入口。
 * 使用 contract_* 数据表和带 equipment 域声明的 JWT，与学习空间用户会话保持各自的身份语义。
 */
@Service
public class ContractGateway implements ApplicationRunner {
  final GearMapper store;
  final ObjectMapper json;
  final JwtEncoder encoder;
  final Clock clock;
  final JdbcTemplate jdbc;
  final boolean demo;
  final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
  final String dummy = passwords.encode("invalid-user");

  ContractGateway(
      GearMapper store,
      ObjectMapper json,
      JwtEncoder encoder,
      Clock clock,
      JdbcTemplate jdbc,
      @Value("${app.demo}") boolean demo) {
    this.store = store;
    this.json = json;
    this.encoder = encoder;
    this.clock = clock;
    this.jdbc = jdbc;
    this.demo = demo;
  }

  /**
   * 校验设备契约账号密码后签发两小时 JWT。
   * 令牌的 subject 使用 equipment 前缀，并携带设备域及角色声明；失败按设备契约的统一错误格式返回。
   */
  public ResponseEntity<?> login(Map<String, Object> values) {
    try {
      var body = json.valueToTree(values);
      String username = Api.text(body.get("username"), 4, 32, false),
          password = Api.text(body.get("password"), 6, 64, false);
      var user = store.user(username);
      if (!passwords.matches(input(password), user == null ? dummy : user.passwordHash())
          || user == null) throw Api.Error.UNAUTHORIZED.fail();
      var now = clock.instant();
      var claims =
          JwtClaimsSet.builder()
              .issuer("neichang-space")
              .subject("equipment:" + user.id())
              .issuedAt(now)
              .expiresAt(now.plusSeconds(7200))
              .claim("role", user.role().name())
              .claim("domain", "equipment")
              .build();
      String token =
          encoder
              .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
              .getTokenValue();
      return Api.ok(200, Map.of("accessToken", token, "tokenType", "Bearer", "expiresIn", 7200));
    } catch (Api.Failure failure) {
      return ResponseEntity.status(failure.error.http).body(Api.error(failure.error));
    }
  }

  /**
   * 将密码的 SHA-256 结果编码为 Base64，作为设备契约 bcrypt 的输入。
   */
  static String input(String value) {
    try {
      return Base64.getEncoder()
          .encodeToString(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * 仅在演示模式下按现有插入策略初始化契约账号与示例设备。
   */
  public void run(ApplicationArguments args) {
    if (!demo) return;
    for (var u :
        List.of(
            new String[] {"admin", "Admin@12345", "ADMIN"},
            new String[] {"stu_a", "StuA@12345", "STUDENT"},
            new String[] {"stu_b", "StuB@12345", "STUDENT"}))
      jdbc.update(
          "INSERT IGNORE INTO contract_users(username,password_hash,role) VALUES(?,?,?)",
          u[0],
          passwords.encode(input(u[1])),
          u[2]);
    jdbc.update(
        "INSERT IGNORE INTO"
            + " contract_equipments(id,name,model,category,status,total_quantity,remark,created_at,updated_at)"
            + " VALUES(1,'示波器','DS1102Z-E','仪器','AVAILABLE',1,'契约开发数据',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),(2,'万用表','UT61E','仪器','AVAILABLE',3,'契约开发数据',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)),(3,'3D"
            + " 打印机','Ender-3','创客设备','MAINTENANCE',1,'契约开发数据',UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))");
  }
}
