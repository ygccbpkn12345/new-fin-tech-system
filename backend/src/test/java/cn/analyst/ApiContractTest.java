package cn.analyst;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:contract;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "worker.base-url=http://127.0.0.1:1",
  }
)
@AutoConfigureMockMvc
@org.springframework.test.context.ActiveProfiles("h2")
class ApiContractTest {

  @Autowired
  MockMvc mvc;

  @Test
  void healthRemainsReadableWithWorkerDown() throws Exception {
    mvc
      .perform(get("/api/v1/health"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.code").value("OK"))
      .andExpect(jsonPath("$.data.status").value("DEGRADED"));
  }

  @Test
  void invalidStockNeverReachesWorker() throws Exception {
    mvc
      .perform(get("/api/v1/stocks/not-a-code/data-status"))
      .andExpect(status().isUnprocessableEntity())
      .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void streamErrorsRemainJsonBeforeConnectionOpens() throws Exception {
    mvc
      .perform(
        get(
          "/api/v1/analyses/" + java.util.UUID.randomUUID() + "/events"
        ).accept("text/event-stream")
      )
      .andExpect(status().isNotFound())
      .andExpect(content().contentTypeCompatibleWith("application/json"));
  }

  @Test
  void unknownFieldIsRejected() throws Exception {
    mvc
      .perform(
        post("/api/v1/analyses")
          .header("Idempotency-Key", "bad")
          .contentType("application/json")
          .content(
            "{\"stockCode\":\"000063\",\"analysisDate\":\"2025-02-30\",\"apiKey\":\"not-accepted\"}"
          )
      )
      .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void conversationHistoryAndArchival() throws Exception {
    String response = mvc
      .perform(
        post("/api/v1/conversations")
          .contentType("application/json")
          .content("{\"title\":\"测试会话\"}")
      )
      .andExpect(status().isCreated())
      .andExpect(jsonPath("$.data.runtimeState").value("NEW"))
      .andReturn()
      .getResponse()
      .getContentAsString();
    String id = new com.fasterxml.jackson.databind.ObjectMapper()
      .readTree(response)
      .at("/data/conversationId")
      .asText();
    mvc
      .perform(get("/api/v1/conversations/" + id + "/messages"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.total").value(0));
    mvc
      .perform(delete("/api/v1/conversations/" + id))
      .andExpect(status().isNoContent())
      .andExpect(content().string(""));
    mvc
      .perform(get("/api/v1/conversations/" + id))
      .andExpect(status().isGone());
  }
}
