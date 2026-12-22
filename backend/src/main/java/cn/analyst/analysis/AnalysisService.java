package cn.analyst.analysis;

import cn.analyst.common.*;
import cn.analyst.data.*;
import cn.analyst.market.MarketMapper;
import cn.analyst.store.*;
import cn.analyst.worker.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Service
public class AnalysisService {

  private final ResourceStore store;
  private final WorkerClient worker;
  private final DataService data;
  private final MarketMapper market;
  private final InputGuard guard;
  private final ReportMapper mapper;
  private final ExecutorService streams;

  public AnalysisService(
    ResourceStore s,
    WorkerClient w,
    DataService d,
    MarketMapper market,
    InputGuard g,
    ReportMapper m,
    @org.springframework.beans.factory.annotation.Qualifier(
      "sseExecutor"
    ) ExecutorService e
  ) {
    store = s;
    worker = w;
    data = d;
    this.market = market;
    guard = g;
    mapper = m;
    streams = e;
  }

  public synchronized ObjectNode create(JsonNode body, String key) {
    Input.fields(body, "stockCode", "analysisDate", "dataSource");
    String code = Input.code(Input.required(body, "stockCode", 6)), date =
      Input.date(Input.required(body, "analysisDate", 10));
    if (body.has("dataSource")) Input.source(
      Input.required(body, "dataSource", 20),
      true
    );
    ObjectNode normalized = Json.obj("stockCode", code, "analysisDate", date);
    if (body.has("dataSource")) normalized.set(
      "dataSource",
      body.get("dataSource")
    );
    ResourceStore.Claim c = store.claim(
      "analysis",
      key,
      ResourceStore.digest(normalized)
    );
    store.checkReplay(c);
    if (c.replay()) return store.get("analysis", c.id());
    try {
      synchronized (guard.lock(code)) {
        guard.analyzable(code);
        if (
          store
            .list("analysis")
            .stream()
            .anyMatch(
              n ->
                n.path("stockCode").asText().equals(code) &&
                n.path("analysisDate").asText().equals(date) &&
                !Json.terminal(n.path("status").asText())
            )
        ) throw new ApiException(
          409,
          "ANALYSIS_ALREADY_RUNNING",
          "同股票同日期已有分析，请查看历史记录"
        );
        String source = body.has("dataSource")
          ? body.path("dataSource").asText()
          : worker.get("/api/config").path("dataSource").asText("local_file");
        String stockName;
        if ("mysql".equals(source)) {
          stockName = market.analysisName(code, date);
          if (stockName == null) throw new ApiException(
            422,
            "ANALYSIS_DATE_UNAVAILABLE",
            "MySQL 中没有该交易日的行情"
          );
        } else {
          ObjectNode ds = data.status(code);
          if (!ds.path("available").asBoolean()) throw new ApiException(
            422,
            "DATA_NOT_READY",
            "资料不完整，请先准备数据"
          );
          boolean available = false;
          for (JsonNode v : data.dates(code).path("dates")) if (
            v.asText().equals(date)
          ) available = true;
          if (!available) throw new ApiException(
            422,
            "ANALYSIS_DATE_UNAVAILABLE",
            "该日期不在可分析日期中"
          );
          stockName = ds.path("stockName").asText();
        }
        normalized.put("dataSource", source);
        ObjectNode task = initial(c.id(), code, stockName, date, source);
        store.put("analysis", c.id(), task);
        try {
          JsonNode response = worker.call(
            "POST",
            "/api/analyze/start",
            normalized
          );
          String external = Json.text(response, "taskId", "");
          if (external.isBlank()) throw new ApiException(
            502,
            "WORKER_RESPONSE_INVALID",
            "分析服务未返回任务ID"
          );
          task.put("_workerTaskId", external);
          task.put("status", "RUNNING");
        } catch (ApiException e) {
          task.put(
            "status",
            e instanceof WorkerClient.Failure f && f.upstreamStatus > 0
              ? "FAILED"
              : "UNKNOWN"
          );
          task.put("errorCode", e.code);
          task.put("errorMessage", e.getMessage());
          if (task.path("status").asText().equals("FAILED")) task.put(
            "reflectionStatus",
            "NOT_APPLICABLE"
          );
        }
        store.put("analysis", c.id(), task);
        event(task, "status_changed", null, null);
        return task;
      }
    } catch (ApiException e) {
      store.reject("analysis", key, e);
      throw e;
    }
  }

  private ObjectNode initial(
    String id,
    String code,
    String name,
    String date,
    String source
  ) {
    ArrayNode modules = Json.arr();
    for (String m : ReportMapper.MODULES) modules.add(
      Json.obj(
        "module",
        m,
        "status",
        "WAITING",
        "completedAt",
        null,
        "result",
        null
      )
    );
    return Json.obj(
      "analysisId",
      id,
      "stockCode",
      code,
      "stockName",
      name,
      "analysisDate",
      date,
      "dataSource",
      source,
      "analysisMode",
      "unknown",
      "status",
      "SUBMITTING",
      "progress",
      0,
      "currentNode",
      "init",
      "currentStep",
      0,
      "modules",
      modules,
      "reflectionStatus",
      "PENDING",
      "resultAvailable",
      false,
      "errorCode",
      null,
      "errorMessage",
      null,
      "createdAt",
      Json.now(),
      "updatedAt",
      Json.now()
    );
  }

  public synchronized String adopt(String external) {
    Input.uuid(external);
    if (store.find("analysis", external) != null) return external;
    for (ObjectNode n : store.list("analysis")) if (
      n.path("_workerTaskId").asText().equals(external)
    ) return n.path("analysisId").asText();
    JsonNode raw = worker.get("/internal/tasks/" + external);
    String code = Input.code(raw.path("stockCode").asText());
    String id = Json.id();
    ObjectNode n = initial(
      id,
      code,
      code,
      raw.path("analysisDate").asText(),
      raw.path("dataSource").asText("local_file")
    );
    n.put("_workerTaskId", external);
    n.put("status", "RUNNING");
    store.put("analysis", id, n);
    return id;
  }

  public ObjectNode get(String id) {
    ObjectNode n = store.get("analysis", id);
    sync(id);
    return store.get("analysis", id);
  }

  public ObjectNode report(String id) {
    ObjectNode n = get(id);
    if (!n.path("resultAvailable").asBoolean()) {
      String code =
        switch (n.path("status").asText()) {
          case "FAILED" -> "ANALYSIS_FAILED";
          case "INTERRUPTED" -> "ANALYSIS_INTERRUPTED";
          case "UNKNOWN" -> "ANALYSIS_SUBMISSION_UNKNOWN";
          default -> "ANALYSIS_NOT_READY";
        };
      throw new ApiException(409, code, "报告尚不可读取，请查看任务状态");
    }
    return store.get("report", id);
  }

  public ObjectNode reflection(String id) {
    ObjectNode n = get(id), r = store.find("reflection", id);
    return r != null
      ? r
      : Json.obj(
        "analysisId",
        id,
        "status",
        n.path("reflectionStatus"),
        "reason",
        null,
        "content",
        null,
        "environmentSimulation",
        null,
        "errorCode",
        null,
        "errorMessage",
        null,
        "updatedAt",
        n.path("updatedAt")
      );
  }

  public ObjectNode list(
    String keyword,
    String status,
    String mode,
    String from,
    String to,
    int page,
    int size
  ) {
    Input.page(page, size);
    Input.range(from, to);
    if (
      status != null &&
      !Set.of(
        "SUBMITTING",
        "RUNNING",
        "COMPLETED",
        "FAILED",
        "UNKNOWN",
        "INTERRUPTED"
      ).contains(status)
    ) throw ApiException.invalid("不支持的任务状态");
    if (
      mode != null && !Set.of("unknown", "mock", "model").contains(mode)
    ) throw ApiException.invalid("不支持的分析模式");
    List<ObjectNode> all = store
      .list("analysis")
      .stream()
      .filter(
        n ->
          keyword == null ||
          (n.path("stockCode").asText() +
            n.path("stockName").asText()).contains(keyword)
      )
      .filter(n -> status == null || n.path("status").asText().equals(status))
      .filter(n -> mode == null || n.path("analysisMode").asText().equals(mode))
      .filter(
        n ->
          from == null || n.path("analysisDate").asText().compareTo(from) >= 0
      )
      .filter(
        n -> to == null || n.path("analysisDate").asText().compareTo(to) <= 0
      )
      .sorted(
        Comparator.comparing((ObjectNode n) -> n.path("createdAt").asText())
          .reversed()
          .thenComparing(n -> n.path("analysisId").asText())
      )
      .toList();
    return Json.page(all, page, size);
  }

  @Scheduled(fixedDelayString = "${worker.sync-delay-ms:1500}")
  public void syncAll() {
    for (ObjectNode n : store.list("analysis")) if (
      !Json.terminal(n.path("status").asText()) ||
      !Json.terminal(n.path("reflectionStatus").asText())
    ) try {
      sync(n.path("analysisId").asText());
    } catch (Exception ignored) {}
  }

  public synchronized void sync(String id) {
    ObjectNode task = store.find("analysis", id);
    if (
      task == null ||
      !task.hasNonNull("_workerTaskId") ||
      (Json.terminal(task.path("status").asText()) &&
        Json.terminal(task.path("reflectionStatus").asText()))
    ) return;
    JsonNode raw;
    try {
      raw = worker.get(
        "/internal/tasks/" + task.path("_workerTaskId").asText()
      );
    } catch (WorkerClient.Failure e) {
      if (e.upstreamStatus == 404) {
        boolean complete = task.path("resultAvailable").asBoolean();
        task.put("status", complete ? "COMPLETED" : "INTERRUPTED");
        task.put(
          "reflectionStatus",
          complete ? "INTERRUPTED" : "NOT_APPLICABLE"
        );
        if (!complete) {
          task.put("errorCode", "ANALYSIS_INTERRUPTED");
          task.put("errorMessage", "Python重启或任务已丢失，不能自动恢复");
        }
        task.put("updatedAt", Json.now());
        ObjectNode reflection = Json.obj(
          "analysisId",
          id,
          "status",
          task.get("reflectionStatus"),
          "reason",
          complete ? "WORKER_TASK_LOST" : "MAIN_ANALYSIS_INTERRUPTED",
          "content",
          null,
          "environmentSimulation",
          null,
          "errorCode",
          complete ? "REFLECTION_INTERRUPTED" : null,
          "errorMessage",
          complete ? "后台反思执行已丢失，已保存主报告仍可阅读" : null,
          "updatedAt",
          Json.now()
        );
        store.atomic(() -> {
          store.put("analysis", id, task);
          store.put("reflection", id, reflection);
          if (!complete) event(task, "interrupted", null, null);
        });
      }
      return;
    }
    String prior = task.path("status").asText();
    int before = task.path("progress").asInt(-1);
    boolean hadResult = task.path("resultAvailable").asBoolean();
    ArrayNode snapshots = (ArrayNode) task.get("modules");
    for (JsonNode m : snapshots) {
      String name = m.path("module").asText();
      JsonNode r = raw.path("modules").path(name);
      if (
        r.path("status").asText().equals("completed") &&
        !m.path("status").asText().equals("COMPLETED")
      ) {
        ObjectNode module = (ObjectNode) m;
        module.put("status", "COMPLETED");
        module.put(
          "completedAt",
          r.path("completedAt").isNumber()
            ? Instant.ofEpochMilli(
              (long) (r.path("completedAt").asDouble() * 1000)
            ).toString()
            : Json.now()
        );
        JsonNode clean = cleanModule(r.path("result"));
        module.set("result", clean);
        event(task, "module_completed", name, clean);
      }
    }
    if (raw.has("progress")) task.set("progress", raw.get("progress"));
    task.set("currentNode", raw.path("currentNode"));
    task.set("currentStep", raw.path("currentStep"));
    String state = raw.path("status").asText().toUpperCase();
    if (!Set.of("RUNNING", "COMPLETED", "FAILED").contains(state)) state =
      "UNKNOWN";
    ObjectNode report = null;
    if (state.equals("COMPLETED") && !hadResult) {
      try {
        report = mapper.report(task, raw);
        task.put("analysisMode", report.path("analysisMode").asText());
        task.put("resultAvailable", true);
      } catch (ApiException e) {
        state = "UNKNOWN";
        task.put("errorCode", e.code);
        task.put("errorMessage", e.getMessage());
      }
    }
    task.put("status", state);
    if (state.equals("FAILED")) {
      task.put("errorCode", "ANALYSIS_FAILED");
      task.put("errorMessage", "分析执行失败，请检查模型、资料和配置");
    }
    ObjectNode refl = mapper.reflection(task, raw);
    task.set("reflectionStatus", refl.get("status"));
    task.put("updatedAt", Json.now());
    ObjectNode finalReport = report;
    store.atomic(() -> {
      if (finalReport != null) store.put("report", id, finalReport);
      store.put("reflection", id, refl);
      store.put("analysis", id, task);
      String s = task.path("status").asText();
      if (s.equals("COMPLETED") && !hadResult) event(
        task,
        "completed",
        null,
        null
      );
      else if (s.equals("FAILED") && !prior.equals(s)) event(
        task,
        "failed",
        null,
        null
      );
      else if (
        !prior.equals(s) || before != task.path("progress").asInt(-1)
      ) event(task, "status_changed", null, null);
    });
  }

  private JsonNode cleanModule(JsonNode raw) {
    ObjectNode n = Json.M.createObjectNode();
    Set<String> keys = Set.of(
      "market_report",
      "news_report",
      "fundamentals_report",
      "industry_report",
      "momentum_report",
      "router",
      "investment_plan",
      "risk_plan",
      "final_decision"
    );
    raw
      .fields()
      .forEachRemaining(e -> {
        if (keys.contains(e.getKey()) && e.getValue().isTextual()) n.set(
          e.getKey(),
          e.getValue()
        );
      });
    return n;
  }

  private void event(
    ObjectNode task,
    String type,
    String module,
    JsonNode result
  ) {
    store.event(
      task.path("analysisId").asText(),
      Json.obj(
        "analysisId",
        task.path("analysisId"),
        "eventType",
        type,
        "occurredAt",
        Json.now(),
        "status",
        task.path("status"),
        "progress",
        task.get("progress"),
        "module",
        module,
        "moduleResult",
        result,
        "errorCode",
        task.get("errorCode"),
        "message",
        task.get("errorMessage")
      )
    );
  }

  public void archive(String id) {
    Input.uuid(id);
    if (store.find("analysis", id) == null) throw new ApiException(
      404,
      "RESOURCE_NOT_FOUND",
      "分析不存在"
    );
    if (store.isArchived(id)) return;
    ObjectNode n = get(id);
    if (
      !Json.terminal(n.path("status").asText()) ||
      !Json.terminal(n.path("reflectionStatus").asText())
    ) throw new ApiException(
      409,
      "RESOURCE_BUSY",
      "运行中的分析或反思不能删除"
    );
    store.archive("analysis", id);
  }

  public SseEmitter stream(String id, String last, String after) {
    get(id);
    long cursor;
    try {
      String value = last != null ? last : after == null ? "0" : after;
      if (!value.matches("[0-9]+")) throw new IllegalArgumentException();
      cursor = Long.parseLong(value);
      if (cursor > store.lastEvent(id)) throw new IllegalArgumentException();
    } catch (Exception e) {
      throw new ApiException(400, "INVALID_EVENT_CURSOR", "事件游标无效");
    }
    SseEmitter emitter = new SseEmitter(0L);
    try {
      streams.submit(() -> {
        long position = cursor, lastBeat = System.currentTimeMillis();
        try {
          while (true) {
            // A terminal snapshot precedes the tail read, so its committed event cannot be skipped.
            ObjectNode current = store.find("analysis", id);
            for (JsonNode event : store.events(id, position)) {
              emitter.send(
                SseEmitter.event()
                  .id(event.path("eventId").asText())
                  .name(event.path("eventType").asText())
                  .data(event)
              );
              position = event.path("eventId").asLong();
            }
            if (
              current == null || Json.terminal(current.path("status").asText())
            ) break;
            if (System.currentTimeMillis() - lastBeat > 15000) {
              emitter.send(SseEmitter.event().comment("heartbeat"));
              lastBeat = System.currentTimeMillis();
            }
            Thread.sleep(500);
          }
          emitter.complete();
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          emitter.complete();
        } catch (Exception e) {
          emitter.completeWithError(e);
        }
      });
    } catch (RejectedExecutionException e) {
      throw new ApiException(
        503,
        "STREAM_LIMIT",
        "事件连接过多，请关闭多余页面后重试"
      );
    }
    return emitter;
  }
}
