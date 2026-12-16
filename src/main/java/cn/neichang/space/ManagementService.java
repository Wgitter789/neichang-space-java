package cn.neichang.space;

import com.google.zxing.*;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.ByteArrayOutputStream;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/**
 * 空间预约的工作人员管理服务。
 * 释放、归档、恢复、关闭位置和生成二维码标签均按管理权限校验；关键变更记录操作原因与审计信息。
 */
@org.springframework.stereotype.Service
class ManagementService {
  final Store db;
  final Actors actors;
  final BookingService bookings;
  final Catalog catalog;
  final TransactionTemplate tx;
  final Clock clock;
  final String origin;
  final OperationsSupport ops;

  ManagementService(
      Store db,
      Actors actors,
      BookingService bookings,
      Catalog catalog,
      TransactionTemplate tx,
      Clock clock,
      @Value("${app.public-origin}") String origin,
      OperationsSupport ops) {
    this.db = db;
    this.actors = actors;
    this.bookings = bookings;
    this.catalog = catalog;
    this.tx = tx;
    this.clock = clock;
    this.origin = origin;
    this.ops = ops;
  }

  /**
   * 检查空间管理权限并刷新到期状态，按是否归档返回预约列表。
   */
  Object list(int archived) {
    actors.staff("space.manage");
    bookings.settle();
    return Api.ok(
        db
            .list(
                "SELECT b.*,u.name FROM bookings b JOIN users u ON b.user_id=u.id WHERE"
                    + " EXISTS(SELECT 1 FROM booking_archives a WHERE a.booking_id=b.id)=? ORDER BY"
                    + " b.start_at DESC",
                archived == 1 ? 1 : 0)
            .stream()
            .map(bookings::view)
            .toList());
  }

  /**
   * 校验资源编号后查询该位置尚未结束的有效占用。
   */
  Object occupancy(String resourceId) {
    actors.staff("space.manage");
    catalog.resource(resourceId);
    bookings.settle();
    return Api.ok(
        db
            .list(
                "SELECT b.*,u.name FROM bookings b JOIN users u ON u.id=b.user_id WHERE"
                    + " resource_id=? AND status IN ('booked','checked_in') AND end_at>? ORDER BY"
                    + " start_at",
                resourceId,
                clock.millis())
            .stream()
            .map(bookings::view)
            .toList());
  }

  /**
   * 判断预约是否仍处于未签到或已签到的活动状态。
   */
  static boolean active(Map<String, Object> row) {
    return Set.of("booked", "checked_in").contains(row.get("status"));
  }

  /**
   * 将活动预约取消或结束；管理员结束的使用来源标记为 ADMIN_RELEASE。
   * 此方法在上层已持有相关锁的事务中使用。
   */
  void release(Map<String, Object> row) {
    if (!active(row)) throw Api.fail(409, "预约已结束");
    if("checked_in".equals(row.get("status"))) db.exec("UPDATE bookings SET usage_end_at=?,usage_end_source='ADMIN_RELEASE' WHERE id=?",clock.millis(),row.get("id"));
    db.exec(
        "UPDATE bookings SET status=? WHERE id=?",
        row.get("status").equals("checked_in") ? "completed" : "cancelled",
        row.get("id"));
  }

  /**
   * 在事务中执行管理员释放、归档或恢复，并记录原因与审计。
   * 先锁用户和资源再锁预约；有效预约需先释放才能归档，恢复只移除归档记录。
   */
  Object action(String id, String action, Map<String, Object> body) {
    long actor = Api.num(actors.staff("space.manage"), "id");
    String reason = Api.text(body, "reason", 200);
    tx.executeWithoutResult(
        t -> {
          var snapshot = db.required("SELECT * FROM bookings WHERE id=?", id);
          db.userLock(Api.num(snapshot, "user_id"));
          db.required(
              "SELECT id FROM resources WHERE id=? FOR UPDATE", snapshot.get("resource_id"));
          bookings.settle();
          var row = db.required("SELECT * FROM bookings WHERE id=? FOR UPDATE", id);
          switch (action) {
            case "release" -> release(row);
            case "delete" -> {
              if (active(row)) throw Api.fail(409, "请先释放有效预约");
              db.exec(
                  "INSERT INTO booking_archives VALUES(?,?,?,?)",
                  id,
                  actor,
                  reason,
                  clock.millis());
            }
            case "restore" -> {
              if (db.exec("DELETE FROM booking_archives WHERE booking_id=?", id) == 0)
                throw Api.fail(409, "记录未被删除");
            }
          }
          db.audit(actor, "booking." + action, id, reason, clock.millis());
          if (action.equals("release"))
            ops.notify(
                Api.num(row, "user_id"), "booking.released:" + id, "预约已由管理员处理", reason, "#mine");
        });
    return Api.ok(Api.map("ok", true));
  }

  /**
   * 在资源锁保护下关闭或恢复位置，并记录关闭历史。
   * 仍有有效预约且未强制处理时拒绝关闭；强制关闭逐条释放预约并通知用户。
   */
  Object closure(Map<String, Object> body) {
    long actor = Api.num(actors.staff("space.manage"), "id");
    String id = Api.text(body, "resourceId", 64);
    catalog.resource(id);
    if (!(body.get("closed") instanceof Boolean)) throw Api.fail(400, "关闭状态无效");
    boolean closed = Boolean.TRUE.equals(body.get("closed"));
    String reason = closed ? Api.text(body, "reason", 100) : "恢复开放";
    tx.executeWithoutResult(
        t -> {
          db.required("SELECT id FROM resources WHERE id=? FOR UPDATE", id);
          bookings.settle();
          if (closed) {
            var affected =
                db.list(
                    "SELECT * FROM bookings WHERE resource_id=? AND status IN"
                        + " ('booked','checked_in') AND end_at>? FOR UPDATE",
                    id,
                    clock.millis());
            if (!affected.isEmpty() && !Boolean.TRUE.equals(body.get("force")))
              throw Api.fail(409, "仍有有效预约，请先处理占用");
            for (var row : affected) {
              release(row);
              ops.notify(
                  Api.num(row, "user_id"),
                  "closure:" + row.get("id"),
                  "预约位置已关闭",
                  reason + "，原预约已取消或结束。",
                  "#mine");
              db.audit(actor, "booking.release", row.get("id"), "位置强制关闭：" + reason, clock.millis());
            }
            db.exec(
                "INSERT INTO closures VALUES(?,?) ON DUPLICATE KEY UPDATE reason=VALUES(reason)",
                id,
                reason);
          } else db.exec("DELETE FROM closures WHERE resource_id=?", id);
          db.exec("INSERT INTO resource_closure_events(resource_id,closed,created_at) VALUES(?,?,?)",id,closed,clock.millis());
          db.audit(actor, closed ? "position.close" : "position.open", id, reason, clock.millis());
        });
    return Api.ok(Api.map("ok", true));
  }

  /**
   * 校验管理权限后返回管理审计记录。
   */
  Object audit() {
    actors.staff("space.manage");
    return Api.ok(
        db.list(
            "SELECT a.id,u.name actor,a.action,a.target,a.reason,a.created_at AS createdAt FROM"
                + " admin_audit a JOIN users u ON u.id=a.actor_id ORDER BY a.id DESC LIMIT 100"));
  }

  /**
   * 为资源创建或取得签到令牌，并生成使用公开访问地址的二维码标签。
   */
  Object tag(Map<String, Object> body) throws Exception {
    actors.staff("space.manage");
    String id = Api.text(body, "resourceId", 64);
    var item = catalog.resource(id);
    if (!item.get("kind").equals("seat")) throw Api.fail(400, "请选择座位");
    String token =
        tx.execute(
            t -> {
              db.required("SELECT id FROM resources WHERE id=? FOR UPDATE", id);
              if (Boolean.TRUE.equals(body.get("rotate")))
                db.exec("DELETE FROM seat_tags WHERE resource_id=?", id);
              var existing = db.one("SELECT token FROM seat_tags WHERE resource_id=?", id);
              if (existing != null) return Api.str(existing, "token");
              byte[] bytes = new byte[24];
              new SecureRandom().nextBytes(bytes);
              String value = HexFormat.of().formatHex(bytes);
              db.exec("INSERT INTO seat_tags VALUES(?,?)", id, value);
              return value;
            });
    String href = origin + "/#checkin/" + token;
    var matrix = new QRCodeWriter().encode(href, BarcodeFormat.QR_CODE, 280, 280);
    var stream = new ByteArrayOutputStream();
    MatrixToImageWriter.writeToStream(matrix, "PNG", stream);
    return Api.ok(
        Api.map(
            "href",
            href,
            "image",
            "data:image/png;base64," + Base64.getEncoder().encodeToString(stream.toByteArray()),
            "code",
            item.get("code"),
            "floor",
            catalog.byFloor.get(item.get("floorId")).get("floor")));
  }
}
