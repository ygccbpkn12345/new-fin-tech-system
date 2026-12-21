package cn.analyst.data;

import cn.analyst.common.*;
import cn.analyst.store.*;
import cn.analyst.worker.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DataService {

  private final WorkerClient worker;
  private final ResourceStore store;
  private final InputGuard guard;
  private final ExecutorService executor;

  public DataService(
    WorkerClient w,
    ResourceStore s,
    InputGuard g,
    ExecutorService e
  ) {
    worker = w;
    store = s;
    guard = g;
    executor = e;
  }

  public ObjectNode normalize(JsonNode r) {
    ObjectNode n = Json.obj(
      "stockCode",
      r.path("code").asText(),
      "stockName",
      r.path("name").asText()
    );
    for (String k : List.of(
      "hasTechnicalData",
      "hasNewsData",
      "hasFundamentalData",
      "hasResultData",
      "hasTrainMemory",
      "hasTestMemory",
      "available",
      "recommended"
    )) n.put(k, r.path(k).asBoolean());
    n.set(
      "missing",
      r.path("missing").isArray() ? r.get("missing") : Json.arr()
    );
    n.put("message", r.path("message").asText());
    return n;
  }

  public ObjectNode stocks(
    String keyword,
    Boolean available,
    int page,
    int size
  ) {
    Input.page(page, size);
    List<JsonNode> out = new ArrayList<>();
    for (JsonNode r : worker.get("/api/symbols")) {
      if (!r.path("code").asText().matches("[0-9]{6}")) continue;
      ObjectNode n = normalize(r);
      if (
        keyword != null &&
        !((n.path("stockCode").asText() +
            n.path("stockName").asText()).contains(keyword))
      ) continue;
      if (
        available != null && available != n.path("available").asBoolean()
      ) continue;
      out.add(n);
    }
    out.sort(
      Comparator.comparing((JsonNode n) -> !n.path("recommended").asBoolean()
      ).thenComparing(n -> n.path("stockCode").asText())
    );
    return Json.page(out, page, size);
  }

  public ObjectNode status(String code) {
    return normalize(
      worker.get("/api/symbols/" + Input.code(code) + "/data-status")
    );
  }

  public ObjectNode dates(String code) {
    Input.code(code);
    try {
      JsonNode r = worker.get("/api/symbols/" + code + "/available-dates");
      return Json.obj(
        "stockCode",
        code,
        "stockName",
        r.path("name").asText(code),
        "dates",
        r.path("dates"),
        "count",
        r.path("count").asInt()
      );
    } catch (WorkerClient.Failure e) {
      if (e.upstreamStatus == 404) throw new ApiException(
        422,
        "DATA_NOT_READY",
        "缺少技术数据或结果数据"
      );
      throw e;
    }
  }

  public synchronized ObjectNode fetch(JsonNode body, String key) {
    Input.fields(body, "stockCode", "startDate", "endDate", "dataSource");
    String code = Input.code(Input.required(body, "stockCode", 6)), from =
      Input.date(Input.required(body, "startDate", 10)), to = Input.date(
      Input.required(body, "endDate", 10)
    );
    Input.range(from, to);
    if (
      LocalDate.parse(to).isAfter(LocalDate.now(ZoneId.of("Asia/Shanghai")))
    ) throw ApiException.invalid("结束日期不能在未来");
    String source = Input.source(
      Json.text(body, "dataSource", "baostock"),
      false
    );
    ObjectNode normalized = Json.obj(
      "stockCode",
      code,
      "startDate",
      from,
      "endDate",
      to,
      "dataSource",
      source
    );
    ResourceStore.Claim c = store.claim(
      "fetch",
      key,
      ResourceStore.digest(normalized)
    );
    store.checkReplay(c);
    if (c.replay()) return store.get("fetch", c.id());
    try {
      synchronized (guard.lock(code)) {
        guard.writable(code);
        ObjectNode n = Json.obj(
          "jobId",
          c.id(),
          "stockCode",
          code,
          "dataSource",
          source,
          "startDate",
          from,
          "endDate",
          to,
          "status",
          "RUNNING",
          "result",
          null,
          "errorCode",
          null,
          "errorMessage",
          null,
          "createdAt",
          Json.now(),
          "updatedAt",
          Json.now()
        );
        store.put("fetch", c.id(), n);
        executor.submit(() -> executeFetch(c.id(), normalized));
        return n;
      }
    } catch (ApiException e) {
      store.reject("fetch", key, e);
      throw e;
    }
  }

  private void executeFetch(String id, ObjectNode request) {
    ObjectNode n = store.find("fetch", id);
    try {
      JsonNode raw = worker.call("POST", "/api/data/fetch", request);
      String state = raw.path("status").asText();
      ObjectNode modules = Json.M.createObjectNode();
      raw
        .path("modules")
        .fields()
        .forEachRemaining(e ->
          modules.set(
            e.getKey(),
            Json.obj(
              "status",
              "ok".equals(e.getValue().path("status").asText())
                ? "OK"
                : "FAILED",
              "count",
              e.getValue().has("count") ? e.getValue().get("count") : null,
              "message",
              Json.text(e.getValue(), "message", null)
            )
          )
        );
      n.put(
        "status",
        state.equals("ok")
          ? "SUCCEEDED"
          : state.equals("partial") ? "PARTIAL" : "FAILED"
      );
      if (!state.equals("error")) n.set(
        "result",
        Json.obj(
          "stockCode",
          request.path("stockCode"),
          "startDate",
          request.path("startDate"),
          "endDate",
          request.path("endDate"),
          "latestDate",
          raw.get("latestDate"),
          "marketRowCount",
          raw.path("count").asInt(),
          "modules",
          modules,
          "failedModules",
          raw.path("failedModules"),
          "dataStatus",
          normalize(raw.path("dataStatus")),
          "message",
          raw.path("message").asText()
        )
      );
      else {
        n.put("errorCode", "DATA_FETCH_FAILED");
        n.put("errorMessage", "资料抓取失败，请检查数据源与设置");
      }
    } catch (ApiException e) {
      n.put(
        "status",
        e instanceof WorkerClient.Failure f && f.upstreamStatus == 0
          ? "UNKNOWN"
          : "FAILED"
      );
      n.put("errorCode", e.code);
      n.put("errorMessage", e.getMessage());
    } finally {
      n.put("updatedAt", Json.now());
      store.put("fetch", id, n);
    }
  }

  public ObjectNode job(String id) {
    return store.get("fetch", id);
  }

  private void dataType(String type) {
    if (
      type != null &&
      !Set.of(
        "technical_indicators",
        "news",
        "result",
        "fundamentals_balance",
        "fundamentals_income",
        "fundamentals_cashflow"
      ).contains(type)
    ) throw ApiException.invalid("不支持的数据类型");
  }

  public JsonNode datasets(String code, String type, int page, int size) {
    Input.page(page, size);
    if (code != null) Input.code(code);
    dataType(type);
    return worker.get(
      "/api/data/datasets?page=" +
      page +
      "&size=" +
      size +
      (code == null ? "" : "&stockCode=" + code) +
      (type == null ? "" : "&dataType=" + type)
    );
  }

  public JsonNode rows(
    String code,
    String type,
    String from,
    String to,
    int page,
    int size
  ) {
    Input.code(code);
    dataType(type);
    Input.page(page, size);
    Input.range(from, to);
    return worker.get(
      "/api/data/datasets/" +
      code +
      "/" +
      type +
      "/rows?page=" +
      page +
      "&size=" +
      size +
      (from == null ? "" : "&dateFrom=" + from) +
      (to == null ? "" : "&dateTo=" + to)
    );
  }

  public ObjectNode jobs(String code, String status, int page, int size) {
    Input.page(page, size);
    if (code != null) Input.code(code);
    if (
      status != null &&
      !Set.of(
        "SUBMITTING",
        "RUNNING",
        "SUCCEEDED",
        "PARTIAL",
        "FAILED",
        "UNKNOWN"
      ).contains(status)
    ) throw ApiException.invalid("抓取状态无效");
    List<JsonNode> jobs = new ArrayList<>();
    for (ObjectNode job : store.list("fetch")) {
      if (
        code != null && !code.equals(job.path("stockCode").asText())
      ) continue;
      if (
        status != null && !status.equals(job.path("status").asText())
      ) continue;
      jobs.add(job);
    }
    jobs.sort(
      Comparator.comparing((JsonNode n) -> n.path("createdAt").asText())
        .reversed()
        .thenComparing(n -> n.path("jobId").asText())
    );
    return Json.page(jobs, page, size);
  }

  public synchronized ObjectNode upload(
    String code,
    String type,
    MultipartFile file,
    String key
  ) {
    Input.code(code);
    if (
      !Set.of(
        "technical_indicators",
        "news",
        "result",
        "fundamentals_balance",
        "fundamentals_income",
        "fundamentals_cashflow",
        "train_memory_zip",
        "test_memory_zip"
      ).contains(type)
    ) throw ApiException.invalid("不支持的数据类型");
    if (file.isEmpty()) throw ApiException.invalid("文件为空");
    if (file.getSize() > 20 * 1024 * 1024) throw new ApiException(
      413,
      "UPLOAD_TOO_LARGE",
      "文件超过20MiB"
    );
    String filename = Optional.ofNullable(file.getOriginalFilename()).orElse(
      "upload.csv"
    );
    String safe = filename.replace('\\', '/');
    safe = safe.substring(safe.lastIndexOf('/') + 1);
    String suffix = type.endsWith("_zip") ? ".zip" : ".csv";
    if (!safe.toLowerCase().endsWith(suffix)) throw new ApiException(
      415,
      "UNSUPPORTED_FILE_TYPE",
      "文件后缀与资料类型不符"
    );
    try {
      byte[] bytes = file.getBytes();
      String hash = ResourceStore.digest(
        Base64.getEncoder().encodeToString(bytes)
      );
      ResourceStore.Claim c = store.claim(
        "upload",
        key,
        ResourceStore.digest(
          Json.obj("code", code, "type", type, "name", safe, "hash", hash)
        )
      );
      store.checkReplay(c);
      if (c.replay()) {
        if (c.response() != null) return (ObjectNode) c.response();
        throw new ApiException(
          409,
          "UPLOAD_SUBMISSION_UNKNOWN",
          "上传结果不确定，请先检查资料状态"
        );
      }
      synchronized (guard.lock(code)) {
        try {
          guard.writable(code);
          JsonNode r = worker.upload(code, type, safe, bytes);
          ObjectNode result = Json.obj(
            "uploadId",
            c.id(),
            "stockCode",
            code,
            "dataType",
            type,
            "fileName",
            safe,
            "sizeBytes",
            bytes.length,
            "uploadedAt",
            Json.now(),
            "dataStatus",
            normalize(r.path("dataStatus"))
          );
          store.receipt("upload", key, result, "COMPLETED");
          return result;
        } catch (ApiException e) {
          if (
            e instanceof WorkerClient.Failure f && f.upstreamStatus == 0
          ) store.receipt("upload", key, null, "UNKNOWN");
          else store.reject("upload", key, e);
          throw e;
        }
      }
    } catch (java.io.IOException e) {
      throw ApiException.invalid("无法读取上传文件");
    }
  }
}
