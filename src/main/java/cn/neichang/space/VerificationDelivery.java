package cn.neichang.space;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.core.env.Environment;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

/**
 * 验证码发送渠道适配。
 * 根据配置选择 SMTP 或 Webhook，并提供渠道可用性判断；验证码生成和消费由 AuthService 负责。
 */
@Component
class VerificationDelivery {
  private final Environment environment;
  private final ObjectMapper json;
  private final HttpClient http = HttpClient.newHttpClient();
  private final JavaMailSender smtp;
  private final String from;

  VerificationDelivery(Environment environment, ObjectMapper json, Optional<JavaMailSender> smtp) {
    this.environment = environment;
    this.json = json;
    this.from = environment.getProperty("spring.mail.username");
    this.smtp =
        StringUtils.hasText(from)
                && StringUtils.hasText(environment.getProperty("spring.mail.password"))
            ? smtp.orElse(null)
            : null;
  }

  /**
   * 按演示开关及已配置渠道生成可用的验证码渠道列表。
   */
  List<String> channels(boolean demo) {
    return List.of("email", "sms").stream().filter(channel -> demo || configured(channel)).toList();
  }

  /**
   * 检查指定渠道是否具备当前发送实现所需的配置。
   */
  boolean configured(String channel) {
    return webhook(channel) != null || (channel.equals("email") && smtp != null);
  }

  /**
   * 根据渠道与现有配置通过 SMTP 或 Webhook 发送验证码。
   * 仅负责传输；挑战有效期、限流和失败后删除挑战由认证服务负责。
   */
  void send(String channel, String recipient, String code, String purpose, long expiresInMinutes)
      throws IOException, InterruptedException {
    URI webhook = webhook(channel);
    if (webhook != null) {
      var body =
          Api.map(
              "recipient",
              recipient,
              "code",
              code,
              "expiresInMinutes",
              expiresInMinutes,
              "purpose",
              purpose);
      var request =
          HttpRequest.newBuilder(webhook)
              .timeout(Duration.ofSeconds(8))
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
      String token =
          environment.getProperty(channel.equals("email") ? "EMAIL_CODE_TOKEN" : "SMS_CODE_TOKEN");
      if (StringUtils.hasText(token)) request.header("Authorization", "Bearer " + token);
      var response = http.send(request.build(), HttpResponse.BodyHandlers.discarding());
      if (response.statusCode() < 200 || response.statusCode() >= 300) {
        throw new IOException("Verification webhook rejected the request");
      }
      return;
    }

    if (!channel.equals("email") || smtp == null) {
      throw new IllegalStateException("Verification channel is unavailable");
    }
    String action = purpose.equals("register") ? "注册" : "重设密码";
    var message = new SimpleMailMessage();
    message.setFrom(from);
    message.setTo(recipient);
    message.setSubject("Libflow" + action + "验证码");
    message.setText(
        "你的" + action + "验证码为 " + code + "。请在 " + expiresInMinutes + " 分钟内使用。若你没有发起此操作，请忽略此邮件。");
    smtp.send(message);
  }

  /**
   * 从配置读取指定渠道的 Webhook 地址并校验地址要求。
   */
  private URI webhook(String channel) {
    String value =
        environment.getProperty(
            channel.equals("email") ? "EMAIL_CODE_WEBHOOK" : "SMS_CODE_WEBHOOK");
    if (!StringUtils.hasText(value)) return null;
    try {
      URI uri = URI.create(value.trim());
      return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null ? uri : null;
    } catch (IllegalArgumentException invalidUrl) {
      return null;
    }
  }
}
