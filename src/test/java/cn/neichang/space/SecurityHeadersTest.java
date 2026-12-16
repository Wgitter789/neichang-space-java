package cn.neichang.space;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties={"app.demo=true","app.jwt-key=integration-test-signing-key-must-be-at-least-32-bytes"})
@AutoConfigureMockMvc
class SecurityHeadersTest {
  @Autowired MockMvc mvc;
  @Test void formalHtmlAllowsEmbeddedTextureFetchesAndRetainsApiAndScriptRestrictions() throws Exception {
    var page=mvc.perform(get("/")).andReturn().getResponse();
    assertEquals(200,page.getStatus());
    var policy=page.getHeader("Content-Security-Policy");
    assertNotNull(policy);
    assertTrue(policy.contains("connect-src 'self' blob:;"));
    assertTrue(policy.contains("default-src 'self';"));
    assertTrue(policy.contains("object-src 'none'"));
    assertTrue(policy.contains("frame-ancestors 'none'"));
    assertFalse(policy.contains("connect-src *"));
    assertFalse(policy.contains("unsafe-eval"));
    assertEquals(401,mvc.perform(get("/api/island")).andReturn().getResponse().getStatus());
    assertEquals(401,mvc.perform(get("/api/admin/islands")).andReturn().getResponse().getStatus());
  }
}
