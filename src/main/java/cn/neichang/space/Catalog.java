package cn.neichang.space;

import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 空间资源目录及基础预约时间规则。
 * 从类路径 JSON 加载楼层与资源，使用上海时区转换日期时间；开放例外由 CalendarService 在其上叠加。
 */
@Component
class Catalog {
  final List<Map<String, Object>> floors, resources;
  final Map<String, Map<String, Object>> byResource = new HashMap<>(), byFloor = new HashMap<>();
  static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

  /**
   * 启动时读取 resources.json，并建立楼层和资源编号索引，供后续查找复用。
   */
  @SuppressWarnings("unchecked")
  Catalog(ObjectMapper mapper) throws Exception {
    var input = Catalog.class.getResourceAsStream("/resources.json");
    Map<String, Object> data = mapper.readValue(input, Map.class);
    floors = (List<Map<String, Object>>) data.get("floors");
    resources = (List<Map<String, Object>>) data.get("resources");
    floors.forEach(f -> byFloor.put(Api.str(f, "id"), f));
    resources.forEach(r -> byResource.put(Api.str(r, "id"), r));
  }

  /**
   * 按资源编号查找目录项，不存在则抛出资源未找到错误。
   */
  Map<String, Object> resource(String id) {
    var item = byResource.get(id);
    if (item == null) throw Api.fail(404, "位置不存在");
    return item;
  }

  /**
   * 将本地日期与时间按上海时区转换为 Unix 毫秒时间戳。
   */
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

  /**
   * 将毫秒时间戳转换为上海时区下的本地日期。
   */
  static LocalDate today(long now) {
    return Instant.ofEpochMilli(now).atZone(ZONE).toLocalDate();
  }

  /**
   * 计算预约放号的最后日期：上海时间 21 点前到明天，21 点起到后天。
   */
  static String lastDate(long now) {
    return today(now)
        .plusDays(Instant.ofEpochMilli(now).atZone(ZONE).getHour() >= 21 ? 2 : 1)
        .toString();
  }

  /**
   * 检查日期放号窗口、起止顺序、未来时间和楼层开放时间，单次时长限制为 30 分钟至 4 小时。
   * 返回可供页面显示的原因对象；满足基础条件时返回 null，临时日历例外交由上层处理。
   */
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
