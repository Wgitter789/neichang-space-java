package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/**
 * 运营总览报表。
 * 汇总借还趋势、预约需求和库存待办，并复用 AnalyticsService 的统一统计口径。
 */
@Service
class ReportService {
  final Store db;
  final Actors actors;
  final Clock clock;
  final AnalyticsService analytics;

  ReportService(Store db, Actors actors, Clock clock, AnalyticsService analytics) {
    this.db = db;
    this.actors = actors;
    this.clock = clock;
    this.analytics = analytics;
  }

  /**
   * 在只读快照中汇总指定时间范围的运营数据与待办。
   * 校验查看报表权限，统一展示借还、预约、库存及相关统计限制。
   */
  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Object report(long a, long b) {
    actors.staff("reports.view");
    if (a >= b || b - a > 90L * 86400000) throw Api.fail(400, "报告范围需为1–90天");
    long now = clock.millis();
    var statistics =
        analytics.query(
            Api.map(
                "domain",
                "integrated",
                "startTime",
                OperationsSupport.iso(a),
                "endTime",
                OperationsSupport.iso(b),
                "comparison",
                true));
    var plan = (Map<?, ?>) statistics.get("plan");
    @SuppressWarnings("unchecked")
    var metrics = (List<Map<String, Object>>) statistics.get("metrics");
    @SuppressWarnings("unchecked")
    var tables = (List<Map<String, Object>>) statistics.get("tableData");
    var demand =
        tables.stream()
            .filter(t -> "space.areas".equals(t.get("id")))
            .findFirst()
            .orElseThrow()
            .get("rows");
    var circulation = new LinkedHashMap<String, Object>();
    for (var metric : metrics) {
      String key =
          switch (Api.str(metric, "id")) {
            case "book.borrowCount" -> "pickups";
            case "book.returnCount" -> "returns";
            case "book.lateReturnCount" -> "lateReturns";
            default -> null;
          };
      if (key != null) circulation.put(key, metric.get("value"));
    }
    return Api.map(
        "startTime",
        plan.get("startTime"),
        "endTime",
        plan.get("endTime"),
        "generatedAt",
        OperationsSupport.iso(now),
        "snapshotAt",
        statistics.get("snapshotAt"),
        "analytics",
        statistics,
        "definition",
        "区间借还、分类、空间和用户群体共用统一统计口径；截止时刻最多为当前时间。空间按自习区和研讨间分组，计划覆盖小时经区间合并，不代表真实使用；逾期、单册和未结工单为当前快照。",
        "demand",
        demand,
        "overdue",
        db.list(
            "SELECT b.id AS bookId,b.title,COUNT(*) AS count,MAX(CEIL((?-l.due_at)/86400000)) AS"
                + " maxDays FROM library_loans l JOIN library_books b ON b.id=l.book_id WHERE"
                + " l.status IN ('borrowed','returning') AND l.due_at<? GROUP BY b.id,b.title ORDER"
                + " BY count DESC,b.id",
            now,
            now),
        "copies",
        db.list(
            "SELECT status,COUNT(*) AS count FROM library_copies GROUP BY status ORDER BY status"),
        "circulation",
        circulation,
        "tickets",
        db.list(
            "SELECT type,status,COUNT(*) AS count,MAX(ROUND((?-created_at)/3600000,1)) AS"
                + " oldestHours FROM support_tickets WHERE status<>'CLOSED' GROUP BY type,status"
                + " ORDER BY type,status",
            now),
        "waitlist",
        db.list(
            "SELECT b.id AS bookId,b.title,SUM(CASE WHEN w.status='WAITING' THEN 1 ELSE 0 END) AS"
                + " waiting,SUM(CASE WHEN w.status='OFFERED' THEN 1 ELSE 0 END) AS offered FROM"
                + " library_waitlist w JOIN library_books b ON b.id=w.book_id WHERE w.status IN"
                + " ('WAITING','OFFERED') GROUP BY b.id,b.title ORDER BY waiting DESC,b.id"),
        "unresolvedFeedback",
        db.count("SELECT COUNT(*) FROM seat_feedback WHERE resolution IS NULL"),
        "unresolvedForumReports",
        db.count("SELECT COUNT(*) FROM forum_reports WHERE resolution IS NULL"));
  }
}
