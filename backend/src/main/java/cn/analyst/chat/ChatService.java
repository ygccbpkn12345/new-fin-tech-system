package cn.analyst.chat;

import cn.analyst.analysis.*;
import cn.analyst.common.*;
import cn.analyst.store.*;
import cn.analyst.worker.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.*;
import org.springframework.stereotype.Service;

@Service
public class ChatService {

  private final ResourceStore store;
  private final WorkerClient worker;
  private final AnalysisService analysis;
  private final ConcurrentHashMap<String, ReentrantLock> locks =
    new ConcurrentHashMap<>();

  public ChatService(ResourceStore s, WorkerClient w, AnalysisService a) {
    store = s;
    worker = w;
    analysis = a;
  }

  public ObjectNode create(JsonNode body) {
    Input.fields(body, "title");
    String title = body.has("title")
      ? Input.required(body, "title", 100)
      : "新会话";
    String id = Json.id();
    ObjectNode n = Json.obj(
      "conversationId",
      id,
      "title",
      title,
      "messageCount",
      0,
      "runtimeState",
      "NEW",
      "canContinue",
      true,
      "pendingTool",
      null,
      "missingParameters",
      Json.arr(),
      "awaitingConfirmation",
      false,
      "latestAnalysisId",
      null,
      "createdAt",
      Json.now(),
      "updatedAt",
      Json.now()
    );
    store.put("conversation", id, n);
    return n;
  }

  public ObjectNode get(String id) {
    ReentrantLock readLock = lock(id);
    if (!readLock.tryLock()) return store.get("conversation", id);
    try {
      ObjectNode n = store.get("conversation", id);
      if (
        n.hasNonNull("_workerConversationId") &&
        n.path("runtimeState").asText().equals("ACTIVE")
      ) try {
        JsonNode p = worker.get(
          "/internal/conversations/" + n.path("_workerConversationId").asText()
        );
        n.set("pendingTool", p.get("pendingTool"));
        n.put(
          "awaitingConfirmation",
          p.path("awaitingConfirmation").asBoolean()
        );
        n.put("canContinue", true);
        n.remove("_probeUnavailable");
      } catch (WorkerClient.Failure e) {
        n.put("canContinue", false);
        if (e.upstreamStatus == 404) n.put("runtimeState", "RUNTIME_LOST");
        else n.put("_probeUnavailable", true);
      }
      store.put("conversation", id, n);
      return n;
    } finally {
      readLock.unlock();
    }
  }

  public ObjectNode list(int p, int s) {
    Input.page(p, s);
    return Json.page(
      store
        .list("conversation")
        .stream()
        .sorted(
          Comparator.comparing((ObjectNode n) -> n.path("updatedAt").asText())
            .reversed()
            .thenComparing(n -> n.path("conversationId").asText())
        )
        .toList(),
      p,
      s
    );
  }

  public ObjectNode rename(String id, JsonNode body) {
    Input.fields(body, "title");
    String title = Input.required(body, "title", 100);
    ReentrantLock write = lock(id);
    write.lock();
    try {
      ObjectNode n = store.get("conversation", id);
      n.put("title", title);
      n.put("updatedAt", Json.now());
      store.put("conversation", id, n);
      return n;
    } finally {
      write.unlock();
    }
  }

  private ReentrantLock lock(String id) {
    return locks.computeIfAbsent(id, k -> new ReentrantLock());
  }

  public void archive(String id) {
    Input.uuid(id);
    ReentrantLock l = lock(id);
    if (!l.tryLock()) throw new ApiException(
      409,
      "RESOURCE_BUSY",
      "会话仍在处理消息"
    );
    try {
      if (store.find("conversation", id) == null) throw new ApiException(
        404,
        "RESOURCE_NOT_FOUND",
        "会话不存在"
      );
      if (store.isArchived(id)) return;
      ObjectNode n = store.get("conversation", id);
      if (
        n.path("runtimeState").asText().equals("BUSY")
      ) throw new ApiException(409, "RESOURCE_BUSY", "会话仍在处理消息");
      store.archive("conversation", id);
    } finally {
      l.unlock();
    }
  }

  public ObjectNode messages(String id, int p, int s) {
    store.get("conversation", id);
    Input.page(p, s);
    return Json.page(
      store
        .list("message")
        .stream()
        .filter(n -> n.path("_conversationId").asText().equals(id))
        .sorted(Comparator.comparingInt(n -> n.path("sequence").asInt()))
        .toList(),
      p,
      s
    );
  }

  public ObjectNode send(String id, JsonNode body) {
    store.get("conversation", id);
    Input.fields(body, "clientMessageId", "message");
    String client = Input.required(body, "clientMessageId", 64), text =
      Input.required(body, "message", 8000);
    String scope = "chat:" + id;
    ResourceStore.Claim claim = store.claim(
      scope,
      client,
      ResourceStore.digest(Json.obj("message", text))
    );
    store.checkReplay(claim);
    if (claim.replay()) {
      if (claim.response() != null) {
        ObjectNode result = claim.response().deepCopy();
        result.put("replayed", true);
        return result;
      }
      throw new ApiException(
        409,
        "UNKNOWN".equals(claim.state())
          ? "CHAT_TURN_UNKNOWN"
          : "CHAT_TURN_RUNNING",
        "该消息正在处理或结果不确定，请先查看会话"
      );
    }
    ReentrantLock l = lock(id);
    if (!l.tryLock()) {
      ApiException e = new ApiException(
        409,
        "CHAT_CONVERSATION_BUSY",
        "同一会话已有消息正在处理"
      );
      store.reject(scope, client, e);
      throw e;
    }
    ObjectNode n = null;
    boolean sent = false;
    try {
      n = get(id);
      if (n.path("_probeUnavailable").asBoolean()) throw new ApiException(
        503,
        "WORKER_UNAVAILABLE",
        "会话依赖暂时不可用"
      );
      if (!n.path("canContinue").asBoolean()) throw new ApiException(
        409,
        "CHAT_RUNTIME_LOST",
        "原会话上下文已丢失，请新建会话"
      );
      n.put("runtimeState", "BUSY");
      n.put("canContinue", false);
      ArrayNode produced = Json.arr();
      ObjectNode user = message(n, "user", "text", text);
      produced.add(user);
      store.put("conversation", id, n);
      ObjectNode request = Json.obj(
        "message",
        text,
        "clientMessageId",
        client,
        "javaConversationId",
        id
      );
      if (n.hasNonNull("_workerConversationId")) request.set(
        "conversationId",
        n.get("_workerConversationId")
      );
      sent = true;
      JsonNode response = worker.call(
        "POST",
        "/internal/chat/messages",
        request
      );
      String external = response.path("conversationId").asText();
      if (external.isBlank()) throw new ApiException(
        502,
        "WORKER_RESPONSE_INVALID",
        "聊天响应缺少会话ID"
      );
      n.put("_workerConversationId", external);
      n.put("runtimeState", "ACTIVE");
      n.put("canContinue", true);
      n.putNull("pendingTool");
      n.set("missingParameters", Json.arr());
      n.put("awaitingConfirmation", false);
      for (JsonNode raw : response.path("messages")) {
        ObjectNode m = message(
          n,
          raw.path("role").asText("assistant"),
          raw.path("type").asText("text"),
          raw.path("content").asText()
        );
        m.set("tool", raw.get("tool"));
        m.set(
          "missingParameters",
          raw.path("missingParameters").isArray()
            ? raw.get("missingParameters")
            : Json.arr()
        );
        JsonNode mapped = remap(raw.path("result"));
        m.set(
          "result",
          raw.path("result").isObject() ? mapped : NullNode.instance
        );
        String task = Json.text(
          raw,
          "taskId",
          Json.text(raw.path("result").path("data"), "taskId", null)
        );
        if (task != null) {
          String aid = analysis.adopt(task);
          m.put("analysisId", aid);
          n.put("latestAnalysisId", aid);
        }
        if (m.path("type").asText().equals("parameter_request")) {
          n.set("pendingTool", m.get("tool"));
          n.set("missingParameters", m.get("missingParameters"));
        }
        if (m.path("type").asText().equals("confirmation")) n.put(
          "awaitingConfirmation",
          true
        );
        store.put("message", m.path("messageId").asText(), m);
        produced.add(m);
      }
      n.put("updatedAt", Json.now());
      store.put("conversation", id, n);
      ObjectNode turn = Json.obj(
        "conversationId",
        id,
        "clientMessageId",
        client,
        "replayed",
        false,
        "messages",
        produced,
        "state",
        n
      );
      store.receipt(scope, client, turn, "COMPLETED");
      return turn;
    } catch (ApiException e) {
      if (n != null && sent) {
        n.put(
          "runtimeState",
          e instanceof WorkerClient.Failure f && f.upstreamStatus == 409
            ? "RUNTIME_LOST"
            : "TURN_UNKNOWN"
        );
        n.put("canContinue", false);
        n.put("updatedAt", Json.now());
        store.put("conversation", id, n);
        store.receipt(scope, client, null, "UNKNOWN");
      } else store.reject(scope, client, e);
      throw e;
    } finally {
      l.unlock();
    }
  }

  private ObjectNode message(
    ObjectNode conv,
    String role,
    String type,
    String content
  ) {
    int seq = conv.path("messageCount").asInt() + 1;
    conv.put("messageCount", seq);
    String id = Json.id();
    ObjectNode n = Json.obj(
      "messageId",
      id,
      "sequence",
      seq,
      "role",
      role,
      "type",
      type,
      "content",
      content,
      "tool",
      null,
      "missingParameters",
      Json.arr(),
      "analysisId",
      null,
      "result",
      null,
      "createdAt",
      Json.now(),
      "_conversationId",
      conv.path("conversationId")
    );
    store.put("message", id, n);
    return n;
  }

  private JsonNode remap(JsonNode n) {
    if (n.isArray()) {
      ArrayNode a = Json.arr();
      n.forEach(v -> a.add(remap(v)));
      return a;
    }
    if (!n.isObject()) return n.deepCopy();
    ObjectNode o = Json.M.createObjectNode();
    n
      .fields()
      .forEachRemaining(e -> {
        String k = e.getKey(), lower = k.toLowerCase();
        if (
          lower.contains("apikey") ||
          lower.contains("api_key") ||
          lower.contains("secret") ||
          lower.contains("token") ||
          lower.contains("config")
        ) return;
        if (k.equals("taskId") && e.getValue().isTextual()) o.put(
          "analysisId",
          analysis.adopt(e.getValue().asText())
        );
        else if (k.equals("target") && e.getValue().isTextual()) o.put(
          k,
          e.getValue().asText().replace("/dashboard", "/analysis")
        );
        else o.set(k, remap(e.getValue()));
      });
    return o;
  }
}
