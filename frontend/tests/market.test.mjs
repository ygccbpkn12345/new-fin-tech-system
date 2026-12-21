import test from "node:test";
import assert from "node:assert/strict";
import { bars, change, average, number, format } from "../src/lib/market.mjs";
test("history is chronological and missing values do not become fabricated zero quotes", () => {
  const result = bars([
    { date: "2025-01-03", close: "12" },
    {
      date: "2025-01-01",
      close: "10",
      open: "9",
      high: "11",
      low: "8",
      volume: "0",
    },
    { date: "2025-01-02", close: "" },
  ]);
  assert.deepEqual(
    result.map((p) => p.close),
    [10, 12],
  );
  assert.equal(result[1].open, null);
  assert.equal(result[0].volume, 0);
  assert.equal(number(""), null);
  assert.equal(number("NaN"), null);
  assert.equal(format(null), "—");
});
test("daily change uses the preceding available close and requires a positive denominator", () => {
  assert.equal(change(11, 10).amount, 1);
  assert.ok(Math.abs(change(11, 10).percent - 10) < 1e-10);
  assert.equal(change(11, 0).percent, null);
  assert.equal(change(11, null).percent, null);
});
test("moving averages have no lookahead and preserve warmup gaps", () => {
  assert.deepEqual(
    average(
      [1, 2, 3, 4].map((close) => ({ close })),
      3,
    ),
    [null, null, 2, 3],
  );
});

test("quotes accept worker price aliases and keep close as the preferred field", () => {
  const rows = [
    { date: "2026-01-01", price: "10" },
    { date: "2026-01-02", current_price: "11" },
    { date: "2026-01-03", close: "12", price: "13" },
  ];
  assert.deepEqual(
    bars(rows).map((p) => p.close),
    [10, 11, 12],
  );
});

test("calendar dates normalize before sorting and deduplication", () => {
  const rows = [
    "2026/1/2",
    "2026-02-30",
    "2024/02/29",
    "2026-01-02 15:00:00",
    "2025-02-29",
    "20260103",
  ];
  assert.deepEqual(
    bars(rows.map((date) => ({ date, close: 10 }))).map((p) => p.date),
    ["2024-02-29", "2026-01-02", "2026-01-03"],
  );
});
