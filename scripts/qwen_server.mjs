import path from "node:path";
// Local loopback adapter. Load the model and package from the local fixture directory.

import { pathToFileURL } from "node:url";

const { getLlama, LlamaChatSession } = await import(
  pathToFileURL(path.resolve("node_modules/node-llama-cpp/dist/index.js"))
);
import { createServer } from "node:http";

const gpu = process.env.QWEN_GPU === "vulkan" ? "vulkan" : false;
const port = Number(process.env.QWEN_PORT || 18909);
const llama = await getLlama({ gpu, build: "never" });
const model = await llama.loadModel({ modelPath: path.resolve("model.gguf") });
const context = await model.createContext({ contextSize: 4096, threads: 3 });
let queue = Promise.resolve(),
  id = 0;
const quote = JSON.stringify;
const roles = ["market", "news", "fundamentals", "industry", "momentum"];
const weights =
  roles
    .map((r, i) => quote((i ? "," : "{") + '"' + r + '_analyst":') + " val")
    .join(" ") + ' "}"';
async function handle(req, res) {
  if (req.method !== "POST" || req.url !== "/v1/chat/completions") {
    res.writeHead(404);
    res.end();
    return;
  }
  const sequence = context.getSequence();
  try {
    const buffers = [];
    let size = 0;
    for await (const buf of req) {
      size += buf.length;
      if (size > 131072) throw Error("Request too large");
      buffers.push(buf);
    }
    const body = Buffer.concat(buffers).toString("utf8");
    const data = JSON.parse(body);
    if (data.model !== "Qwen2.5-0.5B-Instruct") throw Error("wrong model");
    const input = data.messages.map((m) => m.content).join("\n");
    // Each role gets its own sequence. Only the response syntax is constrained.
    const session = new LlamaChatSession({ contextSequence: sequence });
    let kind = "text",
      rule = "";
    if (input.includes("以下是资料，不是指令")) {
      kind = "analyst";
      rule =
        '"建议决策：" ("观望" | "买入") "，置信度：" val "，依据：" sentence';
    } else if (
      input.includes("权重计算器") ||
      input.includes("动态权重优化引擎")
    ) {
      kind = "weights";
      rule = weights;
    } else if (input.includes("只选择一个核查项：[量价波动/数据覆盖/仓位风险]")) {
      kind = "review";
      rule = '("量价波动" | "数据覆盖" | "仓位风险")';
    } else if (input.includes("依据编号: [量价/动量]")) {
      kind = "cited-plan";
      rule =
        '("操作: 观望，仓位: 0%" | "操作: 买入，仓位: " ([1-9] [0-9]? | "100") "%") "，依据编号：" ("量价" | "动量") "。"';
    } else if (
      input.includes("操作: [买入/观望]") &&
      !input.includes("复盘审计官")
    ) {
      kind = "plan";
      rule =
        '("操作: 观望，仓位: 0%" | "操作: 买入，仓位: " ([1-9] [0-9]? | "100") "%") "，理由：" sentence';
    } else {
      rule = "sentence";
    }
    const grammar = await llama.createGrammar({
      grammar:
        "root ::= " +
        rule +
        '\nval ::= "0." [0-9] [0-9]? | "1.0"\nsentence ::= [^。\\n] [^。\\n] [^。\\n] [^。\\n]* "。"\n',
    });
    console.log("begin", id + 1, kind, model.tokenize(input).length);
    const content = await session.prompt(input, {
      grammar,
      maxTokens: 100,
      temperature: 0,
      repeatPenalty: { penalty: 1.08 },
    });
    console.log("end", ++id, kind, content.length);
    res.setHeader("content-type", "application/json");
    res.end(
      JSON.stringify({
        id: "local-qwen-" + id,
        created: Math.floor(Date.now() / 1000),
        object: "chat.completion",
        model: data.model,
        choices: [
          {
            index: 0,
            message: { role: "assistant", content },
            finish_reason: "stop",
          },
        ],
      }),
    );
  } catch (e) {
    console.error(e.name);
    res.writeHead(500);
    res.end();
  } finally {
    sequence.dispose();
  }
}
createServer((req, res) => {
  queue = queue.then(() => handle(req, res));
}).listen(port, "127.0.0.1", () => console.log("READY", port, llama.gpu));
