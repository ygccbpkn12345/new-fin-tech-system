import { test } from "node:test";
import assert from "node:assert/strict";
import { researchSections } from "../src/lib/chatState.mjs";

test("stock links retain each report period and leave the model reply intact", () => {
  const first = "平安银行（000001）\n\n【财务中心】\n报告期 2025-12-31\n\n";
  const second =
    "贵州茅台（600519）\n\n【公司研究】\n白酒\n\n【模型解读】\n平安银行（000001）\n\n【财务中心】\n报告期 2024-12-31";
  const result = researchSections(first + second, "assistant");
  assert.equal(result.length, 2);
  assert.deepEqual(
    result[0].links.map((x) => x.to),
    [
      "/market?code=000001",
      "/finance/000001?period=2025-12-31",
      "/company/000001",
      "/announcements?q=000001",
      "/news?code=000001",
      "/chain/000001",
    ],
  );
  assert.equal(result[1].links[1].to, "/finance/600519");
  assert.ok(result[1].text.endsWith("报告期 2024-12-31"));
  assert.equal(researchSections(first, "user")[0].links.length, 0);
  assert.equal(
    researchSections("全市场公告", "assistant")[0].text,
    "全市场公告",
  );
});
