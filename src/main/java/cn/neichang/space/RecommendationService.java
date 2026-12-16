package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 读者偏好、反馈与馆藏候选计算。
 * 结合显式主题、长期偏好和历史行为计算结果；硬性排除先于排序，最终返回真实馆藏和具体匹配证据。
 */
@Service
class RecommendationService {
  @org.springframework.beans.factory.annotation.Autowired LibRedis redis;
  private static final Logger LOG = LoggerFactory.getLogger(RecommendationService.class);
  final RecommendationSearch search;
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
    this.search = new RecommendationSearch(json);
    this.borrowWeight = borrowWeight;
    this.favoriteWeight = favoriteWeight;
    this.explicitWeight = explicitWeight;
    this.halfLifeDays = Math.max(1, halfLifeDays);
  }

  /**
   * 校验标签列表、数量与单项长度，并完成去重与规范化。
   */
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

  /**
   * 将存储的标签数据解析成列表，供偏好计算使用。
   */
  List<String> decode(Object value) {
    return value == null ? List.of() : tags(json.readValue(value.toString(), List.class));
  }

  /**
   * 返回主题规则中的受控词表提示。
   */
  public List<Map<String,Object>> searchHints() {
    return search.hints();
  }

  /**
   * 读取用户保存的兴趣、收藏和相关偏好信息。
   */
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

  /**
   * 在事务中保存用户明确设置的长期偏好。
   */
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

  /**
   * 清空显式正向与排除标签，并更新重置时间。
   * 历史借阅记录和收藏记录仍保留；重置时间作为后续行为权重计算的起点。
   */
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

  /**
   * 在事务中切换指定书目的收藏状态并返回更新后的结果。
   */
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

  /**
   * 校验并保存用户对推荐结果的反馈，供后续筛选或排序使用。
   */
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

  /**
   * 将行为时间转换为随时间衰减的权重，降低较早行为对排序的影响。
   */
  double decay(long at) {
    return Math.pow(0.5, Math.max(0, clock.millis() - at) / (86400000d * halfLifeDays));
  }

  /**
   * 判断指定兴趣标签是否与书目信息或主题标签匹配。
   */
  boolean matches(String tag, Map<String, Object> book, Set<String> bookTags) {
    return search.matchTerm(tag,book,bookTags,false).matched();
  }

  /**
   * 在现有事务中按输入条件计算推荐候选，并记录推荐计算所需的数据。
   */
  @Transactional
  public Map<String, Object> compute(long user, Map<String, Object> input) {
    return computeInternal(user, input);
  }

  /**
   * 保留用户原文进入规则检索，用于自然语言服务不可用时的确定性降级。
   */
  @Transactional
  public Map<String, Object> computeLiteral(long user, Map<String, Object> input, String text) {
    var literal = new LinkedHashMap<>(input);
    literal.put("text", text);
    return computeInternal(user, literal);
  }

  // 该内部方法由已有的事务入口调用；先过滤再评分，显式条件优先于长期行为偏好。
  /**
   * 组合主题、历史偏好与当前库存计算真实馆藏结果。
   * 先应用下架、排除主题、借阅历史等硬性过滤，再评分排序；有明确主题时按匹配等级选择并限制作者与分类集中度，不用无关书目补足数量。
   */
  private Map<String, Object> computeInternal(long user, Map<String, Object> input) {
    var plan = search.plan(input);
    var positive = plan.topics();
    var negative = plan.negative();
    long requestedLimit = input.get("limit") == null ? 6 : Api.number(input.get("limit"));
    if (requestedLimit < 1 || requestedLimit > 12) throw Api.fail(400, "推荐数量需为1–12");
    int limit = (int) requestedLimit;
    for (String flag : List.of("availableOnly", "excludeBorrowed"))
      if (input.get(flag) != null && !(input.get(flag) instanceof Boolean))
        throw Api.fail(400, flag + " 必须为布尔值");
    var snapshot = snapshot(user, positive, negative);
    var prefs = snapshot.prefs();
    var likes = snapshot.likes();
    var excludes = snapshot.excludes();
    var tagsByBook = snapshot.tagsByBook();
    var books = snapshot.books();
    var weights = snapshot.weights();
    var sources = snapshot.sources();
    var blocked = snapshot.blocked();
    var historyBooks = snapshot.historyBooks();
    var oldBooks = snapshot.oldBooks();
    var loans = snapshot.loans();
    var favorites = snapshot.favorites();
    var feedback = snapshot.feedback();
    boolean personalized = weights.values().stream().anyMatch(weight -> weight > 0);
    var scored = new ArrayList<Map<String, Object>>();
    var filtered = new LinkedHashMap<String,Integer>();
    // 缓存排序后的书目和证据。任何输入变化都会生成不同的指纹。
    String key = null;
    var selected = new ArrayList<Map<String,Object>>();
    if (redis != null && redis.enabled()) {
      key = "items:"+AuthService.hash(json.writeValueAsString(List.of(user,input,prefs,
          search.version,borrowWeight,favoriteWeight,explicitWeight,halfLifeDays,
          tagsByBook,books,loans,favorites,feedback)));
    }
    String cachedItems = key==null ? null : redis.read(key);
    if (cachedItems!=null) {
      selected.addAll(json.readValue(cachedItems,new tools.jackson.core.type.TypeReference<List<Map<String,Object>>>(){}));
    } else {
      for (var b : books) {
        long id = Api.num(b, "id");
        var bt = tagsByBook.getOrDefault(id, Set.of());
        String rejected = blocked.contains(id) ? "blocked"
            : plan.availableOnly() && Api.num(b,"available")==0 ? "unavailable"
            : excludes.stream().anyMatch(tag -> search.excludes(tag,b,bt)) ? "negative"
            : plan.excludeBorrowed() && historyBooks.contains(id) ? "history" : null;
        if(rejected!=null) { filtered.merge(rejected,1,Integer::sum); continue; }
        var hit=search.match(plan,b,bt);
        if(plan.active()&&!hit.matched()) { filtered.merge("topic",1,Integer::sum); continue; }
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
        if (!plan.active() && personalized && matched.isEmpty()) { filtered.merge("profile",1,Integer::sum); continue; }
        String lane =
            plan.active() ? (hit.rank()==1?"相关基础":"直接相关")
            : matched.isEmpty() ? (Api.num(b, "popularity") > 0 ? "热门馆藏" : "新书与兴趣拓展") : "兴趣匹配";
        score += Math.log1p(Api.num(b, "popularity")) * 0.6 + decay(Api.num(b, "created_at")) * 0.3;
        if (oldBooks.contains(id)) score -= 2;
        String reason =
            plan.active() ? (hit.rank()==1?"相关基础内容：":"匹配本次需求：")
                +String.join("；",hit.evidence().stream().map(RecommendationSearch::explain).toList())+"。"
            : matched.isEmpty()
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
                "relevance",
                hit.score(),
                "matchRank",
                hit.rank(),
                "matchEvidence",
                hit.evidence(),
                "matchedTags",
                matched,
                "reason",
                reason,
                "reasonCodes",
                plan.active()?List.of(hit.rank()==1?"RELATED_FOUNDATION":"TOPIC_MATCH"):matched.isEmpty()
                    ? List.of(
                        Api.num(b, "popularity") > 0 ? "RECENT_BORROWING" : "CATALOG_EXPLORATION")
                    : List.of("METADATA_MATCH"),
                "evidence",
                plan.active()?hit.evidence().stream().map(RecommendationSearch::explain).toList():basis));
      }
      Comparator<Map<String,Object>> order=Comparator.<Map<String,Object>>comparingInt(b->((Number)b.get("matchRank")).intValue()).reversed()
          .thenComparing(Comparator.<Map<String,Object>>comparingDouble(b->((Number)b.get("relevance")).doubleValue()).reversed())
          .thenComparing(Comparator.<Map<String,Object>>comparingDouble(b->((Number)b.get("score")).doubleValue()).reversed())
          .thenComparingLong(b->Api.num(b,"bookId"));
      scored.sort(order);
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
      // 明确主题模式按直接、核心、辅助匹配逐级选择；每级先控制多样性，再在同级内补选。
      if(plan.active()) {
        // Diversity is best effort within relevance tiers; auxiliary items never displace core matches.
        selected.clear(); authors.clear(); categories.clear();
        for(int tier=3;tier>=1;tier--) {
          for(int pass=0;pass<2;pass++) for(var b:scored) {
            if(selected.size()>=limit) break;
            if(((Number)b.get("matchRank")).intValue()!=tier||selected.contains(b)) continue;
            String author=Api.str(b,"author"),category=Api.str(b,"category");
            if(pass==0 && (authors.getOrDefault(author,0)>=2||categories.getOrDefault(category,0)>=Math.max(2,(limit+1)/2))) continue;
            selected.add(b); authors.merge(author,1,Integer::sum); categories.merge(category,1,Integer::sum);
          }
        }
        selected.sort(order);
      }
      if (key!=null) redis.cache(key,json.writeValueAsString(selected),120);
    }
    String run = persist(user, search.version, selected);
    var limits = new ArrayList<String>();
    limits.add("匹配使用书名、作者、分类、维护标签和简介。可借状态为生成时快照。");
    if (selected.size() < limit) limits.add("符合主题与筛选条件的书目不足，按实际匹配数量返回。");
    if (books.stream().anyMatch(b -> Api.num(b, "is_demo") > 0)) limits.add("馆藏包含明确标记的演示书目。");
    if(selected.stream().anyMatch(b->Api.num(b,"matchRank")==1)) limits.add("相关基础内容用于补充学习，不等同于直接介绍该主题的书目。");
    String notice=plan.active()&&!selected.isEmpty()&&selected.stream().allMatch(b->Api.num(b,"matchRank")==1)
        ?"未找到直接介绍该主题的馆藏，以下为相关基础内容。":"";
    if(LOG.isDebugEnabled()) LOG.debug("catalog_search {}",json.writeValueAsString(Api.map("runId",run,"ruleVersion",search.version,
        "originalTopics",plan.originalTopics(),"normalizedTopics",plan.topics(),"source",plan.source(),
        "expansionSource","recommendation-search.json","candidates",books.size(),"filtered",filtered,
        "eligible",scored.size(),"selected",selected.stream().map(b->Api.map("bookId",b.get("bookId"),"matches",b.get("matchEvidence"))).toList())));
    var result = Api.map(
        "notice",notice,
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
        search.version);
    if(plan.active()||!Api.optional(input,"text",500).isEmpty()) result.put("extractedPreferences",plan.view());
    return result;
  }

  private String persist(long user, String version, List<Map<String,Object>> selected) {
    String run = UUID.randomUUID().toString();
    db.exec(
        "INSERT INTO recommendation_runs(id,user_id,created_at,rule_version)"
              + " VALUES(?,?,?,?)",
        run,
        user,
        clock.millis(),
        version);
    int position = 0;
    for (var b : selected)
      db.exec(
          "INSERT INTO recommendation_items(run_id,book_id,position,evidence_json) VALUES(?,?,?,?)",
          run,
          b.get("bookId"),
          ++position,
          json.writeValueAsString(b));
    return run;
  }

  private record Snapshot(Map<String,Object> prefs, Set<String> likes, Set<String> excludes,
      Map<Long,Set<String>> tagsByBook, List<Map<String,Object>> books,
      Map<String,Double> weights, Map<String,String> sources,
      Set<Long> blocked, Set<Long> historyBooks, Set<Long> oldBooks,
      List<Map<String,Object>> loans, List<Map<String,Object>> favorites,
      List<Map<String,Object>> feedback) {}

  private Snapshot snapshot(long user, List<String> positive, List<String> negative) {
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
    for (var b : books) {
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
    var loans = db.list("SELECT book_id,status,borrowed_at FROM library_loans WHERE user_id=?", user);
    for (var loan : loans) {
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
    var favorites = db.list(
            "SELECT book_id,created_at FROM user_book_favorites WHERE user_id=? AND created_at>=?",
            user,
            reset);
    for (var f : favorites)
      for (String tag : tagsByBook.getOrDefault(Api.num(f, "book_id"), Set.of())) {
        weights.merge(tag, favoriteWeight * decay(Api.num(f, "created_at")), Double::sum);
        sources.putIfAbsent(tag, "收藏记录");
      }
    var feedback = db.list(
            "SELECT book_id,action FROM recommendation_feedback WHERE user_id=? AND created_at>=?",
            user,
            reset);
    for (var f : feedback) {
      long id = Api.num(f, "book_id");
      if ("not_interested".equals(f.get("action"))) blocked.add(id);
      if ("less_like_this".equals(f.get("action")))
        for (String tag : tagsByBook.getOrDefault(id, Set.of()))
          weights.merge(tag, -favoriteWeight, Double::sum);
    }
    return new Snapshot(prefs, likes, excludes, tagsByBook, books, weights, sources,
        blocked, historyBooks, oldBooks, loans, favorites, feedback);
  }

  // 只传递必要的书目字段和兴趣权重，用户身份与原始行为记录留在 Java。
  @Transactional(readOnly = true)
  public Map<String,Object> ragRequest(long user, Map<String,Object> body, String text) {
    long limit = Api.number(body.getOrDefault("limit", 6));
    if (limit < 1 || limit > 12) throw Api.fail(400, "推荐数量需为1–12");
    var snapshot = snapshot(user, List.of(), List.of());
    var catalog = new ArrayList<Map<String,Object>>();
    for (var book : snapshot.books()) {
      long id = Api.num(book,"id");
      var labels = snapshot.tagsByBook().get(id);
      if (snapshot.blocked().contains(id) ||
          snapshot.excludes().stream().anyMatch(tag -> search.excludes(tag, book, labels))) continue;
      catalog.add(Api.map("bookId", id, "title", book.get("title"), "author", book.get("author"),
          "category", book.get("category"), "summary", book.get("summary"), "tags", labels,
          "borrowed", snapshot.historyBooks().contains(id), "available", Api.num(book,"available")));
    }
    catalog.sort(Comparator.comparingLong(b -> Api.num(b,"bookId")));
    var profile = new TreeMap<String,Double>();
    snapshot.weights().forEach((tag, weight) -> profile.put(tag, Math.round(weight*100)/100.0));
    return Api.map("text", text, "catalog", catalog, "limit", limit, "profile", profile,
        "instruction", "优先满足本次需求。画像权重越高越偏好，负权重表示减少推荐。",
        "availableOnly", Boolean.TRUE.equals(body.get("availableOnly")),
        "excludeBorrowed", Boolean.TRUE.equals(body.get("excludeBorrowed")));
  }

  @Transactional
  @SuppressWarnings("unchecked")
  public Map<String,Object> acceptRag(long user, Map<String,Object> request, Map<String,Object> response) {
    var intent = (Map<String,Object>)response.get("intent");
    var items = (List<Map<String,Object>>)response.get("items");
    if (intent == null || items == null || !"complete".equals(response.get("status")))
      throw new IllegalArgumentException("Invalid ranking");
    var positive = tags(intent.get("positiveTags"));
    var negative = tags(intent.get("negativeTags"));
    var required = tags(intent.get("requiredTags"));
    var current = snapshot(user, List.of(), negative);
    var allowed = new HashSet<Long>();
    for (var b : (List<Map<String,Object>>)request.get("catalog")) allowed.add(Api.num(b,"bookId"));
    var selected = new ArrayList<Map<String,Object>>();
    boolean available = Boolean.TRUE.equals(request.get("availableOnly")) || Boolean.TRUE.equals(intent.get("availableOnly"));
    boolean excludeHistory = Boolean.TRUE.equals(request.get("excludeBorrowed")) || Boolean.TRUE.equals(intent.get("excludeBorrowed"));
    for (var item : items) {
      if (selected.size() >= Api.num(request,"limit")) break;
      long id = Api.num(item,"bookId");
      if (!allowed.remove(id) || current.blocked().contains(id) ||
          (excludeHistory && current.historyBooks().contains(id))) continue;
      var b = current.books().stream().filter(row -> Api.num(row,"id")==id).findFirst().orElse(null);
      if (b == null || (available && Api.num(b,"available") < 1)) continue;
      var labels = current.tagsByBook().get(id);
      if (current.excludes().stream().anyMatch(tag -> search.excludes(tag,b,labels))) continue;
      if (required.stream().anyMatch(tag -> !search.matchTerm(tag,b,labels,false).matched())) continue;
      String quote = Api.str(item,"quote"), reason = Api.str(item,"reason");
      if (quote.isBlank() || reason.isBlank() || !(Api.str(b,"summary").contains(quote)
          || Api.str(b,"title").contains(quote))) continue;
      selected.add(Api.map("bookId",id, "title",b.get("title"), "author",b.get("author"),
          "category",b.get("category"), "summary",b.get("summary"), "available",b.get("available"),
          "isDemo",Api.num(b,"is_demo")>0, "reason",reason, "evidence",List.of("馆藏原文 · "+quote),
          "lane","馆藏匹配", "matchRank",2, "matchedTags",labels,
          "matchEvidence",List.of(Api.map("quote",quote)), "reasonCodes",List.of("RAG_EVIDENCE")));
    }
    String question = Api.str(intent,"clarification");
    var limits = new ArrayList<String>();
    if (!Boolean.TRUE.equals(response.get("dense"))) limits.add("本次未使用向量检索。");
    if (selected.size()<Api.num(request,"limit") && question.isBlank()) limits.add("按符合条件的实际书目数量返回。");
    return Api.map("items",selected,"runId",persist(user,"rag-v2",selected),"ruleVersion","rag-v2",
        "profile",Api.map("positiveTags",current.likes(),"negativeTags",current.excludes(),
          "inferredTags",current.weights().keySet()), "status","complete","notice",question,
        "clarification",question,"limitations",limits,"executionSteps",response.get("executionSteps"),
        "extractedPreferences",Api.map("positiveTags",positive,"negativeTags",negative,
            "requiredTags",required,"availableOnly",available,"excludeBorrowed",excludeHistory));
  }
}
