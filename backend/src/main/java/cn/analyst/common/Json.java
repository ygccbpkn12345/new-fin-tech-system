package cn.analyst.common;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.time.Instant;
import java.util.*;

public final class Json {

  public static final ObjectMapper M = new ObjectMapper();

  private Json() {}

  public static ObjectNode obj(Object... pairs) {
    ObjectNode n = M.createObjectNode();
    for (int i = 0; i < pairs.length; i += 2) n.set(
      pairs[i].toString(),
      M.valueToTree(pairs[i + 1])
    );
    return n;
  }

  public static ArrayNode arr() {
    return M.createArrayNode();
  }

  public static String now() {
    return Instant.now().toString();
  }

  public static String id() {
    return UUID.randomUUID().toString();
  }

  public static JsonNode parse(String text) {
    try {
      return M.readTree(text);
    } catch (Exception e) {
      throw new ApiException(
        502,
        "WORKER_RESPONSE_INVALID",
        "分析服务返回了无效JSON"
      );
    }
  }

  public static JsonNode publicValue(JsonNode n) {
    if (n == null) return NullNode.instance;
    if (n.isArray()) {
      ArrayNode a = arr();
      n.forEach(v -> a.add(publicValue(v)));
      return a;
    }
    if (n.isObject()) {
      ObjectNode o = M.createObjectNode();
      n
        .fields()
        .forEachRemaining(e -> {
          if (!e.getKey().startsWith("_")) o.set(
            e.getKey(),
            publicValue(e.getValue())
          );
        });
      return o;
    }
    return n.deepCopy();
  }

  public static String text(JsonNode n, String key, String fallback) {
    JsonNode v = n.get(key);
    return v == null || v.isNull() ? fallback : v.asText();
  }

  public static ObjectNode page(
    List<? extends JsonNode> nodes,
    int page,
    int size
  ) {
    ArrayNode items = arr();
    nodes
      .stream()
      .skip((long) (page - 1) * size)
      .limit(size)
      .forEach(n -> items.add(publicValue(n)));
    return obj(
      "items",
      items,
      "page",
      page,
      "size",
      size,
      "total",
      nodes.size()
    );
  }

  public static boolean terminal(String s) {
    return Set.of(
      "COMPLETED",
      "FAILED",
      "INTERRUPTED",
      "NOT_APPLICABLE"
    ).contains(s);
  }
}
