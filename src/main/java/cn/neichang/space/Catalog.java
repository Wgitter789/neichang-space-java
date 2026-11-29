package cn.neichang.space;

import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
class Catalog {
  final List<Map<String, Object>> floors, resources;
  final Map<String, Map<String, Object>> byResource = new HashMap<>(), byFloor = new HashMap<>();
  static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  @SuppressWarnings("unchecked")
  Catalog(ObjectMapper mapper) throws Exception {
    var input = Catalog.class.getResourceAsStream("/resources.json");
    Map<String, Object> data = mapper.readValue(input, Map.class);
    floors = (List<Map<String, Object>>) data.get("floors");
    resources = (List<Map<String, Object>>) data.get("resources");
    floors.forEach(f -> byFloor.put(Api.str(f, "id"), f));
    resources.forEach(r -> byResource.put(Api.str(r, "id"), r));
  }

  Map<String, Object> resource(String id) {
    var item = byResource.get(id);
    if (item == null) throw Api.fail(404, "位置不存在");
    return item;
  }

  static long at(String day, String time) {
    try {
      return LocalDate.parse(day)
          .atTime(LocalTime.parse(time))
          .atZone(ZONE)
          .toInstant()
          .toEpochMilli();
    } catch (Exception e) {
      throw Api.fail(400, "日期或时间无效");
    }
  }

  static LocalDate today(long now) {
    return Instant.ofEpochMilli(now).atZone(ZONE).toLocalDate();
  }

  static String lastDate(long now) {
    return today(now)
        .plusDays(Instant.ofEpochMilli(now).atZone(ZONE).getHour() >= 21 ? 2 : 1)
        .toString();
  }

  Map<String, Object> issue(
      String date, String start, String end, Map<String, Object> floor, long now) {
    long a = at(date, start), b = at(date, end);
    if (a >= b) return Api.map("state", "invalid", "reason", "结束时间需晚于开始时间");
    if (date.compareTo(lastDate(now)) > 0)
      return Api.map("state", "unreleased", "reason", "这一天尚未放号");
    if (a < now) return Api.map("state", "past", "reason", "请选择未来时段");
    if (start.compareTo(Api.str(floor, "open")) < 0 || end.compareTo(Api.str(floor, "close")) > 0)
      return Api.map("state", "closed", "reason", "超出开放时间");
    if (b - a < 1800000 || b - a > 14400000)
      return Api.map("state", "invalid", "reason", "单次预约30分钟至4小时");
    return null;
  }
}
