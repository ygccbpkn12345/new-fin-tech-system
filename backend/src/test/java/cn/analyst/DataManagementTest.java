package cn.analyst;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import cn.analyst.common.Json;
import cn.analyst.store.ResourceStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:data-management;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "worker.base-url=http://127.0.0.1:1",
  }
)
@AutoConfigureMockMvc
@org.springframework.test.context.ActiveProfiles("h2")
class DataManagementTest {

  @Autowired
  MockMvc mvc;

  @Autowired
  ResourceStore store;

  @Test
  void savedFetchHistoryCanBeFilteredAndPagedWhileWorkerIsDown()
    throws Exception {
    for (int i = 1; i <= 3; i++) {
      String id = Json.id();
      store.put(
        "fetch",
        id,
        Json.obj(
          "jobId",
          id,
          "stockCode",
          i == 3 ? "000001" : "000063",
          "status",
          i == 1 ? "FAILED" : "SUCCEEDED",
          "createdAt",
          "2025-11-2" + i + "T00:00:00Z"
        )
      );
    }
    mvc
      .perform(
        get("/api/v1/data/fetch-jobs")
          .param("stockCode", "000063")
          .param("size", "1")
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.total").value(2))
      .andExpect(jsonPath("$.data.items[0].status").value("SUCCEEDED"));
    mvc
      .perform(
        get("/api/v1/data/fetch-jobs")
          .param("stockCode", "000063")
          .param("size", "1")
          .param("page", "2")
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.items[0].status").value("FAILED"));
    mvc
      .perform(get("/api/v1/data/fetch-jobs").param("status", "FAILED"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.total").value(1));
  }

  @Test
  void datasetQueriesValidateBeforeContactingWorker() throws Exception {
    for (String url : new String[] {
      "/api/v1/data/datasets?stockCode=invalid",
      "/api/v1/data/datasets?dataType=private",
      "/api/v1/data/datasets?page=0",
      "/api/v1/data/fetch-jobs?status=invalid",
      "/api/v1/data/datasets/000063/news/rows?dateFrom=2025-02-30",
      "/api/v1/data/datasets/000063/news/rows?dateFrom=2025-12-02&dateTo=2025-12-01",
      "/api/v1/data/datasets/000063/private/rows",
    }) mvc.perform(get(url)).andExpect(status().isUnprocessableEntity());
  }
}
