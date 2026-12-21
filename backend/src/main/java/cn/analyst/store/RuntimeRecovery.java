package cn.analyst.store;

import cn.analyst.common.Json;
import java.util.Set;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class RuntimeRecovery {

  private final ResourceStore store;

  public RuntimeRecovery(ResourceStore s) {
    store = s;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void reconcile() {
    store.atomic(() -> {
      for (var n : store.list("fetch")) if (
        Set.of("SUBMITTING", "RUNNING").contains(n.path("status").asText())
      ) {
        n.put("status", "UNKNOWN");
        n.put("errorCode", "EXECUTION_STATE_UNKNOWN");
        n.put("errorMessage", "Java重启，无法确认原抓取调用结果，不会自动重发");
        n.put("updatedAt", Json.now());
        store.put("fetch", n.path("jobId").asText(), n);
      }
      for (var n : store.list("conversation")) if (
        n.path("runtimeState").asText().equals("BUSY")
      ) {
        n.put("runtimeState", "TURN_UNKNOWN");
        n.put("canContinue", false);
        n.put("updatedAt", Json.now());
        String id = n.path("conversationId").asText();
        store.put("conversation", id, n);
        store.unknownScope("chat:" + id);
      }
      for (var n : store.list("analysis")) if (
        Set.of("SUBMITTING", "RUNNING").contains(n.path("status").asText()) &&
        !n.hasNonNull("_workerTaskId")
      ) {
        n.put("status", "UNKNOWN");
        n.put("errorCode", "ANALYSIS_SUBMISSION_UNKNOWN");
        n.put(
          "errorMessage",
          "Java在任务映射完成前重启，请核查原执行，不会自动重提"
        );
        n.put("updatedAt", Json.now());
        store.put("analysis", n.path("analysisId").asText(), n);
      }
    });
  }
}
