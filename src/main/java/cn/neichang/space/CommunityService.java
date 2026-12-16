package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

/**
 * 论坛帖子、评论、举报、删除恢复与反馈处理。
 * 结合记录归属和论坛审核权限限制操作；帖子、评论及处理记录分别保存，便于呈现上下文和追溯处理过程。
 */
@org.springframework.stereotype.Service
class CommunityService {
  private static final int REPLIES_PER_PAGE = 40;
  final Store db;
  final Actors actors;
  final Clock clock;
  final TransactionTemplate tx;
  final Catalog catalog;
  final ContentCatalog content;
  final OperationsSupport ops;

  CommunityService(
      Store db,
      Actors actors,
      Clock clock,
      TransactionTemplate tx,
      Catalog catalog,
      ContentCatalog content,
      OperationsSupport ops) {
    this.db = db;
    this.actors = actors;
    this.clock = clock;
    this.tx = tx;
    this.catalog = catalog;
    this.content = content;
    this.ops = ops;
  }

  /**
   * 读取指定帖子；缺失记录通过统一的必需查询规则报错。
   */
  Map<String, Object> post(long id) {
    return db.required(
        "SELECT p.*,u.name author,u.avatar_version, (SELECT COUNT(*) FROM demo_content d WHERE"
            + " d.kind='post' AND d.entity_id=p.id) AS is_demo FROM forum_posts p JOIN users u ON"
            + " u.id=p.author_id WHERE p.id=? AND p.hidden=0 AND p.deleted_at IS NULL",
        id);
  }

  /**
   * 组合帖子展示信息及当前用户可执行操作，供列表与详情复用。
   */
  Map<String, Object> view(Map<String, Object> row, long user, boolean staff) {
    return Api.map(
        "id",
        row.get("id"),
        "title",
        row.get("title"),
        "body",
        row.get("body"),
        "category",
        row.get("category"),
        "isDemo",
        Api.num(row, "is_demo") != 0,
        "author",
        row.get("author"),
        "createdAt",
        row.get("created_at"),
        "pinned",
        Api.num(row, "pinned") != 0,
        "avatar",
        row.get("avatar_version") == null
            ? null
            : "/api/users/" + row.get("author_id") + "/avatar?v=" + row.get("avatar_version"),
        "canDelete",
        staff || Api.num(row, "author_id") == user);
  }

  /**
   * 规范化论坛分页参数。
   */
  int page(int page) {
    if (page < 1 || page > 1000) throw Api.fail(400, "页码无效");
    return page;
  }

  /**
   * 按分类和关键词分页查询帖子，并结合当前用户权限生成展示结果。
   */
  Object list(String category, int page, String q) {
    var user = actors.current();
    if (!category.isEmpty() && !content.forumCodes.contains(category)) throw Api.fail(400, "版块无效");
    String term = q.trim();
    if (term.codePointCount(0, term.length()) > 80) throw Api.fail(400, "搜索词最多80字");
    var rows =
        db.list(
            "SELECT p.*,u.name author,u.avatar_version, (SELECT COUNT(*) FROM demo_content d WHERE"
                + " d.kind='post' AND d.entity_id=p.id) AS is_demo FROM forum_posts p JOIN users u"
                + " ON u.id=p.author_id WHERE p.hidden=0 AND p.deleted_at IS NULL AND (?='' OR"
                + " p.category=?) AND (?='' OR LOCATE(LOWER(?),LOWER(p.title))>0 OR"
                + " LOCATE(LOWER(?),LOWER(p.body))>0) ORDER BY p.pinned DESC,p.created_at DESC,p.id"
                + " DESC LIMIT 21 OFFSET ?",
            category,
            category,
            term,
            term,
            term,
            (page(page) - 1) * 20);
    return Api.ok(
        Api.map(
            "items",
            rows.stream()
                .limit(20)
                .map(
                    r -> {
                      var out =
                          view(r, Api.num(user, "id"), actors.allowed(user, "forum.moderate"));
                      out.put(
                          "replies",
                          db.count(
                              "SELECT COUNT(*) FROM forum_replies WHERE post_id=? AND hidden=0 AND"
                                  + " deleted_at IS NULL",
                              r.get("id")));
                      return out;
                    })
                .toList(),
            "hasMore",
            rows.size() > 20));
  }

  /**
   * 校验用户和帖子输入后创建内容，返回新帖子信息。
   */
  Object create(Map<String, Object> body) {
    var user = actors.current();
    String category = Api.text(body, "category", 16);
    if (!content.forumCodes.contains(category)) throw Api.fail(400, "版块无效");
    if (category.equals("notice") && !actors.allowed(user, "forum.moderate"))
      throw Api.fail(403, "公告由管理员发布");
    long id =
        db.insert(
            "INSERT INTO forum_posts(author_id,category,title,body,created_at,pinned)"
                + " VALUES(?,?,?,?,?,?)",
            user.get("id"),
            category,
            Api.text(body, "title", 80),
            Api.text(body, "body", 1500),
            clock.millis(),
            category.equals("notice") && Boolean.TRUE.equals(body.get("pinned")) ? 1 : 0);
    return Api.created(view(post(id), Api.num(user, "id"), actors.allowed(user, "forum.moderate")));
  }

  /**
   * 返回帖子详情与评论分页；指定回复编号时处理相关定位信息。
   */
  @Transactional(readOnly = true)
  Object detail(long id, int page, Long replyId) {
    var user = actors.current();
    var post = post(id);
    int currentPage = page(page);
    if (replyId != null) {
      db.required(
          "SELECT id FROM forum_replies WHERE post_id=? AND id=? AND hidden=0 AND deleted_at IS"
              + " NULL",
          id,
          replyId);
      currentPage =
          Math.toIntExact(
              1
                  + db.count(
                          "SELECT COUNT(*) FROM forum_replies WHERE post_id=? AND id<? AND hidden=0"
                              + " AND deleted_at IS NULL",
                          id,
                          replyId)
                      / REPLIES_PER_PAGE);
    }
    var rows =
        db.list(
            "SELECT r.*,u.name author,u.avatar_version,parent.id visible_parent_id,"
                + " parent_author.name parent_author,LEFT(parent.body,100) parent_excerpt"
                + " FROM forum_replies r JOIN users u ON u.id=r.author_id"
                + " LEFT JOIN forum_replies parent ON parent.id=r.parent_reply_id"
                + " AND parent.post_id=r.post_id AND parent.hidden=0 AND parent.deleted_at IS NULL"
                + " LEFT JOIN users parent_author ON parent_author.id=parent.author_id"
                + " WHERE r.post_id=? AND r.hidden=0 AND r.deleted_at IS NULL"
                + " ORDER BY r.id LIMIT ? OFFSET ?",
            id,
            REPLIES_PER_PAGE + 1,
            (currentPage - 1L) * REPLIES_PER_PAGE);
    boolean staff = actors.allowed(user, "forum.moderate");
    long actor = Api.num(user, "id");
    return Api.ok(
        Api.map(
            "post",
            view(post, actor, staff),
            "replies",
            rows.stream().limit(REPLIES_PER_PAGE).map(r -> replyView(r, actor, staff)).toList(),
            "page",
            currentPage,
            "hasMore",
            rows.size() > REPLIES_PER_PAGE));
  }

  /**
   * 将评论及回复对象信息组合成展示视图，附加归属和审核相关操作能力。
   */
  private Map<String, Object> replyView(Map<String, Object> row, long user, boolean staff) {
    var reply = view(row, user, staff);
    if (row.get("parent_reply_id") != null) {
      var parent =
          row.get("visible_parent_id") == null
              ? Api.map("available", false)
              : Api.map(
                  "available", true,
                  "id", row.get("visible_parent_id"),
                  "author", row.get("parent_author"),
                  "excerpt", row.get("parent_excerpt"));
      reply.put("inReplyTo", parent);
    }
    return reply;
  }

  /**
   * 在事务内校验帖子与回复目标，创建评论或针对具体评论的回复。
   */
  Object reply(long id, Map<String, Object> body) {
    long user = actors.id();
    String text = Api.text(body, "body", 600);
    Long parent = body.get("parentReplyId") == null ? null : Api.number(body.get("parentReplyId"));
    long reply =
        tx.execute(
            t -> {
              db.required(
                  "SELECT id FROM forum_posts WHERE id=? AND hidden=0 AND deleted_at IS NULL FOR"
                      + " SHARE",
                  id);
              if (parent != null)
                db.required(
                    "SELECT id FROM forum_replies WHERE id=? AND post_id=? AND hidden=0"
                        + " AND deleted_at IS NULL FOR SHARE",
                    parent,
                    id);
              return db.insert(
                  "INSERT INTO forum_replies(post_id,author_id,body,created_at,parent_reply_id)"
                      + " VALUES(?,?,?,?,?)",
                  id,
                  user,
                  text,
                  clock.millis(),
                  parent);
            });
    return Api.created(Api.map("id", reply));
  }

  /**
   * 校验举报原因并记录用户对指定帖子的举报。
   */
  Object report(long id, Map<String, Object> body) {
    long user = actors.id();
    tx.executeWithoutResult(
        t -> {
          post(id);
          Long reply = body.get("replyId") == null ? null : Api.number(body.get("replyId"));
          if (reply != null)
            db.required(
                "SELECT id FROM forum_replies WHERE id=? AND post_id=? AND hidden=0 AND deleted_at"
                    + " IS NULL",
                reply,
                id);
          db.exec(
              "INSERT IGNORE INTO"
                  + " forum_reports(post_id,reply_id,reporter_id,target,reason,created_at)"
                  + " VALUES(?,?,?,?,?,?)",
              id,
              reply,
              user,
              reply == null ? "p:" + id : "r:" + reply,
              Api.text(body, "reason", 200),
              clock.millis());
        });
    return Api.ok(Api.map("ok", true));
  }

  /**
   * 根据内容类型、归属、权限及当前删除状态处理删除或恢复。
   * 保留内容处理痕迹，供后续恢复与处理记录查询使用。
   */
  Object deletion(String kind, long id, String action, Map<String, Object> body) {
    var user = actors.current();
    boolean staff = actors.allowed(user, "forum.moderate");
    String reason = Api.text(body, "reason", 200),
        table = kind.equals("posts") ? "forum_posts" : "forum_replies";
    tx.executeWithoutResult(
        t -> {
          var row = db.required("SELECT * FROM " + table + " WHERE id=? FOR UPDATE", id);
          if (!staff
              && (Api.num(row, "author_id") != Api.num(user, "id") || action.equals("restore")))
            throw Api.fail(403, "只能删除自己的内容，恢复由管理员处理");
          if ((row.get("deleted_at") != null) == action.equals("delete"))
            throw Api.fail(409, "内容状态已变化");
          db.exec(
              "UPDATE " + table + " SET deleted_at=? WHERE id=?",
              action.equals("delete") ? clock.millis() : null,
              id);
          if (staff)
            db.audit(
                Api.num(user, "id"), "forum." + kind + "." + action, id, reason, clock.millis());
          if (staff) {
            long postId = kind.equals("posts") ? id : Api.num(row, "post_id"),
                owner = Api.num(row, "author_id");
            long event =
                db.insert(
                    "INSERT INTO"
                        + " forum_actions(user_id,post_id,reply_id,action,reason,actor_id,created_at)"
                        + " VALUES(?,?,?,?,?,?,?)",
                    owner,
                    postId,
                    kind.equals("replies") ? id : null,
                    action,
                    reason,
                    user.get("id"),
                    clock.millis());
            ops.notify(owner, "forum.action:" + event, "论坛内容处理结果", reason, "#service");
          }
        });
    return Api.ok(Api.map("ok", true));
  }

  /**
   * 返回当前调用者可见的已删除内容。
   */
  Object deleted() {
    var user = actors.staff("forum.moderate");
    List<Map<String, Object>> results = new ArrayList<>();
    for (String kind : List.of("posts", "replies")) {
      String sql =
          kind.equals("posts")
              ? "SELECT p.*,u.name author FROM forum_posts p JOIN users u ON u.id=p.author_id WHERE"
                  + " p.deleted_at IS NOT NULL"
              : "SELECT r.*,p.title,u.name author FROM forum_replies r JOIN forum_posts p ON"
                  + " p.id=r.post_id JOIN users u ON u.id=r.author_id WHERE r.deleted_at IS NOT"
                  + " NULL";
      for (var row : db.list(sql)) {
        var out = view(row, Api.num(user, "id"), true);
        out.put("kind", kind);
        out.put("deletedAt", row.get("deleted_at"));
        if (kind.equals("replies")) out.put("title", "回复 · " + out.get("title"));
        results.add(out);
      }
    }
    results.sort((a, b) -> Long.compare(Api.num(b, "deletedAt"), Api.num(a, "deletedAt")));
    return Api.ok(results);
  }

  /**
   * 检查审核权限后返回举报待处理信息。
   */
  Object reports() {
    actors.staff("forum.moderate");
    return Api.ok(
        db.list(
            "SELECT f.id,f.post_id AS postId,f.reply_id AS"
                + " replyId,f.reason,p.title,COALESCE(r.body,p.body) content,f.created_at AS"
                + " createdAt FROM forum_reports f JOIN forum_posts p ON p.id=f.post_id LEFT JOIN"
                + " forum_replies r ON r.id=f.reply_id WHERE f.resolution IS NULL ORDER BY f.id"
                + " DESC LIMIT 100"));
  }

  /**
   * 在审核权限和记录状态校验后处理举报，保存处理结果及相关内容动作。
   */
  Object moderate(long id, Map<String, Object> body) {
    long user = Api.num(actors.staff("forum.moderate"), "id");
    String decision = Api.text(body, "decision", 16);
    String explanation =
        body.containsKey("reason")
            ? Api.text(body, "reason", 400)
            : (decision.equals("hide") ? "经审核，举报成立，相关内容已隐藏。" : "经审核，举报未成立，保留相关内容。");
    if (!Set.of("hide", "dismiss").contains(decision)) throw Api.fail(400, "处理方式无效");
    tx.executeWithoutResult(
        t -> {
          var row = db.required("SELECT * FROM forum_reports WHERE id=? FOR UPDATE", id);
          if (row.get("resolution") != null) throw Api.fail(409, "举报已处理");
          if (decision.equals("hide")) {
            if (row.get("reply_id") != null)
              db.exec("UPDATE forum_replies SET hidden=1 WHERE id=?", row.get("reply_id"));
            else db.exec("UPDATE forum_posts SET hidden=1 WHERE id=?", row.get("post_id"));
          }
          db.exec(
              "UPDATE forum_reports SET resolution=?,resolved_by=?,resolved_at=? WHERE target=? AND"
                  + " resolution IS NULL",
              decision,
              user,
              clock.millis(),
              row.get("target"));
          db.audit(user, "forum.moderate", id, decision, clock.millis());

          // Include every report resolved by this action, even when the clock crosses a
          // millisecond.
          for (var report :
              db.list(
                  "SELECT id,reporter_id FROM forum_reports WHERE target=? AND response IS NULL AND"
                      + " resolution=?",
                  row.get("target"),
                  decision)) {
            db.exec(
                "UPDATE forum_reports SET response=? WHERE id=?", explanation, report.get("id"));
            ops.notify(
                Api.num(report, "reporter_id"),
                "forum.report:" + report.get("id"),
                "举报处理完成",
                explanation,
                "#service");
          }
          long owner =
              Api.num(
                  db.required(
                      "SELECT author_id FROM "
                          + (row.get("reply_id") == null ? "forum_posts" : "forum_replies")
                          + " WHERE id=?",
                      row.get("reply_id") == null ? row.get("post_id") : row.get("reply_id")),
                  "author_id");
          long event =
              db.insert(
                  "INSERT INTO"
                      + " forum_actions(user_id,post_id,reply_id,action,reason,actor_id,created_at)"
                      + " VALUES(?,?,?,?,?,?,?)",
                  owner,
                  row.get("post_id"),
                  row.get("reply_id"),
                  decision,
                  explanation,
                  user,
                  clock.millis());
          ops.notify(owner, "forum.action:" + event, "论坛审核结果", explanation, "#service");
        });
    return Api.ok(Api.map("ok", true));
  }

  /**
   * 校验并保存用户反馈。
   */
  Object feedback(Map<String, Object> body) {
    long user = actors.id();
    String booking = Api.text(body, "bookingId", 191), category = Api.text(body, "category", 16);
    db.required("SELECT id FROM bookings WHERE id=? AND user_id=?", booking, user);
    if (!Set.of("seat", "power", "scan", "other").contains(category)) throw Api.fail(400, "反馈分类无效");
    return Api.created(
        Api.map(
            "id",
            db.insert(
                "INSERT INTO seat_feedback(booking_id,author_id,category,body,created_at)"
                    + " VALUES(?,?,?,?,?)",
                booking,
                user,
                category,
                Api.text(body, "body", 600),
                clock.millis())));
  }

  /**
   * 按当前用户和请求上下文返回可见反馈。
   */
  Object feedbacks(jakarta.servlet.http.HttpServletRequest req) {
    boolean staff = req.getRequestURI().contains("/admin/");
    long user = Api.num(staff ? actors.staff("support.manage") : actors.current(), "id");
    var rows =
        db.list(
            "SELECT f.id,f.booking_id AS bookingId,b.resource_id AS"
                + " resourceId,f.category,f.body,f.resolution,f.created_at AS"
                + " createdAt,f.resolved_at AS resolvedAt FROM seat_feedback f JOIN bookings b ON"
                + " b.id=f.booking_id WHERE (?=1 OR f.author_id=?) ORDER BY f.id DESC LIMIT 100",
            staff ? 1 : 0,
            user);
    for (var row : rows) {
      var item = catalog.resource(Api.str(row, "resourceId"));
      row.put(
          "location",
          catalog.byFloor.get(item.get("floorId")).get("floor") + " · " + item.get("code"));
    }
    return Api.ok(rows);
  }

  /**
   * 检查处理权限并记录反馈的解决结果。
   */
  Object resolve(long id, Map<String, Object> body) {
    long user = Api.num(actors.staff("support.manage"), "id");
    if (db.exec(
            "UPDATE seat_feedback SET resolution=?,resolved_by=?,resolved_at=? WHERE id=? AND"
                + " resolution IS NULL",
            Api.text(body, "resolution", 400),
            user,
            clock.millis(),
            id)
        == 0) throw Api.fail(409, "反馈已处理或不存在");
    var row = db.required("SELECT author_id FROM seat_feedback WHERE id=?", id);
    ops.notify(
        Api.num(row, "author_id"),
        "feedback.resolved:" + id,
        "预约反馈已答复",
        Api.text(body, "resolution", 400),
        "#mine");
    return Api.ok(Api.map("ok", true));
  }
}
