package cn.neichang.space.contract;

import org.springframework.security.oauth2.jwt.Jwt;

final class ContractIdentity {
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
