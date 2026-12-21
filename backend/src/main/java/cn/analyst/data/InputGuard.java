package cn.analyst.data;

import cn.analyst.common.*;
import cn.analyst.store.ResourceStore;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

@Component
public class InputGuard {

  private final ResourceStore store;
  private final ConcurrentHashMap<String, Object> locks =
    new ConcurrentHashMap<>();

  public InputGuard(ResourceStore store) {
    this.store = store;
  }

  public Object lock(String stock) {
    return locks.computeIfAbsent(stock, k -> new Object());
  }

  public void writable(String code) {
    boolean busy = store
      .list("analysis")
      .stream()
      .anyMatch(
        n ->
          n.path("stockCode").asText().equals(code) &&
          (!Json.terminal(n.path("status").asText()) ||
            !Json.terminal(n.path("reflectionStatus").asText()))
      );
    boolean fetching = store
      .list("fetch")
      .stream()
      .anyMatch(
        n ->
          n.path("stockCode").asText().equals(code) &&
          Set.of("SUBMITTING", "RUNNING", "UNKNOWN").contains(
            n.path("status").asText()
          )
      );
    if (busy || fetching) throw new ApiException(
      409,
      "DATA_IN_USE",
      "该股票的分析、反思或资料更新尚未结束"
    );
  }

  public void analyzable(String code) {
    if (
      store
        .list("fetch")
        .stream()
        .anyMatch(
          n ->
            n.path("stockCode").asText().equals(code) &&
            Set.of("SUBMITTING", "RUNNING", "UNKNOWN").contains(
              n.path("status").asText()
            )
        )
    ) throw new ApiException(409, "DATA_IN_USE", "资料抓取尚未结束");
  }
}
