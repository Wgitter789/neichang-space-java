package cn.neichang.space;

import java.text.Normalizer;
import java.time.Clock;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
class RecommendationService {
  private static final String RULE_VERSION = "content-v2";
  final Store db;
  final Clock clock;
  final ObjectMapper json;
  final double borrowWeight, favoriteWeight, explicitWeight, halfLifeDays;

  RecommendationService(
      Store db,
      Clock clock,
      ObjectMapper json,
      @Value("${app.ai.recommendation.borrow-weight:3}") double borrowWeight,
      @Value("${app.ai.recommendation.favorite-weight:4}") double favoriteWeight,
      @Value("${app.ai.recommendation.explicit-weight:6}") double explicitWeight,
      @Value("${app.ai.recommendation.half-life-days:90}") double halfLifeDays) {
    this.db = db;
    this.clock = clock;
    this.json = json;
    this.borrowWeight = borrowWeight;
    this.favoriteWeight = favoriteWeight;
    this.explicitWeight = explicitWeight;
    this.halfLifeDays = Math.max(1, halfLifeDays);
  }

  static List<String> tags(Object value) {
    if (value == null) return List.of();
    if (!(value instanceof List<?> list) || list.size() > 15) throw Api.fail(400, "标签需为最多15项的列表");
    var out = new LinkedHashSet<String>();
    for (Object x : list) {
      if (!(x instanceof String s) || s.isBlank() || s.codePointCount(0, s.length()) > 40)
        throw Api.fail(400, "标签长度需为1–40字");
      out.add(s.trim());
    }
    return new ArrayList<>(out);
  }

  List<String> decode(Object value) {
    return value == null ? List.of() : tags(json.readValue(value.toString(), List.class));
  }

  Map<String, Object> preferences(long user) {
    var row = db.one("SELECT * FROM user_interest_preferences WHERE user_id=?", user);
    return Api.map(
        "positiveTags",
        row == null ? List.of() : decode(row.get("positive_tags")),
        "negativeTags",
        row == null ? List.of() : decode(row.get("negative_tags")),
        "resetAt",
        row == null ? 0L : row.get("reset_at"),
        "favorites",
        db.list(
            "SELECT f.book_id AS bookId,b.title FROM user_book_favorites f JOIN library_books b ON"
                + " b.id=f.book_id WHERE f.user_id=? ORDER BY f.created_at DESC",
            user));
  }

  @Transactional
  public Map<String, Object> savePreferences(long user, Map<String, Object> body) {
    var positive = tags(body.get("positiveTags"));
    var negative = tags(body.get("negativeTags"));
    db.exec(
        "INSERT INTO user_interest_preferences(user_id,positive_tags,negative_tags,updated_at)"
            + " VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE"
            + " positive_tags=VALUES(positive_tags),negative_tags=VALUES(negative_tags),updated_at=VALUES(updated_at)",
        user,
        json.writeValueAsString(positive),
        json.writeValueAsString(negative),
        clock.millis());
    return preferences(user);
  }

  @Transactional
  public Map<String, Object> reset(long user) {
    db.exec(
        "INSERT INTO"
            + " user_interest_preferences(user_id,positive_tags,negative_tags,reset_at,updated_at)"
            + " VALUES(?,'[]','[]',?,?) ON DUPLICATE KEY UPDATE"
            + " positive_tags='[]',negative_tags='[]',reset_at=VALUES(reset_at),updated_at=VALUES(updated_at)",
        user,
        clock.millis(),
        clock.millis());
    return preferences(user);
  }

  @Transactional
  public Map<String, Object> favorite(long user, long book, boolean selected) {
    db.required("SELECT id FROM library_books WHERE id=? AND archived=0", book);
    if (selected)
      db.exec(
          "INSERT IGNORE INTO user_book_favorites(user_id,book_id,created_at) VALUES(?,?,?)",
          user,
          book,
          clock.millis());
    else db.exec("DELETE FROM user_book_favorites WHERE user_id=? AND book_id=?", user, book);
    return Api.map("bookId", book, "selected", selected);
  }

  @Transactional
  public Map<String, Object> feedback(long user, Map<String, Object> body) {
    String run = Api.text(body, "runId", 64), action = Api.text(body, "action", 24);
    long book = Api.number(body.get("bookId"));
    if (!Set.of("not_interested", "less_like_this", "favorite").contains(action))
      throw Api.fail(400, "不支持的推荐反馈");
    if (db.one(
            "SELECT i.book_id FROM recommendation_items i JOIN recommendation_runs r ON"
                + " r.id=i.run_id WHERE r.id=? AND r.user_id=? AND i.book_id=?",
            run,
            user,
            book)
        == null) throw Api.fail(403, "只能反馈自己收到的推荐");
    if (action.equals("favorite")) favorite(user, book, true);
    db.exec(
        "INSERT INTO recommendation_feedback(user_id,book_id,action,run_id,created_at)"
            + " VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE"
            + " run_id=VALUES(run_id),created_at=VALUES(created_at)",
        user,
        book,
        action,
        run,
        clock.millis());
    return Api.map("saved", true);
  }

  double decay(long at) {
    return Math.pow(0.5, Math.max(0, clock.millis() - at) / (86400000d * halfLifeDays));
  }

  static boolean matches(String tag, Map<String, Object> book, Set<String> bookTags) {
    String term = normalized(tag);
    return bookTags.stream().anyMatch(value -> normalized(value).equals(term))
        || normalized(Api.str(book, "category")).equals(term)
        || normalized(Api.str(book, "author")).equals(term)
        || containsTerm(normalized(Api.str(book, "title")), term)
        || (term.codePointCount(0, term.length()) > 1
            && containsTerm(normalized(Api.str(book, "summary")), term));
  }

  private static String normalized(String value) {
    return Normalizer.normalize(value, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
  }

  private static boolean containsTerm(String value, String term) {
    if (!value.contains(term)) return false;
    if (!term.matches("[a-z0-9][a-z0-9 .+#/_-]*")) return true;
    return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(term) + "(?![a-z0-9])")
        .matcher(value).find();
  }

  @Transactional
  public Map<String, Object> compute(long user, Map<String, Object> input) {
    return compute(user, input, false);
  }

  @Transactional
  public Map<String, Object> computeLiteral(long user, Map<String, Object> input, String text) {
    var literal = new LinkedHashMap<>(input);
    if (text.codePointCount(0, text.length()) <= 40) literal.put("positiveTags", List.of(text));
    return compute(user, literal, true);
  }

  private Map<String, Object> compute(long user, Map<String, Object> input, boolean literalOnly) {
    var positive = tags(input.get("positiveTags"));
    var negative = tags(input.get("negativeTags"));
    long requestedLimit = input.get("limit") == null ? 6 : Api.number(input.get("limit"));
    if (requestedLimit < 1 || requestedLimit > 12) throw Api.fail(400, "推荐数量需为1–12");
    int limit = (int) requestedLimit;
    for (String flag : List.of("availableOnly", "excludeBorrowed"))
      if (input.get(flag) != null && !(input.get(flag) instanceof Boolean))
        throw Api.fail(400, flag + " 必须为布尔值");
    var prefs = preferences(user);
    long reset = Api.num(prefs, "resetAt");
    var likes = new LinkedHashSet<>(tags(prefs.get("positiveTags")));
    likes.addAll(positive);
    var excludes = new LinkedHashSet<>(tags(prefs.get("negativeTags")));
    excludes.addAll(negative);
    var tagsByBook = new HashMap<Long, Set<String>>();
    for (var r : db.list("SELECT book_id,tag FROM book_tags"))
      tagsByBook
          .computeIfAbsent(Api.num(r, "book_id"), k -> new LinkedHashSet<>())
          .add(Api.str(r, "tag"));
    var books =
        db.list(
            "SELECT b.id,b.title,b.author,b.category,b.summary,b.created_at,(SELECT COUNT(*) FROM"
                + " library_copies c WHERE c.book_id=b.id AND c.status='AVAILABLE') AS"
                + " available,(SELECT COUNT(*) FROM library_loans l WHERE l.book_id=b.id AND"
                + " l.borrowed_at>=?) AS popularity,(SELECT COUNT(*) FROM demo_content d WHERE"
                + " d.kind='book' AND d.entity_id=b.id) AS is_demo FROM library_books b WHERE"
                + " b.archived=0",
            clock.millis() - 90L * 86400000);
    var byId = new HashMap<Long, Map<String, Object>>();
    for (var b : books) {
      byId.put(Api.num(b, "id"), b);
      tagsByBook
          .computeIfAbsent(Api.num(b, "id"), k -> new LinkedHashSet<>())
          .add(Api.str(b, "category"));
    }
    var weights = new HashMap<String, Double>();
    var sources = new HashMap<String, String>();
    for (String tag : likes) {
      weights.merge(tag, explicitWeight, Double::sum);
      sources.put(tag, "主动兴趣");
    }
    var oldBooks = new HashSet<Long>();
    var historyBooks = new HashSet<Long>();
    var blocked = new HashSet<Long>();
    for (var loan :
        db.list("SELECT book_id,status,borrowed_at FROM library_loans WHERE user_id=?", user)) {
      long id = Api.num(loan, "book_id");
      if (Set.of("requested", "borrowed", "returning").contains(Api.str(loan, "status")))
        blocked.add(id);
      if (loan.get("borrowed_at") != null) {
        historyBooks.add(id);
        if (Api.num(loan, "borrowed_at") >= reset) {
          oldBooks.add(id);
          for (String tag : tagsByBook.getOrDefault(id, Set.of())) {
            weights.merge(tag, borrowWeight * decay(Api.num(loan, "borrowed_at")), Double::sum);
            sources.putIfAbsent(tag, "实际借阅记录");
          }
        }
      }
    }
    for (var f :
        db.list(
            "SELECT book_id,created_at FROM user_book_favorites WHERE user_id=? AND created_at>=?",
            user,
            reset))
      for (String tag : tagsByBook.getOrDefault(Api.num(f, "book_id"), Set.of())) {
        weights.merge(tag, favoriteWeight * decay(Api.num(f, "created_at")), Double::sum);
        sources.putIfAbsent(tag, "收藏记录");
      }
    for (var f :
        db.list(
            "SELECT book_id,action FROM recommendation_feedback WHERE user_id=? AND created_at>=?",
            user,
            reset)) {
      long id = Api.num(f, "book_id");
      if ("not_interested".equals(f.get("action"))) blocked.add(id);
      if ("less_like_this".equals(f.get("action")))
        for (String tag : tagsByBook.getOrDefault(id, Set.of()))
          weights.merge(tag, -favoriteWeight, Double::sum);
    }
    boolean personalized = weights.values().stream().anyMatch(weight -> weight > 0);
    var scored = new ArrayList<Map<String, Object>>();
    for (var b : books) {
      long id = Api.num(b, "id");
      var bt = tagsByBook.getOrDefault(id, Set.of());
      if (blocked.contains(id)
          || Boolean.TRUE.equals(input.get("availableOnly")) && Api.num(b, "available") == 0
          || excludes.stream().anyMatch(tag -> matches(tag, b, bt))
          || Boolean.TRUE.equals(input.get("excludeBorrowed")) && historyBooks.contains(id)
          || ((literalOnly || !positive.isEmpty())
              && positive.stream().noneMatch(tag -> matches(tag, b, bt))))
        continue;
      var matched = new ArrayList<String>();
      double score = 0;
      var basis = new ArrayList<String>();
      for (var entry : weights.entrySet())
        if (matches(entry.getKey(), b, bt)) {
          score += entry.getValue();
          if (entry.getValue() > 0) {
            matched.add(entry.getKey());
            basis.add(entry.getKey() + "：" + sources.getOrDefault(entry.getKey(), "兴趣关联"));
          }
        }
      if (personalized && matched.isEmpty() && positive.isEmpty()) continue;
      String lane =
          matched.isEmpty() ? (Api.num(b, "popularity") > 0 ? "热门馆藏" : "新书与兴趣拓展") : "兴趣匹配";
      score += Math.log1p(Api.num(b, "popularity")) * 0.6 + decay(Api.num(b, "created_at")) * 0.3;
      if (oldBooks.contains(id)) score -= 2;
      String reason =
          matched.isEmpty()
              ? (Api.num(b, "popularity") > 0
                  ? "该书在近90天有实际借阅记录，可作为热门馆藏参考。"
                  : "该书为有效馆藏，可作为新书与兴趣拓展候选。")
              : "与你的“" + String.join("、", matched) + "”兴趣及馆藏分类、标签或简介相匹配。";
      scored.add(
          Api.map(
              "bookId",
              id,
              "title",
              b.get("title"),
              "author",
              b.get("author"),
              "category",
              b.get("category"),
              "summary",
              b.get("summary"),
              "available",
              b.get("available"),
              "isDemo",
              Api.num(b, "is_demo") > 0,
              "lane",
              lane,
              "score",
              score,
              "matchedTags",
              matched,
              "reason",
              reason,
              "reasonCodes",
              matched.isEmpty()
                  ? List.of(
                      Api.num(b, "popularity") > 0 ? "RECENT_BORROWING" : "CATALOG_EXPLORATION")
                  : List.of("METADATA_MATCH"),
              "evidence",
              basis));
    }
    scored.sort(
        Comparator.<Map<String, Object>>comparingDouble(
                b -> ((Number) b.get("score")).doubleValue())
            .reversed()
            .thenComparingLong(b -> Api.num(b, "bookId")));
    var selected = new ArrayList<Map<String, Object>>();
    var authors = new HashMap<String, Integer>();
    var categories = new HashMap<String, Integer>();
    for (var b : scored) {
      if (selected.size() >= limit) break;
      String author = Api.str(b, "author"), category = Api.str(b, "category");
      if (authors.getOrDefault(author, 0) >= 2
          || categories.getOrDefault(category, 0) >= Math.max(2, (limit + 1) / 2)) continue;
      selected.add(b);
      authors.merge(author, 1, Integer::sum);
      categories.merge(category, 1, Integer::sum);
    }
    String run = UUID.randomUUID().toString();
    db.exec(
        "INSERT INTO recommendation_runs(id,user_id,created_at,rule_version)"
              + " VALUES(?,?,?,?)",
        run,
        user,
        clock.millis(),
        RULE_VERSION);
    int position = 0;
    for (var b : selected)
      db.exec(
          "INSERT INTO recommendation_items(run_id,book_id,position,evidence_json) VALUES(?,?,?,?)",
          run,
          b.get("bookId"),
          ++position,
          json.writeValueAsString(b));
    var limits = new ArrayList<String>();
    limits.add("匹配使用书名、作者、分类、维护标签和简介。可借状态为生成时快照。");
    if (selected.size() < limit) limits.add("符合主题与筛选条件的书目不足，按实际匹配数量返回。");
    if (books.stream().anyMatch(b -> Api.num(b, "is_demo") > 0)) limits.add("馆藏包含明确标记的演示书目。");
    return Api.map(
        "runId",
        run,
        "items",
        selected,
        "profile",
        Api.map(
            "positiveTags",
            likes,
            "negativeTags",
            excludes,
            "inferredTags",
            weights.keySet().stream().filter(k -> weights.get(k) > 0).sorted().toList()),
        "limitations",
        limits,
        "status",
        "data_ready",
        "ruleVersion",
        RULE_VERSION);
  }
}
