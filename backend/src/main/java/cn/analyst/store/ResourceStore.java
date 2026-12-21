package cn.analyst.store;

import cn.analyst.common.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ResourceStore {

  public record Claim(
    String id,
    boolean replay,
    JsonNode response,
    String state
  ) {}

  private final ResourceMapper mapper;
  private final TransactionTemplate tx;

  public ResourceStore(ResourceMapper m, PlatformTransactionManager tm) {
    mapper = m;
    tx = new TransactionTemplate(tm);
  }

  public synchronized ObjectNode find(String kind, String id) {
    String s = mapper.read(kind, id);
    return s == null ? null : (ObjectNode) Json.parse(s);
  }

  public ObjectNode get(String kind, String id) {
    Input.uuid(id);
    ObjectNode n = find(kind, id);
    if (n == null) throw new ApiException(
      404,
      "RESOURCE_NOT_FOUND",
      "记录不存在"
    );
    if (isArchived(id)) throw new ApiException(
      410,
      "RESOURCE_ARCHIVED",
      "记录已删除"
    );
    return n;
  }

  public boolean isArchived(String id) {
    return Integer.valueOf(1).equals(mapper.archived(id));
  }

  public synchronized void put(String kind, String id, JsonNode n) {
    if (mapper.update(id, kind, n.toString(), Json.now()) == 0) mapper.insert(
      id,
      kind,
      n.toString(),
      Json.now()
    );
  }

  public List<ObjectNode> list(String kind) {
    return mapper
      .list(kind)
      .stream()
      .map(s -> (ObjectNode) Json.parse(s))
      .toList();
  }

  public void archive(String kind, String id) {
    Input.uuid(id);
    if (find(kind, id) == null) throw new ApiException(
      404,
      "RESOURCE_NOT_FOUND",
      "记录不存在"
    );
    mapper.archive(id);
  }

  public void atomic(Runnable action) {
    tx.executeWithoutResult(t -> action.run());
  }

  public synchronized Claim claim(String scope, String key, String digest) {
    Input.key(key);
    Map<String, Object> old = mapper.key(scope, key);
    if (old != null) {
      if (!digest.equals(value(old, "digest"))) throw new ApiException(
        409,
        "IDEMPOTENCY_CONFLICT",
        "同一请求标识不能用于不同内容"
      );
      String r = value(old, "responseJson");
      return new Claim(
        value(old, "resourceId"),
        true,
        r == null ? null : Json.parse(r),
        value(old, "state")
      );
    }
    String id = Json.id();
    mapper.reserve(scope, key, digest, id);
    return new Claim(id, false, null, "RESERVED");
  }

  public void receipt(
    String scope,
    String key,
    JsonNode response,
    String state
  ) {
    mapper.keyResult(
      scope,
      key,
      response == null ? null : response.toString(),
      state
    );
  }

  private static String value(Map<String, Object> row, String name) {
    for (var e : row.entrySet()) if (e.getKey().equalsIgnoreCase(name)) return (
        e.getValue() == null
      )
      ? null
      : e.getValue().toString();
    return null;
  }

  private static JsonNode canonical(JsonNode n) {
    if (n.isObject()) {
      ObjectNode o = Json.M.createObjectNode();
      TreeSet<String> keys = new TreeSet<>();
      n.fieldNames().forEachRemaining(keys::add);
      keys.forEach(k -> o.set(k, canonical(n.get(k))));
      return o;
    }
    if (n.isArray()) {
      ArrayNode a = Json.arr();
      n.forEach(v -> a.add(canonical(v)));
      return a;
    }
    return n;
  }

  public static String digest(Object value) {
    try {
      String s = value instanceof JsonNode j
        ? canonical(j).toString()
        : value.toString();
      return HexFormat.of()
        .formatHex(
          MessageDigest.getInstance("SHA-256").digest(
            s.getBytes(StandardCharsets.UTF_8)
          )
        );
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  public void checkReplay(Claim c) {
    if (
      "REJECTED".equals(c.state()) && c.response() != null
    ) throw new ApiException(
      c.response().path("status").asInt(409),
      c.response().path("code").asText(),
      c.response().path("message").asText()
    );
  }

  public void reject(String scope, String key, ApiException e) {
    receipt(
      scope,
      key,
      Json.obj("status", e.status, "code", e.code, "message", e.getMessage()),
      "REJECTED"
    );
  }

  public synchronized void event(String id, ObjectNode payload) {
    long seq = mapper.lastEvent(id) + 1;
    payload.put("eventId", seq);
    mapper.event(id, seq, payload.toString());
  }

  public long lastEvent(String id) {
    return mapper.lastEvent(id);
  }

  public List<JsonNode> events(String id, long cursor) {
    return mapper.events(id, cursor).stream().map(Json::parse).toList();
  }

  public boolean ping() {
    try {
      return mapper.ping() == 1;
    } catch (Exception e) {
      return false;
    }
  }

  public void unknownScope(String scope) {
    mapper.unknownScope(scope);
  }
}
