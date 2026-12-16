package cn.neichang.space;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 应用启动与基础时间依赖。
 * 启动 Spring Boot 容器；统一提供 Clock，供业务代码读取当前时间。
 */
@SpringBootApplication
@EnableScheduling
public class SpaceApplication {
  /**
   * 启动 Spring Boot，创建容器并加载应用配置与组件。
   */
  public static void main(String[] args) {
    SpringApplication.run(SpaceApplication.class, args);
  }

  /**
   * 提供统一的系统 Clock，供需要当前时间的业务组件注入使用。
   */
  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }
}
