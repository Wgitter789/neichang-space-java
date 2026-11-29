package cn.neichang.space;

import java.time.Clock;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
class ImportService {
  final Store db;
  final CopyService copies;
  final Clock clock;

  ImportService(Store db, CopyService copies, Clock clock) {
    this.db = db;
    this.copies = copies;
    this.clock = clock;
  }

  List<Map<String, Object>> rows(Map<String, Object> body) {
    if (!(body.get("rows") instanceof List<?> input) || input.isEmpty() || input.size() > 500)
      throw Api.fail(400, "每次导入1–500行");
    List<Map<String, Object>> rows = new ArrayList<>();
    int line = 1;
    for (Object item : input) {
      line++;
      if (!(item instanceof Map<?, ?> map)) throw Api.fail(400, "第" + line + "行格式无效");
      Map<String, Object> r = new LinkedHashMap<>();
      map.forEach((k, v) -> r.put(String.valueOf(k), v));
      try {
        for (String field : List.of("title", "author", "category", "location"))
          r.put(
              field,
              Api.text(r, field, field.equals("title") ? 120 : field.equals("category") ? 30 : 80));
        r.put("isbn", Api.optional(r, "isbn", 32));
        r.put("summary", Api.optional(r, "summary", 1500));
        long n = Api.number(r.get("quantity"));
        if (n < 1 || n > 1000) throw Api.fail(400, "单行数量需为1–1000");
        r.put("quantity", n);
      } catch (Api.Failure e) {
        throw Api.fail(400, "第" + line + "行：" + e.getMessage());
      }
      rows.add(r);
    }
    if (rows.stream().mapToLong(r -> Api.num(r, "quantity")).sum() > 5000)
      throw Api.fail(400, "一次最多导入5000册");
    return rows;
  }

  Object preview(Map<String, Object> body) {
    var r = rows(body);
    return Api.map(
        "rows",
        r,
        "titleCount",
        r.size(),
        "copyCount",
        r.stream().mapToLong(x -> Api.num(x, "quantity")).sum(),
        "message",
        "每行新建一个书目及其单册，不自动合并同名书目");
  }

  Object commit(long actor, Map<String, Object> body) {
    var rows = rows(body);
    List<Long> ids = new ArrayList<>();
    for (var r : rows) {
      long now = clock.millis(),
          id =
              db.insert(
                  "INSERT INTO"
                      + " library_books(title,author,category,location,isbn,summary,total,created_at,updated_at)"
                      + " VALUES(?,?,?,?,?,?,?,?,?)",
                  r.get("title"),
                  r.get("author"),
                  r.get("category"),
                  r.get("location"),
                  r.get("isbn"),
                  r.get("summary"),
                  r.get("quantity"),
                  now,
                  now);
      copies.sync(id, Api.num(r, "quantity"), Api.str(r, "location"));
      ids.add(id);
      db.audit(actor, "book.import", id, "批量导入", now);
    }
    return Api.map(
        "bookIds",
        ids,
        "titleCount",
        ids.size(),
        "copyCount",
        rows.stream().mapToLong(r -> Api.num(r, "quantity")).sum());
  }
}
