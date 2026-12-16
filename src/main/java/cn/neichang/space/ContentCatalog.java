package cn.neichang.space;

import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 内容分类配置加载器。
 * 从类路径 JSON 读取分类数据，供前端配置接口和业务校验使用。
 */
@Component
class ContentCatalog {
  final Map<String, Object> data;
  final Set<String> forumCodes = new HashSet<>(), bookLabels = new HashSet<>();

  /**
   * 读取 content-categories.json，并提取论坛代码和馆藏分类标签供业务校验。
   */
  @SuppressWarnings("unchecked")
  ContentCatalog(ObjectMapper mapper) throws Exception {
    try (var input = ContentCatalog.class.getResourceAsStream("/content-categories.json")) {
      data = mapper.readValue(input, Map.class);
    }
    ((List<Map<String, Object>>) data.get("forum"))
        .forEach(c -> forumCodes.add(Api.str(c, "code")));
    ((List<Map<String, Object>>) data.get("books"))
        .forEach(c -> bookLabels.add(Api.str(c, "label")));
  }
}
