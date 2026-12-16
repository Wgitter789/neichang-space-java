package cn.neichang.space;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 启动时同步空间资源与演示账号的初始化组件。
 * 从资源目录写入数据库，并按演示模式及现有配置处理演示账号。
 */
@Component
class Bootstrap implements ApplicationRunner {
  final Store db;
  final Catalog catalog;
  final ObjectMapper json;
  final boolean demo;

  Bootstrap(Store db, Catalog catalog, ObjectMapper json, @Value("${app.demo}") boolean demo) {
    this.db = db;
    this.catalog = catalog;
    this.json = json;
    this.demo = demo;
  }

  /**
   * 在应用启动后将资源目录同步到数据库，并按当前演示配置处理演示账号。
   * 资源使用 INSERT IGNORE 补齐；仅在演示模式且用户表为空时，按已设置的演示密码创建相应账号。
   */
  public void run(ApplicationArguments args) {
    for (var resource : catalog.resources)
      db.exec(
          "INSERT IGNORE INTO resources(id,metadata) VALUES(?,?)",
          resource.get("id"),
          json.writeValueAsString(resource));
    if (demo && db.count("SELECT COUNT(*) FROM users") == 0) {
      var passwords = new BCryptPasswordEncoder();
      for (var user :
          List.of(
              new String[] {"reader", "体验读者", System.getenv("DEMO_READER_PASSWORD"), "member"},
              new String[] {"reader2", "体验读者二", System.getenv("DEMO_READER_PASSWORD"), "member"},
              new String[] {"admin", "值班管理员", System.getenv("DEMO_ADMIN_PASSWORD"), "admin"}))
        if (user[2] != null && !user[2].isBlank()) db.exec(
            "INSERT INTO users(account,name,password,role) VALUES(?,?,?,?)",
            user[0],
            user[1],
            passwords.encode(user[2]),
            user[3]);
    }
  }
}
