package cn.analyst.config;

import cn.analyst.common.*;
import cn.analyst.worker.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.net.URI;
import java.util.*;
import org.springframework.stereotype.Service;

@Service
public class SettingsService {

  private final WorkerClient worker;

  public SettingsService(WorkerClient w) {
    worker = w;
  }

  private ObjectNode settings(JsonNode r) {
    return Json.obj(
      "llmConfig",
      Json.obj(
        "baseUrl",
        r.path("baseUrl").asText(),
        "quickThinkLlm",
        r.path("quickThinkLlm").asText(),
        "deepThinkLlm",
        r.path("deepThinkLlm").asText(),
        "timeout",
        r.path("timeout").asInt(120),
        "maxRetries",
        r.path("maxRetries").asInt(3),
        "apiKeyConfigured",
        r.path("apiKeyConfigured").asBoolean(),
        "maskedApiKey",
        r.get("maskedApiKey")
      ),
      "dataConfig",
      Json.obj(
        "dataSource",
        r.path("dataSource").asText("local_file"),
        "crawlUrl",
        r.path("crawlUrl").asText(),
        "dataDir",
        r.path("dataDir").asText(),
        "dataCache",
        r.path("dataCache").asText(),
        "resultDir",
        r.path("resultDir").asText(),
        "tushareTokenConfigured",
        r.path("tushareTokenConfigured").asBoolean(),
        "maskedTushareToken",
        r.get("maskedTushareToken")
      )
    );
  }

  public ObjectNode get() {
    return settings(worker.get("/api/config"));
  }

  public ObjectNode patch(JsonNode body) {
    Input.fields(body, "llmConfig", "dataConfig");
    if (body.isEmpty()) throw ApiException.invalid("至少提供一项修改");
    ObjectNode flat = Json.M.createObjectNode();
    for (String section : List.of("llmConfig", "dataConfig")) if (
      body.has(section)
    ) {
      JsonNode n = body.get(section);
      if (section.equals("llmConfig")) Input.fields(
        n,
        "baseUrl",
        "quickThinkLlm",
        "deepThinkLlm",
        "timeout",
        "maxRetries",
        "apiKey",
        "clearApiKey"
      );
      else Input.fields(
        n,
        "dataSource",
        "crawlUrl",
        "dataDir",
        "dataCache",
        "resultDir",
        "tushareToken",
        "clearTushareToken"
      );
      if (n.isEmpty()) throw ApiException.invalid("配置分组不能为空");
      n
        .fields()
        .forEachRemaining(e -> {
          String k = e.getKey();
          JsonNode v = e.getValue();
          if (v.isNull()) throw ApiException.invalid("不能以null清除配置");
          if (k.equals("timeout") || k.equals("maxRetries")) {
            if (
              !v.isIntegralNumber() ||
              v.asLong() > (long) Integer.MAX_VALUE ||
              v.asInt() < (k.equals("timeout") ? 1 : 0)
            ) throw ApiException.invalid(k + "取值不正确");
          } else if (k.startsWith("clear")) {
            if (!v.isBoolean()) throw ApiException.invalid(k + "必须是布尔值");
          } else {
            if (
              !v.isTextual() || v.asText().isBlank()
            ) throw ApiException.invalid(k + "不能为空");
            if (
              (k.equals("apiKey") || k.equals("tushareToken")) &&
              v.asText().contains("****")
            ) throw ApiException.invalid("脱敏值不能作为凭据提交");
            if (k.equals("baseUrl") || k.equals("crawlUrl")) url(v.asText());
            if (k.equals("dataSource")) Input.source(v.asText(), true);
          }
          flat.set(k, v);
        });
    }
    if (
      (flat.path("clearApiKey").asBoolean() && flat.has("apiKey")) ||
      (flat.path("clearTushareToken").asBoolean() && flat.has("tushareToken"))
    ) throw ApiException.invalid("不能同时清除和设置同一凭据");
    JsonNode result = worker.call("POST", "/api/config", flat);
    return settings(result.has("config") ? result.get("config") : result);
  }

  static void url(String s) {
    try {
      URI u = URI.create(s);
      if (
        !Set.of("http", "https").contains(u.getScheme()) ||
        u.getHost() == null ||
        u.getUserInfo() != null
      ) throw new IllegalArgumentException();
    } catch (Exception e) {
      throw ApiException.invalid("必须使用不含凭据的http(s)地址");
    }
  }

  private JsonNode convert(JsonNode n, boolean toWorker) {
    if (n.isArray()) {
      ArrayNode a = Json.arr();
      n.forEach(v -> a.add(convert(v, toWorker)));
      return a;
    }
    if (!n.isObject()) return n.deepCopy();
    ObjectNode o = Json.M.createObjectNode();
    Map<String, String> fields = Map.of(
      "requiredParameters",
      "required_parameters",
      "localTool",
      "local_tool",
      "timeoutSeconds",
      "timeout_seconds",
      "requestMapping",
      "request_mapping",
      "responseMapping",
      "response_mapping",
      "summaryField",
      "summary_field"
    );
    n
      .fields()
      .forEachRemaining(e -> {
        String k = e.getKey(), mapped = k;
        for (var f : fields.entrySet()) if (
          k.equals(toWorker ? f.getKey() : f.getValue())
        ) mapped = toWorker ? f.getValue() : f.getKey();
        o.set(
          mapped,
          Set.of(
              "requestMapping",
              "responseMapping",
              "request_mapping",
              "response_mapping"
            ).contains(k)
            ? e.getValue()
            : convert(e.getValue(), toWorker)
        );
      });
    return o;
  }

  public JsonNode algorithms() {
    return convert(worker.get("/api/algorithms"), false);
  }

  public JsonNode localTools() {
    return convert(worker.get("/api/algorithms/local-tools"), false);
  }

  private String name(String name) {
    if (
      name == null || !name.matches("[a-zA-Z][a-zA-Z0-9_-]{0,63}")
    ) throw ApiException.invalid("工具名称格式错误");
    return name;
  }

  public JsonNode algorithm(String name) {
    return convert(worker.get("/api/algorithms/" + name(name)), false);
  }

  public JsonNode save(String pathName, JsonNode body) {
    Input.fields(
      body,
      "name",
      "description",
      "requiredParameters",
      "kind",
      "localTool",
      "http"
    );
    String name = name(Input.required(body, "name", 64));
    Input.required(body, "description", 2000);
    if (
      Set.of("general_chat", "local-tools").contains(name)
    ) throw ApiException.invalid("工具名称为保留名称");
    if (pathName != null && !name.equals(pathName)) throw ApiException.invalid(
      "工具名称不能修改"
    );
    String kind = Input.required(body, "kind", 10);
    if (!Set.of("python", "http").contains(kind)) throw ApiException.invalid(
      "工具类型必须为python/http"
    );
    if (body.has("requiredParameters")) {
      JsonNode a = body.get("requiredParameters");
      Set<String> seen = new HashSet<>();
      if (!a.isArray() || a.size() > 50) throw ApiException.invalid(
        "必填参数必须是长度不超过50的数组"
      );
      for (JsonNode v : a) if (
        !v.isTextual() ||
        !v.asText().matches("[A-Za-z_][A-Za-z0-9_]{0,63}") ||
        !seen.add(v.asText())
      ) throw ApiException.invalid("参数名无效或重复");
    }
    if (kind.equals("python")) {
      Input.required(body, "localTool", 100);
      if (body.hasNonNull("http")) throw ApiException.invalid(
        "Python工具不能配置HTTP"
      );
    } else {
      if (body.hasNonNull("localTool")) throw ApiException.invalid(
        "HTTP工具不能绑定本地实现"
      );
      JsonNode h = body.get("http");
      Input.fields(
        h,
        "url",
        "method",
        "timeoutSeconds",
        "requestMapping",
        "responseMapping",
        "summaryField"
      );
      url(Input.required(h, "url", 2000));
      if (
        h.has("method") &&
        !Set.of("GET", "POST").contains(h.path("method").asText())
      ) throw ApiException.invalid("HTTP方法无效");
      if (
        h.has("timeoutSeconds") &&
        (!h.get("timeoutSeconds").isNumber() ||
          h.path("timeoutSeconds").asDouble() <= 0 ||
          h.path("timeoutSeconds").asDouble() > 300)
      ) throw ApiException.invalid("超时范围为(0,300]");
      for (String k : List.of("requestMapping", "responseMapping")) if (
        h.has(k)
      ) {
        if (!h.get(k).isObject()) throw ApiException.invalid(
          "参数映射必须是对象"
        );
        h
          .get(k)
          .forEach(v -> {
            if (!v.isTextual()) throw ApiException.invalid(
              "映射值必须为字符串"
            );
          });
      }
    }
    return convert(
      worker.call(
        pathName == null ? "POST" : "PUT",
        "/api/algorithms" + (pathName == null ? "" : "/" + name),
        convert(body, true)
      ),
      false
    );
  }

  public void delete(String name) {
    worker.call("DELETE", "/api/algorithms/" + name(name), null);
  }
}
