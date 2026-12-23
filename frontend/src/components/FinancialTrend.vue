<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from "vue";
import { init, type ECharts } from "../lib/charts";
import type { FinanceSummary } from "../types";
import { measures, scaled } from "../lib/financials";
const props = defineProps<{ periods: FinanceSummary[]; metric: string }>();
const root = ref<HTMLDivElement>();
let chart: ECharts | undefined, observer: ResizeObserver | undefined;
function render() {
  const [name, unit] = measures[props.metric];
  const data = props.periods.map((r) =>
    scaled(r.metrics[props.metric], props.metric),
  );
  chart?.setOption(
    {
      animation: false,
      tooltip: {
        trigger: "axis",
        valueFormatter: (n: number) =>
          n == null
            ? "—"
            : n.toLocaleString("zh-CN", { maximumFractionDigits: 5 }) + unit,
      },
      grid: { top: 40, right: 18, bottom: 12, left: 12, containLabel: true },
      xAxis: {
        type: "category",
        data: props.periods.map((p) => p.period.slice(0, 4)),
        axisTick: { show: false },
        axisLine: { lineStyle: { color: "#b6c6be" } },
        axisLabel: { color: "#456357" },
      },
      yAxis: {
        type: "value",
        name: unit,
        nameTextStyle: { color: "#65796e" },
        splitLine: { lineStyle: { type: "dashed", color: "#e2e9e6" } },
      },
      series: [
        {
          type: unit === "亿元" ? "bar" : "line",
          name,
          barMaxWidth: 54,
          symbolSize: 8,
          data: data.map((value) => ({
            value,
            itemStyle: {
              color: value != null && value < 0 ? "#b3653c" : "#16765f",
              borderRadius: 3,
            },
          })),
          lineStyle: { color: "#16765f", width: 3 },
          label: {
            show: root.value!.clientWidth > 510,
            position: "top",
            color: "#244b41",
            formatter: (v: { value: number }) =>
              v.value == null ? "" : v.value.toFixed(2),
          },
        },
      ],
    },
    true,
  );
}
onMounted(() => {
  if (!root.value) return;
  chart = init(root.value);
  observer = new ResizeObserver(() => {
    chart?.resize();
    render();
  });
  observer.observe(root.value);
  render();
});
watch(() => [props.periods, props.metric], render);
onUnmounted(() => {
  observer?.disconnect();
  chart?.dispose();
});
</script>
<template>
  <div
    ref="root"
    style="height: 265px; width: 100%"
    role="img"
    :aria-label="measures[metric][0] + '历年同期趋势'"
  />
</template>
