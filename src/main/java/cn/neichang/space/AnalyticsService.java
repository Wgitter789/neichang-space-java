package cn.neichang.space;

import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** One metric implementation shared by fixed reports and the AI tool. No model SQL. */
/**
 * 固定报表与 AI 工具共用的确定性统计实现。
 * 输入先转换成受限查询计划，再按图书、空间、用户三个领域聚合；输出指标、图表和可引用证据。模型不提供 SQL。
 */
@Service
class AnalyticsService {
  @org.springframework.beans.factory.annotation.Autowired LibRedis redis;
  final Store db;
  final Catalog catalog;
  final Clock clock;

  AnalyticsService(Store db, Catalog catalog, Clock clock) {
    this.db = db;
    this.catalog = catalog;
    this.clock = clock;
  }

  /**
   * 统计领域、时间边界、对比开关及展示上限组成的不可变查询计划。
   */
  record Plan(
      String domain, long start, long end, boolean comparison, String spaceType, int limit) {
    /**
     * 将查询计划转换为响应数据，并附加对比期和时区。
     */
    Map<String, Object> view() {
      return Api.map(
          "domain",
          domain,
          "startTime",
          Instant.ofEpochMilli(start).toString(),
          "endTime",
          Instant.ofEpochMilli(end).toString(),
          "comparison",
          comparison,
          "comparisonPeriod",
          comparison
              ? Api.map(
                  "startTime",
                  Instant.ofEpochMilli(start - (end - start)).toString(),
                  "endTime",
                  Instant.ofEpochMilli(start).toString())
              : null,
          "spaceType",
          spaceType,
          "limit",
          limit,
          "timezone",
          "Asia/Shanghai");
    }
  }

  /**
   * 将外部输入收敛为受限统计计划。
   * 限定领域、空间类型、结果数量和最多 90 天的有效历史区间；默认截至上海日期的当天零点，结束时间不超过当前时刻。
   */
  Plan plan(Map<String, Object> input) {
    String domain = Objects.toString(input.get("domain"), "integrated");
    String kind = Objects.toString(input.get("spaceType"), "all");
    if (!Set.of("book", "space", "users", "integrated").contains(domain)
        || !Set.of("seat", "room", "all").contains(kind)) throw Api.fail(400, "不支持的分析领域或空间类型");
    long now = clock.millis();
    long days = input.get("days") == null ? 30 : Api.number(input.get("days"));
    if (days < 1 || days > 90) throw Api.fail(400, "分析范围需为1–90天");
    long end =
        input.get("endTime") == null
            ? Catalog.today(now).atStartOfDay(Catalog.ZONE).toInstant().toEpochMilli()
            : OperationsSupport.time(input.get("endTime"));
    end = Math.min(end, now);
    long start =
        input.get("startTime") == null
            ? end - days * 86400000L
            : OperationsSupport.time(input.get("startTime"));
    if (start >= end || end - start > 90L * 86400000) throw Api.fail(400, "分析区间无效或超过90天");
    long limit = input.get("limit") == null ? 10 : Api.number(input.get("limit"));
    if (limit < 1 || limit > 30) throw Api.fail(400, "结果数量需为1–30");
    if (input.get("comparison") != null && !(input.get("comparison") instanceof Boolean))
      throw Api.fail(400, "comparison 必须为布尔值");
    return new Plan(
        domain, start, end, !Boolean.FALSE.equals(input.get("comparison")), kind, (int) limit);
  }

  /**
   * 在只读可重复读事务中生成统计快照、图表、摘要及证据索引。
   * 对比期与本期等长且紧邻本期之前；确定性结论引用指标或表格证据，演示数据与统计限制单独披露。
   */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Map<String, Object> query(Map<String, Object> input) {
    Plan p = plan(input);
    var metrics = new ArrayList<Map<String, Object>>();
    var tables = new ArrayList<Map<String, Object>>();
    var charts = new ArrayList<Map<String, Object>>();
    var limits = new ArrayList<String>();
    var evidence = new LinkedHashMap<String, Object>();
    // 对比区间长度与本期一致，紧邻本期之前，避免直接套用自然月天数。
    long previous = p.start - (p.end - p.start);
    if (Set.of("book", "integrated").contains(p.domain))
      book(p, previous, metrics, tables, charts, limits, evidence);
    if (Set.of("space", "integrated").contains(p.domain))
      space(p, previous, metrics, tables, charts, limits, evidence);
    if (Set.of("users", "integrated").contains(p.domain))
      users(p, previous, metrics, tables, charts, limits, evidence);
    long demo =
        db.count("SELECT COUNT(*) FROM demo_content WHERE kind='book' AND retired_at IS NULL");
    if (demo > 0) limits.add("馆藏包含明确标记的演示书目；相关分析不是实际图书馆运营结论。");
    var findings = new ArrayList<Map<String, Object>>();
    for (var m : metrics)
      if (m.get("previous") instanceof Number before
          && m.get("value") instanceof Number value
          && before.doubleValue() != value.doubleValue())
        findings.add(
            Api.map(
                "text",
                m.get("label") + "：本期 " + value + "，上期 " + before + "。",
                "evidenceRefs",
                List.of(m.get("id"))));
    for (var table : tables)
      if ("book.categories".equals(table.get("id"))) {
        @SuppressWarnings("unchecked")
        var rows = (List<Map<String, Object>>) table.get("rows");
        for (var row : rows.stream().limit(p.limit).toList())
          findings.add(
              Api.map(
                  "text",
                  row.get("label")
                      + "分类：本期实际借阅 "
                      + row.get("value")
                      + " 次"
                      + (p.comparison
                          ? "，上期 " + row.get("previous") + " 次，增减 " + row.get("change") + " 次。"
                          : "。"),
                  "evidenceRefs",
                  List.of(row.get("evidenceRef"))));
      }
    for (var table : tables)
      if ("space.areas".equals(table.get("id"))) {
        @SuppressWarnings("unchecked")
        var rows = (List<Map<String, Object>>) table.get("rows");
        for (var row : rows)
          if (Boolean.TRUE.equals(row.get("belowPeerAverage")))
            findings.add(
                Api.map(
                    "text",
                    row.get("label")
                        + "计划覆盖率 "
                        + row.get("planCoverage")
                        + "%，低于同类整体 "
                        + row.get("peerCoverage")
                        + "%。",
                    "evidenceRefs",
                    List.of(row.get("evidenceRef"))));
      }
    String summary =
        metrics.stream()
            .limit(4)
            .map(
                m ->
                    m.get("label")
                        + " "
                        + (m.get("value") == null ? "暂无" : m.get("value"))
                        + m.get("unit"))
            .reduce((a, b) -> a + "；" + b)
            .orElse("当前范围暂无可分析数据");
    return Api.map(
        "plan",
        p.view(),
        "summary",
        summary,
        "metrics",
        metrics,
        "tableData",
        tables,
        "chartData",
        charts,
        "insights",
        findings,
        "limitations",
        limits,
        "evidence",
        evidence,
        "demoData",
        demo > 0,
        "snapshotAt",
        Instant.ofEpochMilli(clock.millis()).toString(),
        "generatedAt",
        Instant.ofEpochMilli(clock.millis()).toString(),
        "status",
        "data_ready");
  }

  /**
   * 将统计浮点结果保留到既有实现指定的精度。
   */
  static double rounded(double x) {
    return Math.round(x * 100d) / 100d;
  }

  /**
   * 计算百分比；分母为零时返回 null，避免把无法计算的比例误写成零。
   */
  static Double ratio(double a, double b) {
    return b == 0 ? null : rounded(a / b * 100);
  }

  /**
   * 注册一个指标及其对比信息，并将该指标加入可引用的证据索引。
   */
  static void metric(
      List<Map<String, Object>> out,
      Map<String, Object> evidence,
      String id,
      String label,
      Number value,
      String unit,
      Number before) {
    var m =
        Api.map(
            "id",
            id,
            "label",
            label,
            "value",
            value,
            "unit",
            unit,
            "previous",
            before,
            "changePercent",
            before == null || value == null || before.doubleValue() == 0
                ? null
                : rounded(
                    (value.doubleValue() - before.doubleValue()) / before.doubleValue() * 100),
            "unavailableReason",
            value == null ? "zero_denominator" : null,
            "changeReason",
            before == null
                ? "comparison_unavailable"
                : before.doubleValue() == 0 ? "previous_zero" : null);
    out.add(m);
    evidence.put(id, m);
  }

  /**
   * 注册表格数据，并为表格行附加可追溯的证据引用。
   */
  static void table(
      List<Map<String, Object>> tables,
      Map<String, Object> evidence,
      String id,
      String title,
      Map<String, String> columns,
      List<Map<String, Object>> rows) {
    for (int i = 0; i < rows.size(); i++) {
      String key = id + ":" + i;
      rows.get(i).put("evidenceRef", key);
      evidence.put(key, new LinkedHashMap<>(rows.get(i)));
    }
    tables.add(Api.map("id", id, "title", title, "columns", columns, "rows", rows));
  }

  /**
   * 将确定性统计行映射为图表所需的标签、数值与单位。
   */
  static void chart(
      List<Map<String, Object>> charts,
      String id,
      String title,
      String unit,
      List<Map<String, Object>> rows,
      String label,
      String value) {
    charts.add(
        Api.map(
            "id",
            id,
            "title",
            title,
            "unit",
            unit,
            "points",
            rows.stream()
                .map(
                    r ->
                        Api.map(
                            "label",
                            r.get(label),
                            "value",
                            r.get(value),
                            "evidenceRef",
                            r.get("evidenceRef")))
                .toList()));
  }

  /**
   * 按传入的字段名与展示名称构造表格列定义。
   */
  static Map<String, String> columns(String... pairs) {
    var out = new LinkedHashMap<String, String>();
    for (int i = 0; i < pairs.length; i += 2) out.put(pairs[i], pairs[i + 1]);
    return out;
  }

  /**
   * 按实际借出时间统计给定区间内的借阅次数。
   */
  long loans(long a, long b) {
    return db.count(
        "SELECT COUNT(*) FROM library_loans WHERE borrowed_at>=? AND borrowed_at<?", a, b);
  }

  /**
   * 汇总图书借阅、归还、逾期、分类及趋势指标。
   * 统计结果由数据库事实计算；本期与上期按同一套口径处理，再填充表格、图表和限制说明。
   */
  void book(
      Plan p,
      long prev,
      List<Map<String, Object>> m,
      List<Map<String, Object>> t,
      List<Map<String, Object>> c,
      List<String> l,
      Map<String, Object> e) {
    metric(
        m,
        e,
        "book.borrowCount",
        "实际借阅",
        loans(p.start, p.end),
        "次",
        p.comparison ? loans(prev, p.start) : null);
    metric(
        m,
        e,
        "book.borrowers",
        "借阅用户",
        db.count(
            "SELECT COUNT(DISTINCT user_id) FROM library_loans WHERE borrowed_at>=? AND"
                + " borrowed_at<?",
            p.start,
            p.end),
        "人",
        null);
    long total = db.count("SELECT COUNT(*) FROM library_books WHERE archived=0");
    long used =
        db.count(
            "SELECT COUNT(DISTINCT l.book_id) FROM library_loans l JOIN library_books b ON"
                + " b.id=l.book_id WHERE b.archived=0 AND l.borrowed_at>=? AND l.borrowed_at<?",
            p.start,
            p.end);
    metric(m, e, "book.titleUtilization", "书目利用率", ratio(used, total), "%", null);
    long returned =
        db.count(
            "SELECT COUNT(*) FROM library_loans WHERE returned_at>=? AND returned_at<?",
            p.start,
            p.end);
    long late =
        db.count(
            "SELECT COUNT(*) FROM library_loans WHERE returned_at>=? AND returned_at<? AND"
                + " returned_at>due_at",
            p.start,
            p.end);
    Long previousReturns = p.comparison ? db.count(
        "SELECT COUNT(*) FROM library_loans WHERE returned_at>=? AND returned_at<?", prev, p.start) : null;
    metric(m, e, "book.returnCount", "归还", returned, "次", previousReturns);
    metric(m, e, "book.lateReturnCount", "逾期归还", late, "次", null);
    metric(m, e, "book.lateReturnRate", "逾期归还率", ratio(late, returned), "%",
        previousReturns == null ? null : ratio(db.count(
            "SELECT COUNT(*) FROM library_loans WHERE returned_at>=? AND returned_at<? AND returned_at>due_at",
            prev, p.start), previousReturns));
    metric(
        m,
        e,
        "book.currentOverdue",
        "当前逾期",
        db.count(
            "SELECT COUNT(*) FROM library_loans WHERE status IN ('borrowed','returning') AND"
                + " due_at<?",
            clock.millis()),
        "册",
        null);
    var categories = categoryRows(p, prev);
    var categoryColumns = new LinkedHashMap<String, String>();
    categoryColumns.put("label", "分类");
    categoryColumns.put("value", "本期借阅次数");
    if (p.comparison) {
      categoryColumns.put("previous", "上期借阅次数");
      categoryColumns.put("change", "增减次数");
      categoryColumns.put("changePercent", "变化 %");
    }
    table(t, e, "book.categories", "分类借阅及等长周期对比", categoryColumns, categories);
    chart(c, "book.categories", "分类借阅", "次", categories, "label", "value");
    var popular = popular(p);
    table(
        t,
        e,
        "book.popular",
        "热门图书与当前库存",
        Map.of("label", "图书", "value", "借阅次数", "available", "当前可借"),
        popular);
    var idle =
        db.list(
            "SELECT b.id AS bookId,b.title AS label FROM library_books b WHERE b.archived=0 AND NOT"
                + " EXISTS(SELECT 1 FROM library_loans l WHERE l.book_id=b.id AND l.borrowed_at>=?"
                + " AND l.borrowed_at<?) ORDER BY b.id LIMIT ?",
            p.start,
            p.end,
            p.limit);
    table(t, e, "book.idle", "周期内未发生借阅的有效书目", Map.of("label", "图书"), idle);
    var days = new TreeMap<String, Long>();
    for (var d = Catalog.today(p.start);
        d.isBefore(Catalog.today(p.end - 1).plusDays(1));
        d = d.plusDays(1)) days.put(d.toString(), 0L);
    for (var r :
        db.list(
            "SELECT borrowed_at FROM library_loans WHERE borrowed_at>=? AND borrowed_at<?",
            p.start,
            p.end))
      days.compute(
          Catalog.today(Api.num(r, "borrowed_at")).toString(), (k, v) -> v == null ? 1 : v + 1);
    var trend = new ArrayList<Map<String, Object>>();
    days.forEach((day, n) -> trend.add(Api.map("label", day, "value", n)));
    table(t, e, "book.trend", "每日借阅趋势", Map.of("label", "日期", "value", "次数"), trend);
    chart(c, "book.trend", "每日借阅趋势", "次", trend, "label", "value");
    l.add("分类采用当前图书元数据；书目利用率分母为当前有效书目。库存、逾期是生成时快照，不代表历史时点。");
    l.add("旧借阅部分缺少单册关联，本版不推断历史单册利用率；逾期归还按记录中最终到期时间计算。");
  }

  /**
   * 合并本期与上期分类借阅量，计算变化并排序。
   * 上期为零时变化百分比返回空值，同时给出原因，避免除零和误导性增长率。
   */
  List<Map<String, Object>> categoryRows(Plan p, long previous) {
    String sql =
        "SELECT b.category AS label,COUNT(*) AS value FROM library_loans l JOIN library_books b ON"
            + " b.id=l.book_id WHERE l.borrowed_at>=? AND l.borrowed_at<? GROUP BY b.category";
    var rows = new TreeMap<String, Map<String, Object>>();
    for (var item : db.list(sql, p.start, p.end))
      rows.put(
          Api.str(item, "label"),
          Api.map(
              "label",
              item.get("label"),
              "value",
              Api.num(item, "value"),
              "previous",
              p.comparison ? 0L : null));
    if (p.comparison)
      for (var item : db.list(sql, previous, p.start))
        rows.computeIfAbsent(Api.str(item, "label"), k -> Api.map("label", k, "value", 0L))
            .put("previous", Api.num(item, "value"));
    for (var row : rows.values()) {
      long current = Api.num(row, "value"), before = Api.num(row, "previous");
      row.put("change", p.comparison ? current - before : null);
      row.put(
          "changePercent",
          p.comparison && before != 0 ? rounded((current - before) * 100d / before) : null);
      row.put(
          "changeReason",
          !p.comparison ? "comparison_disabled" : before == 0 ? "previous_zero" : null);
    }
    return new ArrayList<>(
        rows.values().stream()
            .sorted(
                Comparator.<Map<String, Object>>comparingLong(r -> Api.num(r, "value"))
                    .reversed()
                    .thenComparing(r -> Api.str(r, "label")))
            .toList());
  }

  /**
   * 以毫秒时间戳表示的起止区间，供区间合并、求交或按日拆分使用。
   */
  record Span(long start, long end) {}

  /**
   * 排序并合并重叠或相邻的有效时间区间，避免重复计时。
   */
  static List<Span> merge(List<Span> input) {
    var sorted =
        input.stream()
            .filter(x -> x.end > x.start)
            .sorted(Comparator.comparingLong(Span::start))
            .toList();
    var out = new ArrayList<Span>();
    for (var s : sorted) {
      if (out.isEmpty() || out.getLast().end < s.start) out.add(s);
      else {
        var last = out.removeLast();
        out.add(new Span(last.start, Math.max(last.end, s.end)));
      }
    }
    return out;
  }

  /**
   * 对合并后的区间求毫秒总长度。
   */
  static long length(List<Span> spans) {
    return merge(spans).stream().mapToLong(s -> s.end - s.start).sum();
  }

  /**
   * 计算两组时间区间的交集，并合并可能重叠的结果。
   */
  static List<Span> intersect(List<Span> a, List<Span> b) {
    var out = new ArrayList<Span>();
    for (var x : a)
      for (var y : b)
        if (Math.max(x.start, y.start) < Math.min(x.end, y.end))
          out.add(new Span(Math.max(x.start, y.start), Math.min(x.end, y.end)));
    return merge(out);
  }

  /**
   * 从源区间中逐一扣除关闭区间，保留仍可用的片段。
   */
  static List<Span> subtract(List<Span> source, List<Span> cuts) {
    var out = new ArrayList<>(merge(source));
    for (var cut : merge(cuts)) {
      var next = new ArrayList<Span>();
      for (var s : out) {
        if (cut.end <= s.start || cut.start >= s.end) next.add(s);
        else {
          if (s.start < cut.start) next.add(new Span(s.start, cut.start));
          if (cut.end < s.end) next.add(new Span(cut.end, s.end));
        }
      }
      out = next;
    }
    return out;
  }

  /**
   * 判断日历事件的全馆、楼层或资源范围是否覆盖指定资源。
   */
  boolean applies(Map<String, Object> ev, Map<String, Object> r) {
    return "all".equals(ev.get("scope_type"))
        || "floor".equals(ev.get("scope_type"))
            && Objects.equals(ev.get("scope_id"), r.get("floorId"))
        || "resource".equals(ev.get("scope_type"))
            && Objects.equals(ev.get("scope_id"), r.get("id"));
  }

  /**
   * 重建统计区间内资源实际适用的开放时段。
   * 按规则创建和撤销时间切片，选取当时有效的开放窗口，再扣除日历关闭和资源关闭历史，避免用当前规则反推全部历史。
   */
  List<Span> opening(
      Map<String, Object> resource,
      long a,
      long b,
      List<Map<String, Object>> events,
      List<Map<String, Object>> closures,
      long coverage) {
    var result = new ArrayList<Span>();
    var cuts = new ArrayList<Span>();
    var floor = catalog.byFloor.get(Api.str(resource, "floorId"));
    for (var date = Catalog.today(a);
        !date.isAfter(Catalog.today(b - 1));
        date = date.plusDays(1)) {
      long day = date.atStartOfDay(Catalog.ZONE).toInstant().toEpochMilli(), next = day + 86400000L;
      long defaultStart = Catalog.at(date.toString(), Api.str(floor, "open")),
          defaultEnd = Catalog.at(date.toString(), Api.str(floor, "close"));
      var windows =
          events.stream()
              .filter(
                  ev ->
                      applies(ev, resource)
                          && "OPEN_WINDOW".equals(ev.get("kind"))
                          && Api.num(ev, "start_at") < next
                          && Api.num(ev, "end_at") > day)
              .sorted(
                  Comparator.<Map<String, Object>>comparingInt(
                          ev ->
                              switch (Api.str(ev, "scope_type")) {
                                case "resource" -> 0;
                                case "floor" -> 1;
                                default -> 2;
                              })
                      .thenComparing(
                          Comparator.comparingLong((Map<String, Object> ev) -> Api.num(ev, "id"))
                              .reversed()))
              .toList();
      // Reconstruct the rule that was active at each instant, including later revoked windows.
      // 按规则生效与撤销时刻切片，逐片重建历史开放窗口；不能用现在的开放状态代替历史。
      var boundaries = new TreeSet<Long>(List.of(Math.max(a, day), Math.min(b, next)));
      for (var ev : windows)
        for (String field : List.of("created_at", "disabled_at"))
          if (ev.get(field) != null) {
            long at = Api.num(ev, field);
            if (at > Math.max(a, day) && at < Math.min(b, next)) boundaries.add(at);
          }
      var points = new ArrayList<>(boundaries);
      for (int i = 1; i < points.size(); i++) {
        long from = points.get(i - 1), to = points.get(i);
        var window =
            windows.stream()
                .filter(
                    ev ->
                        Api.num(ev, "created_at") <= from
                            && (ev.get("disabled_at") == null || Api.num(ev, "disabled_at") > from))
                .findFirst();
        long s = window.map(ev -> Api.num(ev, "start_at")).orElse(defaultStart),
            end = window.map(ev -> Api.num(ev, "end_at")).orElse(defaultEnd);
        result.add(new Span(Math.max(from, s), Math.min(to, end)));
      }
    }
    for (var ev : events)
      if (applies(ev, resource) && "CLOSE".equals(ev.get("kind"))) {
        long end =
            ev.get("disabled_at") == null
                ? Api.num(ev, "end_at")
                : Math.min(Api.num(ev, "end_at"), Api.num(ev, "disabled_at"));
        cuts.add(new Span(Math.max(Api.num(ev, "start_at"), Api.num(ev, "created_at")), end));
      }
    // 把关闭和恢复事件配对为关闭区间；尚未恢复的关闭持续到查询结束。
    long closedAt = -1;
    for (var ev : closures)
      if (Objects.equals(ev.get("resource_id"), resource.get("id"))) {
        long when = Math.max(coverage, Api.num(ev, "created_at"));
        Object flag = ev.get("closed");
        if (Boolean.TRUE.equals(flag) || flag instanceof Number n && n.intValue() == 1) {
          if (closedAt < 0) closedAt = when;
        } else if (closedAt >= 0) {
          cuts.add(new Span(closedAt, when));
          closedAt = -1;
        }
      }
    if (closedAt >= 0) cuts.add(new Span(closedAt, b));
    return subtract(result, cuts);
  }

  /**
   * 将预约、签到、开放日历和关闭历史按自习区或研讨间汇总。
   * 计划时长与使用相关时长分别计算，并与可统计的开放区间求交，保持分子与分母口径一致。
   */
  List<Map<String, Object>> spaceRows(Plan p) {
    var bookings =
        db.list(
            "SELECT b.*,c.checked_at FROM bookings b LEFT JOIN booking_checkins c ON"
                + " c.booking_id=b.id WHERE (b.start_at<? AND"
                + " COALESCE(b.planned_end_at,b.end_at)>?) OR (c.checked_at>=? AND c.checked_at<?)",
            p.end,
            p.start,
            p.start,
            p.end);
    var events =
        db.list("SELECT * FROM opening_events WHERE start_at<? AND end_at>?", p.end, p.start);
    var closures =
        db.list(
            "SELECT * FROM resource_closure_events WHERE created_at<? ORDER BY created_at,id",
            p.end);
    long coverage = db.count("SELECT value FROM ai_metadata WHERE name='coverage_start'");
    var groups = new TreeMap<String, Map<String, Object>>();
    for (var resource : catalog.resources) {
      String kind = Api.str(resource, "kind");
      if (!p.spaceType.equals("all") && !p.spaceType.equals(kind)) continue;
      String group = kind.equals("seat") ? Api.str(resource, "floorId") : Api.str(resource, "id");
      String label =
          kind.equals("seat")
              ? catalog.byFloor.get(Api.str(resource, "floorId")).get("floor") + "自习区"
              : "研讨间 " + resource.get("code");
      var row =
          groups.computeIfAbsent(
              group,
              k ->
                  Api.map(
                      "groupId",
                      k,
                      "label",
                      label,
                      "kind",
                      kind,
                      "requests",
                      0L,
                      "cancelled",
                      0L,
                      "missed",
                      0L,
                      "eligible",
                      0L,
                      "checkins",
                      0L,
                      "completed",
                      0L,
                      "endedEarly",
                      0L,
                      "capacityMs",
                      0L,
                      "coverageMs",
                      0L,
                      "estimatedMs",
                      0L));
      var open = opening(resource, p.start, p.end, events, closures, coverage);
      row.put("capacityMs", Api.num(row, "capacityMs") + length(open));
      var planned = new ArrayList<Span>();
      for (var booking : bookings)
        if (Objects.equals(booking.get("resource_id"), resource.get("id"))) {
          long start = Api.num(booking, "start_at"),
              end =
                  booking.get("planned_end_at") == null
                      ? Api.num(booking, "end_at")
                      : Api.num(booking, "planned_end_at");
          String status = Api.str(booking, "status");
          if (!status.equals("cancelled"))
            planned.add(new Span(Math.max(start, p.start), Math.min(end, p.end)));
          if (start >= p.start && start < p.end) {
            row.put("requests", Api.num(row, "requests") + 1);
            if (status.equals("cancelled")) row.put("cancelled", Api.num(row, "cancelled") + 1);
            if (status.equals("completed")) row.put("completed", Api.num(row, "completed") + 1);
            if (booking.get("ended_at") != null)
              row.put("endedEarly", Api.num(row, "endedEarly") + 1);
            if (!status.equals("cancelled") && start + 1200000 <= clock.millis()) {
              row.put("eligible", Api.num(row, "eligible") + 1);
              if (booking.get("checked_at") == null) row.put("missed", Api.num(row, "missed") + 1);
            }
          }
          if (booking.get("checked_at") != null) {
            long checked = Api.num(booking, "checked_at");
            if (checked >= p.start && checked < p.end)
              row.put("checkins", Api.num(row, "checkins") + 1);
            long finish =
                booking.get("usage_end_at") == null
                    ? Api.num(booking, "end_at")
                    : Api.num(booking, "usage_end_at");
            long from = Math.max(Math.max(start, checked), p.start),
                to = Math.min(Math.min(finish, p.end), clock.millis());
            row.put("estimatedMs", Api.num(row, "estimatedMs") + Math.max(0, to - from));
          }
        }
      row.put("coverageMs", Api.num(row, "coverageMs") + length(intersect(merge(planned), open)));
    }
    var out = new ArrayList<>(groups.values());
    for (var r : out) {
      r.put("planCoverage", ratio(Api.num(r, "coverageMs"), Api.num(r, "capacityMs")));
      r.put("openHours", rounded(Api.num(r, "capacityMs") / 3600000d));
      r.put("plannedHours", rounded(Api.num(r, "coverageMs") / 3600000d));
      r.put("estimatedHours", rounded(Api.num(r, "estimatedMs") / 3600000d));
      r.put("noShowRate", ratio(Api.num(r, "missed"), Api.num(r, "eligible")));
      r.put("cancelRate", ratio(Api.num(r, "cancelled"), Api.num(r, "requests")));
    }
    out.sort(
        Comparator.<Map<String, Object>, String>comparing(r -> Api.str(r, "kind"))
            .thenComparingDouble(
                r ->
                    r.get("planCoverage") == null
                        ? Double.POSITIVE_INFINITY
                        : ((Number) r.get("planCoverage")).doubleValue()));
    for (String kind : List.of("seat", "room")) {
      var peers = out.stream().filter(r -> kind.equals(r.get("kind"))).toList();
      Double average =
          ratio(
              peers.stream().mapToLong(r -> Api.num(r, "coverageMs")).sum(),
              peers.stream().mapToLong(r -> Api.num(r, "capacityMs")).sum());
      for (var row : peers) {
        row.put("peerCoverage", average);
        row.put(
            "belowPeerAverage",
            row.get("planCoverage") instanceof Number n && average != null
                ? n.doubleValue() < average
                : null);
      }
    }
    return out;
  }

  /**
   * 汇总空间指标、分区对比与同类平均水平，生成表格及图表。
   */
  void space(
      Plan p,
      long prev,
      List<Map<String, Object>> m,
      List<Map<String, Object>> t,
      List<Map<String, Object>> c,
      List<String> l,
      Map<String, Object> e) {
    var rows = spaceRows(p);
    var before =
        p.comparison
            ? spaceRows(new Plan("space", prev, p.start, false, p.spaceType, p.limit))
            : List.<Map<String, Object>>of();
    long count = rows.stream().mapToLong(r -> Api.num(r, "requests")).sum();
    metric(
        m,
        e,
        "space.requests",
        "空间预约",
        count,
        "次",
        p.comparison ? before.stream().mapToLong(r -> Api.num(r, "requests")).sum() : null);
    metric(
        m,
        e,
        "space.checkins",
        "空间签到",
        rows.stream().mapToLong(r -> Api.num(r, "checkins")).sum(),
        "次",
        p.comparison ? before.stream().mapToLong(r -> Api.num(r, "checkins")).sum() : null);
    long previousEligible = before.stream().mapToLong(r -> Api.num(r,"eligible")).sum();
    metric(m, e, "space.eligible", "已到签到判定时间的有效预约",
        rows.stream().mapToLong(r -> Api.num(r,"eligible")).sum(), "次", p.comparison ? previousEligible : null);
    metric(
        m,
        e,
        "space.noShowRate",
        "未签到率",
        ratio(
            rows.stream().mapToLong(r -> Api.num(r, "missed")).sum(),
            rows.stream().mapToLong(r -> Api.num(r, "eligible")).sum()),
        "%",
        p.comparison ? ratio(before.stream().mapToLong(r -> Api.num(r,"missed")).sum(), previousEligible) : null);
    for (var r : rows) {
      var old =
          before.stream()
              .filter(x -> Objects.equals(x.get("groupId"), r.get("groupId")))
              .findFirst();
      r.put("previousCoverage", old.map(x -> x.get("planCoverage")).orElse(null));
      r.put(
          "changePoints",
          r.get("planCoverage") instanceof Number n && r.get("previousCoverage") instanceof Number o
              ? rounded(n.doubleValue() - o.doubleValue())
              : null);
    }
    table(
        t,
        e,
        "space.areas",
        "空间计划覆盖与签到（同类内从低到高）",
        columns(
            "label",
            "空间",
            "requests",
            "预约次数",
            "cancelled",
            "取消次数",
            "checkins",
            "周期内签到次数",
            "endedEarly",
            "提前结束次数",
            "planCoverage",
            "计划覆盖率 %",
            "peerCoverage",
            "同类整体覆盖率 %",
            "belowPeerAverage",
            "低于同类整体",
            "previousCoverage",
            "上期覆盖率 %",
            "changePoints",
            "变化百分点",
            "openHours",
            "开放资源小时",
            "noShowRate",
            "未签到率 %",
            "cancelRate",
            "取消率 %",
            "estimatedHours",
            "估算使用小时"),
        rows);
    for (String kind : List.of("seat", "room"))
      chart(
          c,
          "space." + kind,
          kind.equals("seat") ? "自习区计划覆盖率" : "研讨间计划覆盖率",
          "%",
          rows.stream().filter(r -> kind.equals(r.get("kind"))).toList(),
          "label",
          "planCoverage");
    l.add("计划覆盖率对同资源的未取消原计划区间合并，包含未签到计划；不等同实际使用率。座位小时与房间小时分别比较。");
    l.add("同类整体覆盖率按开放资源小时加权；偏低表示低于该基准，不使用模型自定阈值。没有开放时长时覆盖率为空，没有到签到截止的预约时未签到率为空。");
    l.add("签到按签到发生时间归入区间，账号数不代表研讨间实际到场人数；使用小时含系统到期估算，不能视为真实签退时长。开放安排按创建和撤销时刻重建，楼层默认时间与目录采用当前版本。");
    if ((p.comparison ? prev : p.start)
        < db.count("SELECT value FROM ai_metadata WHERE name='coverage_start'"))
      l.add("本期或对比期早于资源关闭事件的完整记录起点；更早区间不按当前关闭状态倒推历史分母，跨越起点的覆盖率比较存在数据限制。");
  }

  /**
   * 执行固定查询并提取去重用户编号，用于集合口径的用户统计。
   */
  Set<Long> ids(String sql, long a, long b) {
    var result = new HashSet<Long>();
    for (var row : db.list(sql, a, b)) result.add(Api.num(row, "user_id"));
    return result;
  }

  /**
   * 合并给定时期的活动用户集合，按用户去重后计数。
   */
  long active(long a, long b) {
    var borrowed =
        ids(
            "SELECT DISTINCT user_id FROM library_loans WHERE borrowed_at>=? AND borrowed_at<?",
            a,
            b);
    borrowed.addAll(
        ids(
            "SELECT DISTINCT b.user_id FROM bookings b JOIN booking_checkins c ON c.booking_id=b.id"
                + " WHERE c.checked_at>=? AND c.checked_at<?",
            a,
            b));
    return borrowed.size();
  }

  /**
   * 通过借阅、签到等用户集合计算活跃与交叉使用指标。
   * 交集用于表达同时使用两类服务的人群；相关占比按各自分母分别计算。
   */
  void users(
      Plan p,
      long prev,
      List<Map<String, Object>> m,
      List<Map<String, Object>> t,
      List<Map<String, Object>> c,
      List<String> l,
      Map<String, Object> e) {
    var borrowed =
        ids(
            "SELECT DISTINCT user_id FROM library_loans WHERE borrowed_at>=? AND borrowed_at<?",
            p.start,
            p.end);
    var signed =
        ids(
            "SELECT DISTINCT b.user_id FROM bookings b JOIN booking_checkins c ON c.booking_id=b.id"
                + " WHERE c.checked_at>=? AND c.checked_at<?",
            p.start,
            p.end);
    var intersection = new HashSet<>(borrowed);
    intersection.retainAll(signed);
    var union = new HashSet<>(borrowed);
    union.addAll(signed);
    metric(
        m,
        e,
        "users.active",
        "业务活跃用户",
        union.size(),
        "人",
        p.comparison ? active(prev, p.start) : null);
    metric(
        m, e, "users.crossRate", "活跃用户交叉比例", ratio(intersection.size(), union.size()), "%", null);
    metric(
        m,
        e,
        "users.borrowCrossRate",
        "借阅用户中有签到",
        ratio(intersection.size(), borrowed.size()),
        "%",
        null);
    metric(
        m,
        e,
        "users.spaceCrossRate",
        "签到用户中有借阅",
        ratio(intersection.size(), signed.size()),
        "%",
        null);
    long all = db.count("SELECT COUNT(*) FROM users");
    var rows = new ArrayList<Map<String, Object>>();
    rows.add(Api.map("label", "借阅型", "value", borrowed.size() - intersection.size()));
    rows.add(Api.map("label", "空间使用型", "value", signed.size() - intersection.size()));
    rows.add(Api.map("label", "综合使用型", "value", intersection.size()));
    rows.add(Api.map("label", "无业务活动型", "value", Math.max(0, all - union.size())));
    table(t, e, "users.segments", "用户群体", Map.of("label", "群体", "value", "人数"), rows);
    chart(c, "users.segments", "用户群体", "人", rows, "label", "value");
    l.add("群体按实际取书及签到划分；无业务活动型以当前账号集合为分母，不能解释为历史月末注册用户规模。");
  }

  // 跨查询共享同一时间窗口前 30 本，仅缓存计数，书名和可借库存始终实时读取。
  List<Map<String,Object>> popular(Plan p) {
    boolean cache = redis != null && redis.enabled();
    String key = "popular:"+p.start+":"+p.end;
    var scores = cache ? redis.ranking(key,p.limit) : null;
    if (scores!=null && !scores.isEmpty()) {
      var current = db.list("SELECT b.id AS bookId,b.title AS label,(SELECT COUNT(*) FROM library_copies x"
          +" WHERE x.book_id=b.id AND x.status='AVAILABLE') AS available FROM library_books b WHERE b.id IN ("
          +String.join(",",Collections.nCopies(scores.size(),"?"))+")",scores.keySet().toArray());
      if (current.size()==scores.size()) {
        var byId = new HashMap<Long,Map<String,Object>>();
        for (var row : current) byId.put(Api.num(row,"bookId"),row);
        var ordered = new ArrayList<Map<String,Object>>();
        scores.forEach((id,count) -> {
          var row = byId.get(id);
          row.put("value",count);
          ordered.add(row);
        });
        return ordered;
      }
    }
    var rows =
        db.list(
            "SELECT b.id AS bookId,b.title AS label,COUNT(*) AS value,(SELECT COUNT(*) FROM"
                + " library_copies x WHERE x.book_id=b.id AND x.status='AVAILABLE') AS available"
                + " FROM library_loans l JOIN library_books b ON b.id=l.book_id WHERE"
                + " l.borrowed_at>=? AND l.borrowed_at<? GROUP BY b.id,b.title ORDER BY value"
                + " DESC,b.id LIMIT ?",
            p.start,
            p.end,
            cache ? 30 : p.limit);
    if (cache) redis.publish(key,rows);
    return rows.stream().limit(p.limit).toList();
  }

  /** 按上海时间的预约开始小时追查未签到，候补按相同资源和预约时段统计。 */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Map<String,Object> attendance(Map<String,Object> input) {
    Plan p = plan(input);
    var labels = new HashMap<String,String>();
    var kinds = new HashMap<String,String>();
    for (var resource : catalog.resources) {
      String kind = Api.str(resource,"kind");
      if (!p.spaceType.equals("all") && !p.spaceType.equals(kind)) continue;
      String id = Api.str(resource,"id");
      labels.put(id, kind.equals("seat")
          ? catalog.byFloor.get(Api.str(resource,"floorId")).get("floor")+"自习区"
          : "研讨间 "+resource.get("code"));
      kinds.put(id,kind);
    }
    var groups = new TreeMap<String,Map<String,Object>>();
    long now = clock.millis();
    for (var booking : db.list(
        "SELECT b.resource_id,b.start_at,c.checked_at FROM bookings b LEFT JOIN booking_checkins c"
        + " ON c.booking_id=b.id WHERE b.start_at>=? AND b.start_at<? AND b.status<>'cancelled'",
        p.start,p.end)) {
      String id = Api.str(booking,"resource_id");
      long start = Api.num(booking,"start_at");
      if (!labels.containsKey(id) || start + 1200000 > now) continue;
      int hour = Instant.ofEpochMilli(start).atZone(Catalog.ZONE).getHour();
      String label = labels.get(id)+String.format(Locale.ROOT," %02d:00–%02d:00",hour,hour+1);
      var row = groups.computeIfAbsent(label, k -> Api.map("label",k,"kind",kinds.get(id),
          "eligible",0L,"missed",0L));
      row.put("eligible",Api.num(row,"eligible")+1);
      if (booking.get("checked_at")==null) row.put("missed",Api.num(row,"missed")+1);
    }
    var rows = new ArrayList<>(groups.values());
    for (var row : rows) row.put("noShowRate",ratio(Api.num(row,"missed"),Api.num(row,"eligible")));
    long total=0, success=0;
    for (var wait : db.list("SELECT resource_id,status FROM space_waitlist WHERE start_at>=? AND start_at<?",
        p.start,p.end)) {
      if (!labels.containsKey(Api.str(wait,"resource_id"))) continue;
      total++;
      if ("FULFILLED".equals(wait.get("status"))) success++;
    }
    var evidence = new LinkedHashMap<String,Object>();
    evidence.put("space.waitTotal",Api.map("value",total));
    evidence.put("space.waitSuccess",Api.map("value",success));
    var tables = new ArrayList<Map<String,Object>>();
    table(tables,evidence,"space.hours","按区域和预约开始小时统计",
        columns("label","区域与时段","eligible","有效预约","missed","未签到","noShowRate","未签到率 %"),rows);
    return Api.map("evidence",evidence,"tableData",tables);
  }
}
