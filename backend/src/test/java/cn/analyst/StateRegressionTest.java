package cn.analyst;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import cn.analyst.analysis.*;
import cn.analyst.chat.*;
import cn.analyst.common.*;
import cn.analyst.store.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:regressions;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "worker.sync-delay-ms=600000",
  }
)
@AutoConfigureMockMvc
@ActiveProfiles("h2")
class StateRegressionTest {

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    r.add(
      "worker.base-url",
      () ->
        "http://127.0.0.1:" +
        WorkflowIntegrationTest.worker.getAddress().getPort()
    );
  }

  @Autowired
  MockMvc mvc;

  @Autowired
  JdbcTemplate jdbc;

  @Autowired
  AnalysisService analysis;

  @Autowired
  ChatService chat;

  @Autowired
  ConfigurableApplicationContext context;

  @SpyBean
  ResourceStore store;

  @BeforeEach
  void clear() {
    jdbc.update("DELETE FROM analysis_event");
    jdbc.update("DELETE FROM request_key");
    jdbc.update("DELETE FROM app_resource");
    WorkflowIntegrationTest.tasks.clear();
    reset(store);
  }

  @AfterEach
  void release() {
    if (
      WorkflowIntegrationTest.probeRelease != null
    ) WorkflowIntegrationTest.probeRelease.countDown();
    WorkflowIntegrationTest.probeEntered = null;
    WorkflowIntegrationTest.probeRelease = null;
  }

  ObjectNode start() {
    return analysis.create(
      Json.obj("stockCode", "000063", "analysisDate", "2025-11-28"),
      UUID.randomUUID().toString()
    );
  }

  @Test
  void staleReflectionEndsWhenWorkerTaskIsLost() {
    ObjectNode t = start();
    String id = t.path("analysisId").asText();
    ObjectNode raw = (ObjectNode) WorkflowIntegrationTest.tasks.get(
      t.path("_workerTaskId").asText()
    );
    ((ObjectNode) raw.get("postprocessing")).put("status", "running");
    assertEquals("RUNNING", analysis.reflection(id).path("status").asText());
    WorkflowIntegrationTest.tasks.clear();
    assertEquals(
      "INTERRUPTED",
      analysis.reflection(id).path("status").asText()
    );
  }

  @Test
  void unfinishedMainTaskHasNoApplicableReflectionAfterLoss() {
    ObjectNode t = start();
    String id = t.path("analysisId").asText();
    ObjectNode raw = (ObjectNode) WorkflowIntegrationTest.tasks.get(
      t.path("_workerTaskId").asText()
    );
    raw.put("status", "running");
    ((ObjectNode) raw.get("postprocessing")).put("status", "pending");
    analysis.reflection(id);
    WorkflowIntegrationTest.tasks.clear();
    assertEquals(
      "NOT_APPLICABLE",
      analysis.reflection(id).path("status").asText()
    );
  }

  @Test
  void realMissingFieldsDoNotInheritLegacyDefaults() {
    ObjectNode task = Json.obj(
      "analysisId",
      UUID.randomUUID().toString(),
      "stockCode",
      "000063",
      "stockName",
      "test",
      "analysisDate",
      "2025-11-28"
    );
    JsonNode result = Json.obj(
      "analysisMode",
      "model",
      "stock",
      Json.obj(),
      "analysts",
      List.of(
        Json.obj(
          "id",
          "market",
          "confidence",
          0.5,
          "routeWeight",
          0,
          "report",
          "无数据"
        )
      ),
      "routerWeights",
      List.of(
        Json.obj("id", "market", "confidenceWeight", 0.5, "finalWeight", 0)
      ),
      "finalDecision",
      Json.obj("action", "观望", "position", "0%")
    );
    ObjectNode report = new ReportMapper()
      .report(task, Json.obj("result", result, "modules", Json.obj()));
    assertEquals("UNKNOWN", report.at("/finalDecision/action").asText());
    assertTrue(report.at("/finalDecision/positionRatio").isNull());
    assertTrue(report.at("/routerWeights/0/finalWeight").isNull());
  }

  @Test
  void restartMarksUnverifiableJobsAndTurnsUnknown() {
    String f = Json.id(), c = Json.id(), a = Json.id();
    store.put(
      "fetch",
      f,
      Json.obj("jobId", f, "stockCode", "000063", "status", "RUNNING")
    );
    store.put(
      "conversation",
      c,
      Json.obj(
        "conversationId",
        c,
        "runtimeState",
        "BUSY",
        "canContinue",
        false
      )
    );
    store.put(
      "analysis",
      a,
      Json.obj(
        "analysisId",
        a,
        "status",
        "SUBMITTING",
        "reflectionStatus",
        "PENDING"
      )
    );
    store.claim("chat:" + c, "pending-message", "digest");
    context.publishEvent(
      new ApplicationReadyEvent(
        new SpringApplication(Application.class),
        new String[0],
        context,
        Duration.ZERO
      )
    );
    assertEquals("UNKNOWN", store.find("fetch", f).path("status").asText());
    assertEquals(
      "TURN_UNKNOWN",
      store.find("conversation", c).path("runtimeState").asText()
    );
    assertEquals("UNKNOWN", store.find("analysis", a).path("status").asText());
    assertEquals(
      "UNKNOWN",
      store.claim("chat:" + c, "pending-message", "digest").state()
    );
  }

  @Test
  void terminalEventIsDrainedEvenIfCommitRacesEventRead() throws Exception {
    ObjectNode t = start();
    String id = t.path("analysisId").asText(), wid = t
      .path("_workerTaskId")
      .asText();
    ObjectNode raw = (ObjectNode) WorkflowIntegrationTest.tasks.get(wid);
    raw.put("status", "running");
    ((ObjectNode) raw.get("postprocessing")).put("status", "pending");
    analysis.sync(id);
    long cursor = store.lastEvent(id);
    AtomicBoolean once = new AtomicBoolean();
    doAnswer(inv -> {
      @SuppressWarnings("unchecked")
      List<JsonNode> old = (List<JsonNode>) inv.callRealMethod();
      if (once.compareAndSet(false, true)) {
        raw.put("status", "completed");
        ((ObjectNode) raw.get("postprocessing")).put(
            "status",
            "not_applicable"
          );
        analysis.sync(id);
      }
      return old;
    })
      .when(store)
      .events(eq(id), anyLong());
    MvcResult result = mvc
      .perform(
        get("/api/v1/analyses/" + id + "/events").param(
          "afterEventId",
          Long.toString(cursor)
        )
      )
      .andExpect(request().asyncStarted())
      .andReturn();
    result.getAsyncResult(5000);
    String stream = mvc
      .perform(asyncDispatch(result))
      .andReturn()
      .getResponse()
      .getContentAsString();
    assertTrue(stream.contains("event:completed"), stream);
  }

  @Test
  void getAndRenameCannotOverwriteNewerConversationSnapshot() throws Exception {
    ObjectNode c = chat.create(Json.obj("title", "旧标题"));
    String id = c.path("conversationId").asText();
    c.put("runtimeState", "ACTIVE");
    c.put("_workerConversationId", Json.id());
    store.put("conversation", id, c);
    WorkflowIntegrationTest.probeEntered = new CountDownLatch(1);
    WorkflowIntegrationTest.probeRelease = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<?> read = pool.submit(() -> chat.get(id));
      assertTrue(
        WorkflowIntegrationTest.probeEntered.await(3, TimeUnit.SECONDS)
      );
      Future<?> rename = pool.submit(() ->
        chat.rename(id, Json.obj("title", "新标题"))
      );
      Thread.sleep(100);
      WorkflowIntegrationTest.probeRelease.countDown();
      read.get(5, TimeUnit.SECONDS);
      rename.get(5, TimeUnit.SECONDS);
      assertEquals(
        "新标题",
        store.find("conversation", id).path("title").asText()
      );
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void archivalIsScopedToResourceKind() throws Exception {
    ObjectNode c = chat.create(Json.obj());
    String id = c.path("conversationId").asText();
    chat.archive(id);
    mvc
      .perform(delete("/api/v1/analyses/" + id))
      .andExpect(status().isNotFound());
  }
}
