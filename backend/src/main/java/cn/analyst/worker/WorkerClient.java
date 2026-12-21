package cn.analyst.worker;

import cn.analyst.common.*;
import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class WorkerClient {

  public static class Failure extends ApiException {

    public final int upstreamStatus;

    public Failure(int status, String code, String msg, int upstream) {
      super(status, code, msg);
      upstreamStatus = upstream;
    }
  }

  private final HttpClient client = HttpClient.newBuilder()
    .version(HttpClient.Version.HTTP_1_1)
    .connectTimeout(Duration.ofSeconds(3))
    .build();
  private final String base;
  private final int timeout;

  public WorkerClient(
    @Value("${worker.base-url}") String base,
    @Value("${worker.timeout-seconds:120}") int timeout
  ) {
    this.base = base.replaceAll("/+$", "");
    this.timeout = timeout;
  }

  public JsonNode get(String path) {
    return call("GET", path, null);
  }

  public JsonNode call(String method, String path, JsonNode body) {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path))
      .timeout(
        Duration.ofSeconds(
          path.startsWith("/internal/") && !path.contains("/chat/")
            ? 5
            : timeout
        )
      )
      .header("Content-Type", "application/json");
    return send(
      b
        .method(
          method,
          body == null
            ? HttpRequest.BodyPublishers.noBody()
            : HttpRequest.BodyPublishers.ofString(
              body.toString(),
              StandardCharsets.UTF_8
            )
        )
        .build()
    );
  }

  public JsonNode upload(
    String symbol,
    String type,
    String filename,
    byte[] bytes
  ) {
    String boundary = "Analyst" + java.util.UUID.randomUUID();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      for (String[] field : new String[][] {
        { "symbol", symbol },
        { "dataType", type },
      }) out.write(
        ("--" +
          boundary +
          "\r\nContent-Disposition: form-data; name=\"" +
          field[0] +
          "\"\r\n\r\n" +
          field[1] +
          "\r\n").getBytes(StandardCharsets.UTF_8)
      );
      String safe = filename.replaceAll("[\\r\\n\\\"\\\\]", "_");
      out.write(
        ("--" +
          boundary +
          "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" +
          safe +
          "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(
            StandardCharsets.UTF_8
          )
      );
      out.write(bytes);
      out.write(
        ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8)
      );
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    return send(
      HttpRequest.newBuilder(URI.create(base + "/api/data/upload"))
        .timeout(Duration.ofSeconds(timeout))
        .header("Content-Type", "multipart/form-data; boundary=" + boundary)
        .POST(HttpRequest.BodyPublishers.ofByteArray(out.toByteArray()))
        .build()
    );
  }

  private JsonNode send(HttpRequest request) {
    try {
      HttpResponse<String> r = client.send(
        request,
        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
      );
      if (r.statusCode() >= 400) {
        int s = r.statusCode();
        int mapped = s == 400
          ? 422
          : Set.of(404, 409, 413, 415, 422, 503).contains(s) ? s : 502;
        String code =
          switch (mapped) {
            case 404 -> "RESOURCE_NOT_FOUND";
            case 409 -> "RESOURCE_CONFLICT";
            case 413 -> "UPLOAD_TOO_LARGE";
            case 415 -> "UNSUPPORTED_FILE_TYPE";
            case 422 -> "VALIDATION_ERROR";
            case 503 -> "WORKER_UNAVAILABLE";
            default -> "WORKER_CALL_FAILED";
          };
        throw new Failure(
          mapped,
          code,
          "分析服务拒绝请求，请检查资料、参数或服务设置",
          s
        );
      }
      return r.body().isBlank() ? Json.obj() : Json.parse(r.body());
    } catch (HttpTimeoutException e) {
      throw new Failure(
        504,
        "WORKER_TIMEOUT",
        "分析服务响应超时，请先查询状态，不要重复提交",
        0
      );
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new Failure(503, "WORKER_UNAVAILABLE", "请求已中断", 0);
    } catch (IOException e) {
      throw new Failure(
        503,
        "WORKER_UNAVAILABLE",
        "暂时无法连接Python分析服务",
        0
      );
    }
  }

  public boolean available() {
    try {
      get("/internal/health");
      return true;
    } catch (Exception e) {
      return false;
    }
  }
}
