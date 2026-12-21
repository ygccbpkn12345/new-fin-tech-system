import test from "node:test";
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { request } from "../src/lib/http.mjs";
import { mergeMessages } from "../src/lib/chatState.mjs";

test("unwraps actual HTTP envelope, handles 204 and preserves business error details", async (t) => {
  const server = createServer((req, res) => {
    res.setHeader("Content-Type", "application/json");
    if (req.url === "/empty") {
      res.writeHead(204);
      res.end();
      return;
    }
    if (req.url === "/error") {
      res.writeHead(409);
      res.end(
        JSON.stringify({
          code: "ANALYSIS_NOT_READY",
          message: "分析未完成",
          requestId: "test-request",
        }),
      );
      return;
    }
    res.end(JSON.stringify({ code: "OK", data: { value: 3 } }));
  });
  await new Promise((r) => server.listen(0, "127.0.0.1", r));
  t.after(() => {
    server.closeAllConnections();
    server.close();
  });
  const base = `http://127.0.0.1:${server.address().port}`;
  assert.deepEqual(await request(base + "/ok"), { value: 3 });
  assert.equal(await request(base + "/empty"), undefined);
  await assert.rejects(
    () => request(base + "/error"),
    (e) =>
      e.code === "ANALYSIS_NOT_READY" &&
      e.requestId === "test-request" &&
      e.status === 409,
  );
});
test("incremental chat messages merge without losing earlier turns or duplicating a replay", () => {
  const previous = [{ messageId: "a", sequence: 1, content: "第一轮" }];
  const turn = [{ messageId: "b", sequence: 2, content: "第二轮" }];
  const once = mergeMessages(previous, turn);
  assert.equal(once.length, 2);
  assert.deepEqual(mergeMessages(once, turn), once);
});
