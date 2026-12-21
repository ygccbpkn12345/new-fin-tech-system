package cn.analyst.analysis;

import cn.analyst.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import java.util.regex.*;
import org.springframework.stereotype.Component;

@Component
public class ReportMapper {

  public static final List<String> MODULES = List.of(
    "market_analyst",
    "news_analyst",
    "fundamentals_analyst",
    "industry_analyst",
    "momentum_analyst",
    "router",
    "manager",
    "risk_manager",
    "final_decision"
  );
  private static final Map<String, String> IDS = Map.of(
    "market",
    "market_analyst",
    "news",
    "news_analyst",
    "company",
    "fundamentals_analyst",
    "fundamentals",
    "fundamentals_analyst",
    "industry",
    "industry_analyst",
    "momentum",
    "momentum_analyst"
  );

  public static JsonNode numeric(JsonNode n, double min, double max) {
    if (
      n == null ||
      !n.isNumber() ||
      !Double.isFinite(n.asDouble()) ||
      n.asDouble() < min ||
      n.asDouble() > max
    ) return NullNode.instance;
    return n;
  }

  static JsonNode text(JsonNode n) {
    return (
        n == null ||
        !n.isTextual() ||
        n.asText().isBlank() ||
        n.asText().equals("--")
      )
      ? NullNode.instance
      : n;
  }

  static ArrayNode strings(JsonNode n) {
    ArrayNode a = Json.arr();
    if (n != null && n.isArray()) n.forEach(v -> {
      if (v.isTextual()) a.add(v.asText());
    });
    return a;
  }

  private String module(String id) {
    return IDS.getOrDefault(id, id);
  }

  public static String action(JsonNode d) {
    return switch (d.path("action").asText()) {
      case "买入", "BUY" -> "BUY";
      case "谨慎买入", "CAUTIOUS_BUY" -> "CAUTIOUS_BUY";
      case "观望", "HOLD" -> "HOLD";
      default -> "UNKNOWN";
    };
  }

  public static JsonNode position(JsonNode d) {
    String p = d.path("position").asText();
    if (!p.matches("\\s*\\d+(\\.\\d+)?%\\s*")) return NullNode.instance;
    try {
      return numeric(
        DoubleNode.valueOf(Double.parseDouble(p.replace("%", "").trim()) / 100),
        0,
        1
      );
    } catch (Exception e) {
      return NullNode.instance;
    }
  }

  private JsonNode raw(JsonNode task, String module, String field) {
    return text(task.path("modules").path(module).path("result").get(field));
  }

  private JsonNode parsedConfidence(String report) {
    Matcher m = Pattern.compile(
      "置信度[^0-9]{0,10}([0-9]+(?:\\.[0-9]+)?)"
    ).matcher(report);
    return m.find()
      ? numeric(DoubleNode.valueOf(Double.parseDouble(m.group(1))), 0, 1)
      : NullNode.instance;
  }

  private JsonNode sourceWeight(JsonNode snapshot, String module) {
    String source = raw(snapshot, "router", "router").asText("");
    Matcher m = Pattern.compile(
      "[\\\"']?" +
      Pattern.quote(module) +
      "[\\\"']?\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)"
    ).matcher(source);
    return m.find()
      ? numeric(DoubleNode.valueOf(Double.parseDouble(m.group(1))), 0, 1)
      : NullNode.instance;
  }

  private ObjectNode parsedDecision(JsonNode source) {
    String text = source.asText("");
    Matcher a = Pattern.compile("操作[：:]\\s*\\[?(买入|观望)\\]?").matcher(
      text
    );
    Matcher p = Pattern.compile(
      "仓位[：:]\\s*\\[?([0-9]+(?:\\.[0-9]+)?)%?\\]?"
    ).matcher(text);
    String action = a.find()
      ? a.group(1).equals("买入") ? "BUY" : "HOLD"
      : "UNKNOWN";
    JsonNode ratio = p.find()
      ? numeric(DoubleNode.valueOf(Double.parseDouble(p.group(1)) / 100), 0, 1)
      : NullNode.instance;
    if (
      action.equals("BUY") &&
      !ratio.isNull() &&
      ratio.asDouble() > 0 &&
      ratio.asDouble() <= .2
    ) action = "CAUTIOUS_BUY";
    return Json.obj("action", action, "positionRatio", ratio);
  }

  public ObjectNode report(ObjectNode task, JsonNode snapshot) {
    JsonNode r = snapshot.path("result"), s = r.path("stock"), d = r.path(
      "finalDecision"
    );
    String mode = r.path("analysisMode").asText();
    if (!Set.of("mock", "model").contains(mode)) throw new ApiException(
      502,
      "WORKER_RESPONSE_INVALID",
      "报告缺少真实执行模式标记"
    );
    ArrayNode analysts = Json.arr(), weights = Json.arr(), chart = Json.arr();
    for (JsonNode a : r.path("analysts")) {
      String m = module(a.path("id").asText());
      if (!MODULES.subList(0, 5).contains(m)) continue;
      String report = a.path("report").asText();
      String signal;
      if (mode.equals("mock")) signal = switch (a.path("signal").asText()) {
        case "bullish" -> "BULLISH";
        case "bearish" -> "BEARISH";
        case "neutral" -> "NEUTRAL";
        default -> "UNKNOWN";
      };
      else signal = report.matches("(?s).*建议决策[：:]\\s*\\[?买入.*")
        ? "BULLISH"
        : report.matches("(?s).*建议决策[：:]\\s*\\[?观望.*")
          ? "NEUTRAL"
          : "UNKNOWN";
      analysts.add(
        Json.obj(
          "module",
          m,
          "name",
          a.path("name").asText(),
          "status",
          a.path("status").asText().equals("completed")
            ? "COMPLETED"
            : "WAITING",
          "signal",
          signal,
          "confidence",
          mode.equals("mock")
            ? numeric(a.get("confidence"), 0, 1)
            : parsedConfidence(report),
          "routeWeight",
          mode.equals("mock")
            ? numeric(a.get("routeWeight"), 0, 1)
            : sourceWeight(snapshot, m),
          "summary",
          text(a.get("summary")),
          "report",
          text(a.get("report"))
        )
      );
    }
    for (JsonNode w : r.path("routerWeights")) {
      String m = module(w.path("id").asText());
      if (MODULES.contains(m)) {
        JsonNode confidence = NullNode.instance;
        for (JsonNode a : analysts) if (
          a.path("module").asText().equals(m)
        ) confidence = a.path("confidence");
        weights.add(
          Json.obj(
            "module",
            m,
            "finalWeight",
            mode.equals("mock")
              ? numeric(w.get("finalWeight"), 0, 1)
              : sourceWeight(snapshot, m),
            "confidenceWeight",
            confidence,
            "historicalWeight",
            null
          )
        );
      }
    }
    for (JsonNode p : r.path("chartData")) {
      if (
        !p.hasNonNull("date") ||
        numeric(p.get("price"), 0, Double.MAX_VALUE).isNull()
      ) continue;
      chart.add(
        Json.obj(
          "date",
          p.path("date").asText(),
          "price",
          p.get("price"),
          "ma5",
          numeric(p.get("ma5"), 0, Double.MAX_VALUE),
          "ma10",
          numeric(p.get("ma10"), 0, Double.MAX_VALUE),
          "volume",
          numeric(p.get("volume"), 0, Double.MAX_VALUE),
          "up",
          p.path("up").asBoolean()
        )
      );
    }
    ObjectNode stock = Json.obj(
      "stockCode",
      task.path("stockCode"),
      "stockName",
      Json.text(s, "name", task.path("stockName").asText()),
      "analysisDate",
      task.path("analysisDate"),
      "currentPrice",
      numeric(s.get("currentPrice"), 0, Double.MAX_VALUE),
      "changePercent",
      numeric(s.get("changePercent"), -Double.MAX_VALUE, Double.MAX_VALUE),
      "high",
      numeric(s.get("high"), 0, Double.MAX_VALUE),
      "low",
      numeric(s.get("low"), 0, Double.MAX_VALUE),
      "volumeText",
      text(s.get("volume"))
    );
    JsonNode confidence = mode.equals("mock")
      ? numeric(d.get("confidence"), 0, 1)
      : NullNode.instance;
    if (mode.equals("model") && !analysts.isEmpty()) {
      double sum = 0;
      boolean valid = true;
      for (JsonNode a : analysts) {
        if (a.path("confidence").isNull()) valid = false;
        else sum += a.path("confidence").asDouble();
      }
      if (valid) confidence = DoubleNode.valueOf(sum / analysts.size());
    }
    ObjectNode finalFields = mode.equals("mock")
      ? Json.obj("action", action(d), "positionRatio", position(d))
      : parsedDecision(raw(snapshot, "final_decision", "final_decision"));
    JsonNode managerRaw = raw(snapshot, "manager", "investment_plan");
    ObjectNode managerFields = parsedDecision(managerRaw);
    if (mode.equals("mock") && managerRaw.isNull()) {
      JsonNode branch = r.path("managerDecision").path("branches").path(0);
      managerFields = Json.obj(
        "action",
        action(branch),
        "positionRatio",
        position(branch)
      );
    }
    return Json.obj(
      "analysisId",
      task.path("analysisId"),
      "reportVersion",
      1,
      "stockCode",
      task.path("stockCode"),
      "analysisDate",
      task.path("analysisDate"),
      "analysisMode",
      mode,
      "generatedAt",
      Json.now(),
      "stock",
      stock,
      "chartData",
      chart,
      "analysts",
      analysts,
      "routerWeights",
      weights,
      "managerDecision",
      Json.obj(
        "summary",
        text(r.path("managerDecision").get("summary")),
        "rawText",
        managerRaw,
        "action",
        managerFields.get("action"),
        "positionRatio",
        managerFields.get("positionRatio")
      ),
      "riskAssessment",
      Json.obj(
        "summary",
        text(r.path("riskAssessment").get("summary")),
        "rawText",
        raw(snapshot, "risk_manager", "risk_plan"),
        "keyRisks",
        strings(d.get("keyRisks"))
      ),
      "finalDecision",
      Json.obj(
        "action",
        finalFields.get("action"),
        "positionRatio",
        finalFields.get("positionRatio"),
        "confidence",
        confidence,
        "confidenceSource",
        mode.equals("mock")
          ? "MOCK"
          : confidence.isNull() ? "UNAVAILABLE" : "AGGREGATED_SELF_REPORTED",
        "riskScore",
        null,
        "holdingPeriod",
        null,
        "targetPrice",
        null,
        "stopLoss",
        null,
        "coreReason",
        text(d.get("coreReason")),
        "keyRisks",
        strings(d.get("keyRisks")),
        "rawText",
        raw(snapshot, "final_decision", "final_decision")
      ),
      "warnings",
      List.of(
        "置信度为模型自报或其平均值，不是预测胜率。",
        "原固定风险分数、持有期、历史权重及未可靠计算的价格已标记为null。"
      )
    );
  }

  public ObjectNode reflection(ObjectNode task, JsonNode raw) {
    JsonNode p = raw.path("postprocessing"), result = raw.path("result"), r =
      result.path("reflection");
    String state = Json.text(p, "status", "pending").toUpperCase();
    if (
      !Set.of(
        "PENDING",
        "RUNNING",
        "COMPLETED",
        "FAILED",
        "NOT_APPLICABLE",
        "UNKNOWN",
        "INTERRUPTED"
      ).contains(state)
    ) state = "UNKNOWN";
    if (
      Set.of("FAILED", "INTERRUPTED").contains(task.path("status").asText())
    ) state = "NOT_APPLICABLE";
    JsonNode content = null, env = null;
    if (state.equals("COMPLETED")) {
      ArrayNode roles = Json.arr(), adj = Json.arr();
      for (JsonNode role : r.path("roleReflections")) roles.add(
        Json.obj(
          "role",
          role.path("role").asText(),
          "content",
          role.path("content").asText()
        )
      );
      for (JsonNode a : r.path("weightAdjustments")) {
        String m = module(a.path("analystId").asText());
        if (MODULES.contains(m)) adj.add(
          Json.obj(
            "module",
            m,
            "currentWeight",
            numeric(a.get("currentWeight"), 0, 1),
            "suggestedWeight",
            numeric(a.get("suggestedWeight"), 0, 1),
            "reason",
            a.path("reason").asText()
          )
        );
      }
      content = Json.obj(
        "summary",
        r.path("summary").asText(),
        "fullText",
        r.path("fullText").asText(),
        "routerReflection",
        r.path("routerReflection").asText(),
        "roleReflections",
        roles,
        "weeklySummary",
        r.path("weeklySummary").asText(),
        "weightAdjustments",
        adj,
        "managerBlindSpots",
        strings(r.get("managerBlindSpots")),
        "riskSuggestions",
        strings(r.get("riskSuggestions")),
        "promptOptimizations",
        strings(r.get("promptOptimizations"))
      );
      if (
        result.path("environmentSimulation").isObject() &&
        !result.path("environmentSimulation").isEmpty()
      ) env = Json.obj(
        "outcomeDescription",
        text(result.path("environmentSimulation").get("actualOutcome")),
        "cash",
        null,
        "method",
        "LEGACY_SAME_DAY_CHANGE",
        "isForwardValidation",
        false
      );
    }
    return Json.obj(
      "analysisId",
      task.path("analysisId"),
      "status",
      state,
      "reason",
      state.equals("NOT_APPLICABLE")
        ? Json.text(p, "reason", "主任务未能执行事后反思")
        : null,
      "content",
      content,
      "environmentSimulation",
      env,
      "errorCode",
      state.equals("FAILED") ? "REFLECTION_FAILED" : null,
      "errorMessage",
      state.equals("FAILED") ? "后台反思失败，主报告仍可读取" : null,
      "updatedAt",
      Json.now()
    );
  }
}
