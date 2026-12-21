package cn.analyst;

import cn.analyst.analysis.*;
import cn.analyst.chat.*;
import cn.analyst.common.*;
import cn.analyst.config.*;
import cn.analyst.data.*;
import cn.analyst.store.*;
import cn.analyst.worker.*;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletResponse;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
public class ApiController {

  private final ResourceStore store;
  private final WorkerClient worker;
  private final DataService data;
  private final AnalysisService analysis;
  private final ChatService chat;
  private final SettingsService settings;

  public ApiController(
    ResourceStore s,
    WorkerClient w,
    DataService d,
    AnalysisService a,
    ChatService c,
    SettingsService cfg
  ) {
    store = s;
    worker = w;
    data = d;
    analysis = a;
    chat = c;
    settings = cfg;
  }

  @GetMapping("/health")
  public JsonNode health() {
    boolean db = store.ping(), py = worker.available();
    return Json.obj(
      "status",
      db && py ? "UP" : "DEGRADED",
      "service",
      "analyst-api",
      "version",
      "1.0.0",
      "dependencies",
      List.of(
        Json.obj(
          "name",
          "database",
          "status",
          db ? "UP" : "DOWN",
          "message",
          db ? null : "数据库暂时不可用"
        ),
        Json.obj(
          "name",
          "analysisWorker",
          "status",
          py ? "UP" : "DOWN",
          "message",
          py ? null : "Python分析服务暂时不可用"
        )
      )
    );
  }

  @GetMapping("/stocks")
  public JsonNode stocks(
    @RequestParam(required = false) String keyword,
    @RequestParam(required = false) Boolean available,
    @RequestParam(defaultValue = "1") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    return data.stocks(keyword, available, page, size);
  }

  @GetMapping("/stocks/{stockCode}/data-status")
  public JsonNode dataStatus(@PathVariable String stockCode) {
    return data.status(stockCode);
  }

  @GetMapping("/stocks/{stockCode}/available-dates")
  public JsonNode dates(@PathVariable String stockCode) {
    return data.dates(stockCode);
  }

  @PostMapping("/data/uploads")
  @ResponseStatus(HttpStatus.CREATED)
  public JsonNode upload(
    @RequestParam String stockCode,
    @RequestParam String dataType,
    @RequestParam MultipartFile file,
    @RequestHeader(value = "Idempotency-Key", required = false) String key
  ) {
    return data.upload(stockCode, dataType, file, key);
  }

  @PostMapping("/data/fetch-jobs")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public JsonNode fetch(
    @RequestBody JsonNode body,
    @RequestHeader(value = "Idempotency-Key", required = false) String key
  ) {
    return data.fetch(body, key);
  }

  @GetMapping("/data/fetch-jobs/{jobId}")
  public JsonNode fetchJob(@PathVariable String jobId) {
    return data.job(jobId);
  }

  @GetMapping("/data/fetch-jobs")
  public JsonNode fetchJobs(
    @RequestParam(required = false) String stockCode,
    @RequestParam(required = false) String status,
    @RequestParam(defaultValue = "1") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    return data.jobs(stockCode, status, page, size);
  }

  @GetMapping("/data/datasets")
  public JsonNode datasets(
    @RequestParam(required = false) String stockCode,
    @RequestParam(required = false) String dataType,
    @RequestParam(defaultValue = "1") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    return data.datasets(stockCode, dataType, page, size);
  }

  @GetMapping("/data/datasets/{stockCode}/{dataType}/rows")
  public JsonNode dataRows(
    @PathVariable String stockCode,
    @PathVariable String dataType,
    @RequestParam(required = false) String dateFrom,
    @RequestParam(required = false) String dateTo,
    @RequestParam(defaultValue = "1") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    return data.rows(stockCode, dataType, dateFrom, dateTo, page, size);
  }

  @PostMapping("/analyses")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public JsonNode create(
    @RequestBody JsonNode body,
    @RequestHeader(value = "Idempotency-Key", required = false) String key
  ) {
    return analysis.create(body, key);
  }

  @GetMapping("/analyses")
  public JsonNode history(
    @RequestParam(required = false) String keyword,
    @RequestParam(required = false) String status,
    @RequestParam(required = false) String analysisMode,
    @RequestParam(required = false) String dateFrom,
    @RequestParam(required = false) String dateTo,
    @RequestParam(defaultValue = "1") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    return analysis.list(
      keyword,
      status,
      analysisMode,
      dateFrom,
      dateTo,
      page,
      size
    );
  }

  @GetMapping("/analyses/{analysisId}")
  public JsonNode task(@PathVariable String analysisId) {
    return analysis.get(analysisId);
  }

  @GetMapping("/analyses/{analysisId}/result")
  public JsonNode result(@PathVariable String analysisId) {
    return analysis.report(analysisId);
  }

  @GetMapping("/analyses/{analysisId}/reflection")
  public JsonNode reflection(@PathVariable String analysisId) {
    return analysis.reflection(analysisId);
  }

  @GetMapping(
    value = "/analyses/{analysisId}/events",
    produces = "text/event-stream"
  )
  public SseEmitter events(
    @PathVariable String analysisId,
    @RequestHeader(value = "Last-Event-ID", required = false) String cursor,
    @RequestParam(required = false) String afterEventId,
    HttpServletResponse response
  ) {
    SseEmitter emitter = analysis.stream(analysisId, cursor, afterEventId);
    response.setHeader("Cache-Control", "no-cache");
    response.setHeader("X-Accel-Buffering", "no");
    return emitter;
  }

  @DeleteMapping("/analyses/{analysisId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void archiveAnalysis(@PathVariable String analysisId) {
    analysis.archive(analysisId);
  }

  @PostMapping("/conversations")
  @ResponseStatus(HttpStatus.CREATED)
  public JsonNode newConversation(@RequestBody JsonNode body) {
    return chat.create(body);
  }

  @GetMapping("/conversations")
  public JsonNode conversations(
    @RequestParam(defaultValue = "1") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    return chat.list(page, size);
  }

  @GetMapping("/conversations/{conversationId}")
  public JsonNode conversation(@PathVariable String conversationId) {
    return chat.get(conversationId);
  }

  @PatchMapping("/conversations/{conversationId}")
  public JsonNode title(
    @PathVariable String conversationId,
    @RequestBody JsonNode body
  ) {
    return chat.rename(conversationId, body);
  }

  @DeleteMapping("/conversations/{conversationId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void archiveConversation(@PathVariable String conversationId) {
    chat.archive(conversationId);
  }

  @GetMapping("/conversations/{conversationId}/messages")
  public JsonNode messages(
    @PathVariable String conversationId,
    @RequestParam(defaultValue = "1") int page,
    @RequestParam(defaultValue = "20") int size
  ) {
    return chat.messages(conversationId, page, size);
  }

  @PostMapping("/conversations/{conversationId}/messages")
  public JsonNode send(
    @PathVariable String conversationId,
    @RequestBody JsonNode body
  ) {
    return chat.send(conversationId, body);
  }

  @GetMapping("/algorithms")
  public JsonNode algorithms() {
    return settings.algorithms();
  }

  @GetMapping("/algorithms/local-tools")
  public JsonNode localTools() {
    return settings.localTools();
  }

  @GetMapping("/algorithms/{name}")
  public JsonNode algorithm(@PathVariable String name) {
    return settings.algorithm(name);
  }

  @PostMapping("/algorithms")
  @ResponseStatus(HttpStatus.CREATED)
  public JsonNode newAlgorithm(@RequestBody JsonNode body) {
    return settings.save(null, body);
  }

  @PutMapping("/algorithms/{name}")
  public JsonNode updateAlgorithm(
    @PathVariable String name,
    @RequestBody JsonNode body
  ) {
    return settings.save(name, body);
  }

  @DeleteMapping("/algorithms/{name}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteAlgorithm(@PathVariable String name) {
    settings.delete(name);
  }

  @GetMapping("/settings")
  public JsonNode getSettings() {
    return settings.get();
  }

  @PatchMapping("/settings")
  public JsonNode patchSettings(@RequestBody JsonNode body) {
    return settings.patch(body);
  }
}
