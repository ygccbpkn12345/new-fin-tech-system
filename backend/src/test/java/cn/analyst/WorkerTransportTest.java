package cn.analyst;

import static org.junit.jupiter.api.Assertions.*;

import cn.analyst.common.Json;
import cn.analyst.worker.WorkerClient;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WorkerTransportTest {

  @Test
  void sendsPlainHttp11JsonWithoutUnsupportedH2cUpgrade() throws Exception {
    HttpServer server = HttpServer.create(
      new InetSocketAddress("127.0.0.1", 0),
      0
    );
    server.createContext("/api/config", exchange -> {
      String body = new String(
        exchange.getRequestBody().readAllBytes(),
        StandardCharsets.UTF_8
      );
      byte[] response = Json.obj(
        "accepted",
        exchange.getRequestHeaders().getFirst("Upgrade") == null,
        "body",
        Json.parse(body)
      )
        .toString()
        .getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, response.length);
      exchange.getResponseBody().write(response);
      exchange.close();
    });
    server.start();
    try {
      var result = new WorkerClient(
        "http://127.0.0.1:" + server.getAddress().getPort(),
        5
      ).call("POST", "/api/config", Json.obj("timeout", 120));
      assertTrue(
        result.path("accepted").asBoolean(),
        "Uvicorn does not accept h2c request upgrades"
      );
      assertEquals(120, result.at("/body/timeout").asInt());
    } finally {
      server.stop(0);
    }
  }
}
