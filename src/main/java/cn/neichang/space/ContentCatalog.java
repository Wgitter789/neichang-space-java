package cn.neichang.space;

import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
class ContentCatalog {
  final Map<String, Object> data;
  final Set<String> forumCodes = new HashSet<>(), bookLabels = new HashSet<>();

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
