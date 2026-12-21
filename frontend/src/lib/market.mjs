export function number(value) {
  if (value == null || String(value).trim() === "") return null;
  const n = Number(value);
  return Number.isFinite(n) ? n : null;
}
function tradingDate(value) {
  const raw = String(value ?? "")
    .trim()
    .split(/[T\s]/, 1)[0];
  const match = /^(\d{4})([-/])(\d{1,2})\2(\d{1,2})$/.exec(raw);
  let iso;
  if (match) {
    iso = [match[1], match[3].padStart(2, "0"), match[4].padStart(2, "0")].join(
      "-",
    );
  } else if (/^\d{8}$/.test(raw)) {
    iso = [raw.slice(0, 4), raw.slice(4, 6), raw.slice(6)].join("-");
  } else {
    return null;
  }
  const parsed = new Date(iso + "T00:00:00Z");
  return Number.isFinite(parsed.getTime()) &&
    parsed.toISOString().startsWith(iso)
    ? iso
    : null;
}

export function bars(rows) {
  const byDate = new Map();
  for (const row of rows) {
    const date = tradingDate(row.date);
    const close =
      number(row.close) ?? number(row.current_price) ?? number(row.price);
    if (!date || close == null || close <= 0) continue;
    const open = number(row.open),
      high = number(row.high),
      low = number(row.low);
    const valid =
      open != null &&
      high != null &&
      low != null &&
      low > 0 &&
      open > 0 &&
      high >= Math.max(open, close) &&
      low <= Math.min(open, close);
    byDate.set(date, {
      date,
      close,
      open: valid ? open : null,
      high: valid ? high : null,
      low: valid ? low : null,
      volume: number(row.volume),
    });
  }
  return [...byDate.values()].sort((a, b) => a.date.localeCompare(b.date));
}
export function change(current, previous) {
  if (current == null || previous == null || previous <= 0)
    return { amount: null, percent: null };
  return {
    amount: current - previous,
    percent: (current / previous - 1) * 100,
  };
}
export function average(points, period) {
  return points.map((_, i) =>
    i < period - 1
      ? null
      : points
          .slice(i - period + 1, i + 1)
          .reduce((sum, p) => sum + p.close, 0) / period,
  );
}
export function format(value, digits = 2, signed = false) {
  if (value == null || !Number.isFinite(value)) return "—";
  return (
    (signed && value > 0 ? "+" : "") +
    value.toLocaleString("zh-CN", {
      minimumFractionDigits: digits,
      maximumFractionDigits: digits,
    })
  );
}
