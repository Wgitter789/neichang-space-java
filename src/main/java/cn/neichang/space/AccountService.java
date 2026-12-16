package cn.neichang.space;

import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * 个人资料与头像存储服务。
 * 通过 Actors 获取当前用户；资料更新在事务中完成，头像以二进制保存并维护版本标识。
 */
@org.springframework.stereotype.Service
class AccountService {
  final Store db;
  final Actors actors;

  AccountService(Store db, Actors actors) {
    this.db = db;
    this.actors = actors;
  }

  /**
   * 返回当前登录用户的公开资料视图。
   */
  Object profile() {
    return Api.ok(actors.view(actors.current()));
  }

  /**
   * 在事务中更新姓名，并按字段是否出现决定保留、删除或替换头像。
   * PNG/JPEG 通过解码检查尺寸，WebP 通过文件头检查；保存后更新头像版本，供页面生成新的访问地址。
   */
  @Transactional
  Object save(Map<String, Object> body) throws IOException {
    long id = actors.id();
    String name = Api.text(body, "name", 30);
    db.userLock(id);
    if (name.chars().anyMatch(c -> c < 32)) throw Api.fail(400, "名称不能包含控制字符");
    db.exec("UPDATE users SET name=? WHERE id=?", name, id);
    if (body.containsKey("avatar")) {
      if (body.get("avatar") == null) {
        db.exec("DELETE FROM user_avatars WHERE user_id=?", id);
        db.exec("UPDATE users SET avatar_version=NULL WHERE id=?", id);
      } else {
        String value = Api.text(body, "avatar", 370000);
        if (!value.matches("data:image/(png|jpeg|webp);base64,[A-Za-z0-9+/=]+"))
          throw Api.fail(400, "不支持的头像格式");
        String mime = value.substring(5, value.indexOf(';'));
        byte[] bytes = Base64.getDecoder().decode(value.substring(value.indexOf(',') + 1));
        if (bytes.length > 262144) throw Api.fail(400, "处理后的头像不能超过256KB");
        if (!mime.equals("image/webp")) {
          var image = ImageIO.read(new ByteArrayInputStream(bytes));
          if (image == null || image.getWidth() > 1024 || image.getHeight() > 1024)
            throw Api.fail(400, "图片无效");
        } else if (bytes.length < 12
            || !new String(bytes, 0, 4).equals("RIFF")
            || !new String(bytes, 8, 4).equals("WEBP")) throw Api.fail(400, "图片无效");
        db.exec(
            "INSERT INTO user_avatars(user_id,mime,image) VALUES(?,?,?) ON DUPLICATE KEY UPDATE"
                + " mime=VALUES(mime),image=VALUES(image)",
            id,
            mime,
            bytes);
        db.exec(
            "UPDATE users SET avatar_version=? WHERE id=?",
            AuthService.hash(value).substring(0, 16),
            id);
      }
    }
    return Api.ok(actors.view(db.required("SELECT * FROM users WHERE id=?", id)));
  }

  /**
   * 在登录校验后读取指定用户的头像二进制。
   * 响应明确标注媒体类型，并使用私有、禁止存储的缓存策略与 nosniff 头。
   */
  ResponseEntity<byte[]> avatar(long id) {
    actors.current();
    var row = db.required("SELECT mime,image FROM user_avatars WHERE user_id=?", id);
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(Api.str(row, "mime")))
        .header("Cache-Control", "private, no-store")
        .header("X-Content-Type-Options", "nosniff")
        .body((byte[]) row.get("image"));
  }
}
