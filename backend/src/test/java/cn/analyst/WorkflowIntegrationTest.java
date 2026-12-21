package cn.analyst;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import cn.analyst.common.Json;
import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:workflow;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "worker.sync-delay-ms=600000",
  }
)
@AutoConfigureMockMvc
@org.springframework.test.context.ActiveProfiles("h2")
class WorkflowIntegrationTest {

  static final HttpServer worker;
  static final AtomicInteger starts = new AtomicInteger();
  static final Map<String, JsonNode> tasks =
    new java.util.concurrent.ConcurrentHashMap<>();
  static volatile java.util.concurrent.CountDownLatch probeEntered, probeRelease;

  static {
    try {
      worker = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      worker.createContext("/", WorkflowIntegrationTest::respond);
      worker.start();
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    r.add(
      "worker.base-url",
      () -> "http://127.0.0.1:" + worker.getAddress().getPort()
    );
  }

  @Autowired
  MockMvc mvc;

  @Autowired
  org.springframework.jdbc.core.JdbcTemplate jdbc;

  @BeforeEach
  void isolate() {
    jdbc.update("DELETE FROM analysis_event");
    jdbc.update("DELETE FROM request_key");
    jdbc.update("DELETE FROM app_resource");
    tasks.clear();
  }

  static void respond(HttpExchange x) throws java.io.IOException {
    String p = x.getRequestURI().getPath();
    JsonNode out;
    int status = 200;
    JsonNode ds = Json.obj(
      "code",
      "000063",
      "name",
      "中兴通讯",
      "hasTechnicalData",
      true,
      "hasNewsData",
      true,
      "hasFundamentalData",
      true,
      "hasResultData",
      true,
      "hasTrainMemory",
      false,
      "hasTestMemory",
      false,
      "available",
      true,
      "recommended",
      true,
      "missing",
      List.of(),
      "message",
      "ready"
    );
    if (p.equals("/internal/health")) out = Json.obj(
      "instanceId",
      "worker-test",
      "analysisMode",
      "mock"
    );
    else if (p.startsWith("/internal/conversations/")) {
      if (probeEntered != null) {
        probeEntered.countDown();
        try {
          probeRelease.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
      out = Json.obj(
        "instanceId",
        "worker-test",
        "pendingTool",
        null,
        "awaitingConfirmation",
        false
      );
    } else if (p.equals("/api/symbols")) out = Json.M.valueToTree(List.of(ds));
    else if (p.endsWith("/data-status")) out = ds;
    else if (p.endsWith("/available-dates")) out = Json.obj(
      "code",
      "000063",
      "name",
      "中兴通讯",
      "dates",
      List.of("2025-11-28"),
      "count",
      1
    );
    else if (p.equals("/api/analyze/start")) {
      starts.incrementAndGet();
      String id = UUID.randomUUID().toString();
      JsonNode body = Json.parse(
        new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
      );
      tasks.put(
        id,
        Json.obj(
          "taskId",
          id,
          "stockCode",
          body.path("stockCode").asText(),
          "analysisDate",
          body.path("analysisDate").asText(),
          "status",
          "completed",
          "progress",
          100,
          "currentStep",
          9,
          "currentNode",
          "final_decision",
          "modules",
          Json.obj(),
          "postprocessing",
          Json.obj("status", "not_applicable"),
          "result",
          Json.obj(
            "analysisMode",
            "mock",
            "stock",
            Json.obj("name", "中兴通讯"),
            "analysts",
            List.of(),
            "routerWeights",
            List.of(),
            "chartData",
            List.of(),
            "managerDecision",
            Json.obj(),
            "riskAssessment",
            Json.obj(),
            "finalDecision",
            Json.obj(
              "action",
              "观望",
              "position",
              "0%",
              "confidence",
              0.5,
              "riskScore",
              40,
              "holdingPeriod",
              "1-3个月"
            )
          )
        )
      );
      out = Json.obj("taskId", id, "status", "running", "message", "started");
    } else if (p.startsWith("/internal/tasks/")) {
      out = tasks.get(p.substring(p.lastIndexOf('/') + 1));
      if (out == null) {
        status = 404;
        out = Json.obj("detail", "missing");
      }
    } else if (p.equals("/api/config")) out = Json.obj(
      "dataSource",
      "local_file",
      "baseUrl",
      "https://api.deepseek.com",
      "quickThinkLlm",
      "deepseek-chat",
      "deepThinkLlm",
      "deepseek-reasoner",
      "timeout",
      120,
      "maxRetries",
      3,
      "dataDir",
      "./data",
      "dataCache",
      "./data_cache",
      "resultDir",
      "./result",
      "crawlUrl",
      "https://finance.eastmoney.com/",
      "apiKeyConfigured",
      false,
      "maskedApiKey",
      null,
      "tushareTokenConfigured",
      false,
      "maskedTushareToken",
      null
    );
    else {
      status = 404;
      out = Json.obj("detail", "missing");
    }
    byte[] bytes = out.toString().getBytes(StandardCharsets.UTF_8);
    x.getResponseHeaders().set("Content-Type", "application/json");
    x.sendResponseHeaders(status, bytes.length);
    x.getResponseBody().write(bytes);
    x.close();
  }

  JsonNode body(org.springframework.test.web.servlet.MvcResult r)
    throws Exception {
    return Json.parse(
      r.getResponse().getContentAsString(StandardCharsets.UTF_8)
    ).get("data");
  }

  @Test
  void repeatedAnalysisReturnsSameResourceWithoutSecondSubmission()
    throws Exception {
    String key = UUID.randomUUID().toString(), request =
      "{\"stockCode\":\"000063\",\"analysisDate\":\"2025-11-28\"}";
    int before = starts.get();
    JsonNode first = body(
      mvc
        .perform(
          post("/api/v1/analyses")
            .header("Idempotency-Key", key)
            .contentType("application/json")
            .content(request)
        )
        .andExpect(status().isAccepted())
        .andReturn()
    );
    JsonNode second = body(
      mvc
        .perform(
          post("/api/v1/analyses")
            .header("Idempotency-Key", key)
            .contentType("application/json")
            .content(request)
        )
        .andExpect(status().isAccepted())
        .andReturn()
    );
    assertEquals(first.path("analysisId"), second.path("analysisId"));
    assertEquals(before + 1, starts.get());
    mvc
      .perform(
        post("/api/v1/analyses")
          .header("Idempotency-Key", key)
          .contentType("application/json")
          .content("{\"stockCode\":\"000063\",\"analysisDate\":\"2025-11-27\"}")
      )
      .andExpect(status().isConflict());
  }

  @Test
  void stocksExposePreparedDataNotInventedMarketResults() throws Exception {
    mvc
      .perform(get("/api/v1/stocks").param("keyword", "中兴"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.total").value(1))
      .andExpect(jsonPath("$.data.items[0].stockCode").value("000063"));
  }

  @Test
  void reportAndReflectionCanBeSavedBesideTaskWithoutLosingIdentity()
    throws Exception {
    JsonNode created = body(
      mvc
        .perform(
          post("/api/v1/analyses")
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType("application/json")
            .content(
              "{\"stockCode\":\"000063\",\"analysisDate\":\"2025-11-28\"}"
            )
        )
        .andExpect(status().isAccepted())
        .andReturn()
    );
    String id = created.path("analysisId").asText();
    mvc
      .perform(get("/api/v1/analyses/" + id + "/result"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.analysisId").value(id))
      .andExpect(jsonPath("$.data.finalDecision.riskScore").isEmpty())
      .andExpect(jsonPath("$.data.finalDecision.holdingPeriod").isEmpty());
    mvc
      .perform(get("/api/v1/analyses/" + id))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.status").value("COMPLETED"));
    mvc
      .perform(get("/api/v1/analyses/" + id + "/reflection"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.status").value("NOT_APPLICABLE"));
  }
}
