package cn.neichang.space.contract;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * 设备契约 JWT 到领域身份的转换。
 * 检查 equipment 域、主题前缀及角色，避免把学习空间 JWT 当作设备借用账号使用。
 */
final class ContractIdentity {
  /**
   * 校验设备域 JWT 的 domain、主题前缀和角色，再构造领域身份。
   * 缺少或无法解析的声明统一视为未认证。
   */
  static Domain.Actor actor(Jwt jwt) {
    if (jwt == null
        || !"equipment".equals(jwt.getClaimAsString("domain"))
        || !jwt.getSubject().startsWith("equipment:")) throw Api.Error.UNAUTHORIZED.fail();
    try {
      return new Domain.Actor(
          Long.parseLong(jwt.getSubject().substring(10)),
          Domain.Role.valueOf(jwt.getClaimAsString("role")));
    } catch (RuntimeException e) {
      throw Api.Error.UNAUTHORIZED.fail();
    }
  }
}
