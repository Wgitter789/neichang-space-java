package cn.neichang.space;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class Security {
  @Bean
  SecretKey signingKey(@Value("${app.jwt-key}") String key) {
    if (key.getBytes(StandardCharsets.UTF_8).length < 32)
      throw new IllegalStateException("APP_JWT_KEY must contain at least 32 bytes");
    return new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }

  @Bean
  JwtEncoder encoder(SecretKey key) {
    return new NimbusJwtEncoder(new ImmutableSecret<>(key));
  }

  @Bean
  JwtDecoder decoder(SecretKey key) {
    var d = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    d.setJwtValidator(JwtValidators.createDefaultWithIssuer("neichang-space"));
    return d;
  }

  @Bean
  @Order(1)
  SecurityFilterChain aiFilters(HttpSecurity http, AiAccess access) throws Exception {
    var filter =
        new OncePerRequestFilter() {
          @Override
          protected void doFilterInternal(
              jakarta.servlet.http.HttpServletRequest req,
              jakarta.servlet.http.HttpServletResponse res,
              jakarta.servlet.FilterChain chain)
              throws java.io.IOException, jakarta.servlet.ServletException {
            if (!access.service(req.getHeader("X-AI-Service-Key"))) {
              res.setStatus(401);
              res.setContentType("application/json;charset=UTF-8");
              res.getWriter()
                  .write("{\"code\":\"UNAUTHORIZED\",\"message\":\"内部服务认证失败\",\"data\":null}");
              return;
            }
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(
                new UsernamePasswordAuthenticationToken(
                    "ai-service", null, List.of(new SimpleGrantedAuthority("ROLE_AI_SERVICE"))));
            SecurityContextHolder.setContext(context);
            try {
              chain.doFilter(req, res);
            } finally {
              SecurityContextHolder.clearContext();
            }
          }
        };
    return http.securityMatcher("/internal/**")
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(a -> a.anyRequest().hasRole("AI_SERVICE"))
        .addFilterBefore(filter, AuthorizationFilter.class)
        .build();
  }

  @Bean
  @Order(2)
  SecurityFilterChain filters(HttpSecurity http) throws Exception {
    var entry =
        (org.springframework.security.web.AuthenticationEntryPoint)
            (req, res, error) -> {
              res.setStatus(401);
              res.setContentType("application/json;charset=UTF-8");
              res.getWriter()
                  .write(
                      "{\"code\":\"UNAUTHORIZED\",\"message\":\"请先登录\",\"data\":null,\"traceId\":\""
                          + UUID.randomUUID()
                          + "\"}");
            };
    return http.csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .headers(
            h ->
                h.contentSecurityPolicy(
                    c ->
                        c.policyDirectives(
                            "default-src 'self'; img-src 'self' data: blob: https://covers.openlibrary.org"
                                + " https://archive.org https://*.us.archive.org; style-src 'self'"
                                + " 'unsafe-inline'; base-uri 'none'; object-src 'none';"
                                + " frame-ancestors 'none'")))
        .authorizeHttpRequests(
            a ->
                a.requestMatchers("/api/config", "/api/login", "/api/register", "/api/auth/**")
                    .permitAll()
                    .requestMatchers("/api/**")
                    .authenticated()
                    .anyRequest()
                    .permitAll())
        .exceptionHandling(e -> e.authenticationEntryPoint(entry))
        .oauth2ResourceServer(o -> o.authenticationEntryPoint(entry).jwt(j -> {}))
        .build();
  }
}
