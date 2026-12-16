package cn.neichang.space;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    properties = {
      "app.demo=false",
      "app.jwt-key=smtp-registration-test-key-must-be-at-least-32-bytes",
      "spring.mail.username=sender@example.test",
      "spring.mail.password=test-only",
      "EMAIL_CODE_WEBHOOK=",
      "SMS_CODE_WEBHOOK="
    })
@AutoConfigureMockMvc
@Transactional
class SmtpRegistrationTest {
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @MockitoBean JavaMailSender sender;

  @Test
  void registersWithCodeFromEmail() throws Exception {
    mvc.perform(get("/api/config"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.demo").value(false))
        .andExpect(jsonPath("$.data.codeChannels.length()").value(1))
        .andExpect(jsonPath("$.data.codeChannels[0]").value("email"));

    String email = "smtp-" + UUID.randomUUID() + "@example.test";
    var response =
        requestCode(email)
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.data.demoCode").doesNotExist())
            .andReturn()
            .getResponse();
    String challenge =
        json.readTree(response.getContentAsString()).path("data").path("challengeId").asText();

    var sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(sender).send(sent.capture());
    var emailMessage = sent.getValue();
    assertEquals("sender@example.test", emailMessage.getFrom());
    assertArrayEquals(new String[] {email}, emailMessage.getTo());
    assertEquals("Libflow注册验证码", emailMessage.getSubject());
    var code = Pattern.compile("(?<![0-9])[0-9]{6}(?![0-9])").matcher(emailMessage.getText());
    assertTrue(code.find());
    mvc.perform(
            post("/api/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsString(
                        Api.map(
                            "contact",
                            email,
                            "name",
                            "邮箱注册测试",
                            "password",
                            "Test2026!",
                            "confirmPassword",
                            "Test2026!",
                            "challengeId",
                            challenge,
                            "code",
                            code.group()))))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.data.role").value("member"))
        .andExpect(jsonPath("$.data.accessToken").isString());
  }

  @Test
  void phoneNumberCannotRegister() throws Exception {
    String contact = "+8613800000000";
    requestCode(contact)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("请输入有效邮箱"));
    mvc.perform(post("/api/register").contentType(MediaType.APPLICATION_JSON).content(
            json.writeValueAsString(Api.map("contact", contact))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value("请输入有效邮箱"));
    verifyNoInteractions(sender);
  }

  @Test
  void smtpFailureLetsUserRetry() throws Exception {
    String email = "smtp-" + UUID.randomUUID() + "@example.test";
    doThrow(new MailSendException("Simulated SMTP rejection"))
        .doNothing()
        .when(sender)
        .send(any(SimpleMailMessage.class));
    requestCode(email).andExpect(status().isServiceUnavailable());
    requestCode(email).andExpect(status().isAccepted());
  }

  private ResultActions requestCode(String email) throws Exception {
    return mvc.perform(
        post("/api/auth/send-code")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Api.map("contact", email, "purpose", "register"))));
  }
}
