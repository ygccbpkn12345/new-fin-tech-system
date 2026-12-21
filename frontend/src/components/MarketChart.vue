<script setup lang="ts">
import { ref, onMounted, onUnmounted, watch } from "vue";
import * as echarts from "../lib/charts";
import { average } from "../lib/market.mjs";
type Bar = {
  date: string;
  open: number | null;
  close: number;
  high: number | null;
  low: number | null;
  volume: number | null;
};
const props = defineProps<{ points: Bar[]; count: number; mode: string }>();
const root = ref<HTMLDivElement>();
let chart: echarts.ECharts | undefined;
let observer: ResizeObserver | undefined;
function draw() {
  const points = props.points.slice(-props.count);
  const candle = props.mode === "日K" && points.every((p) => p.open != null);
  const dates = points.map((p) => p.date);
  chart?.setOption(
    {
      animation: false,
      color: ["#d74646", "#d5a037", "#6485c4"],
      legend: { top: 0, data: [candle ? "日K" : "收盘价", "MA5", "MA10"] },
      tooltip: {
        trigger: "axis",
        axisPointer: { type: "cross" },
        confine: true,
      },
      axisPointer: { link: [{ xAxisIndex: "all" }] },
      grid: [
        { left: 65, right: 30, top: 45, height: "46%" },
        { left: 65, right: 30, top: "72%", height: "14%" },
      ],
      xAxis: [
        {
          type: "category",
          data: dates,
          boundaryGap: true,
          axisLabel: { show: false },
        },
        {
          type: "category",
          gridIndex: 1,
          data: dates,
          axisLabel: { fontSize: 10 },
          boundaryGap: true,
        },
      ],
      yAxis: [
        { scale: true, splitLine: { lineStyle: { color: "#edf0f3" } } },
        {
          gridIndex: 1,
          scale: true,
          name: "成交量（原始单位）",
          nameTextStyle: { fontSize: 10 },
          splitNumber: 2,
          splitLine: { show: false },
        },
      ],
      dataZoom: [
        { type: "inside", xAxisIndex: [0, 1] },
        { type: "slider", xAxisIndex: [0, 1], bottom: 0, height: 18 },
      ],
      series: [
        candle
          ? {
              name: "日K",
              type: "candlestick",
              data: points.map((p) => [p.open, p.close, p.low, p.high]),
              itemStyle: {
                color: "#d74646",
                color0: "#198466",
                borderColor: "#d74646",
                borderColor0: "#198466",
              },
            }
          : {
              name: "收盘价",
              type: "line",
              showSymbol: false,
              data: points.map((p) => p.close),
              lineStyle: { width: 2 },
            },
        ...[5, 10].map((n) => ({
          name: `MA${n}`,
          type: "line",
          showSymbol: false,
          connectNulls: false,
          data: average(props.points, n).slice(-props.count),
          lineStyle: { width: 1 },
        })),
        {
          name: "成交量",
          type: "bar",
          xAxisIndex: 1,
          yAxisIndex: 1,
          data: points.map((p, i) => ({
            value: p.volume,
            itemStyle: {
              color:
                p.close >= (p.open ?? points[i - 1]?.close ?? p.close)
                  ? "#d74646"
                  : "#198466",
            },
          })),
        },
      ],
    },
    true,
  );
}
onMounted(() => {
  if (root.value) {
    chart = echarts.init(root.value);
    observer = new ResizeObserver(() => chart?.resize());
    observer.observe(root.value);
    draw();
  }
});
watch(() => [props.points, props.count, props.mode], draw, { deep: true });
onUnmounted(() => {
  observer?.disconnect();
  chart?.dispose();
});
</script>
<template>
  <div
    ref="root"
    class="market-chart"
    role="img"
    aria-label="历史日行情、均线及成交量图，可缩放查看"
  />
</template>
<style scoped>
.market-chart {
  height: 430px;
  width: 100%;
  min-width: 0;
}
@media (max-width: 760px) {
  .market-chart {
    height: 350px;
  }
}
</style>
