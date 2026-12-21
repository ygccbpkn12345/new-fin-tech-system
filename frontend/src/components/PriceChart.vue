<script setup lang="ts">
import { ref, onMounted, onUnmounted, watch } from "vue";
import * as echarts from "../lib/charts";
import type { Report } from "../types";
const props = defineProps<{ points: Report["chartData"] }>();
const root = ref<HTMLDivElement>();
let chart: echarts.ECharts | undefined;
function draw() {
  chart?.setOption({
    tooltip: { trigger: "axis" },
    legend: {
      data: ["价格", "MA5", "MA10"],
      top: 0,
      textStyle: { color: "#718079" },
    },
    grid: { left: 48, right: 24, top: 40, bottom: 30 },
    xAxis: {
      type: "category",
      data: props.points.map((p) => p.date),
      axisLine: { lineStyle: { color: "#e1e7e4" } },
    },
    yAxis: {
      type: "value",
      scale: true,
      splitLine: { lineStyle: { color: "#edf1ee" } },
    },
    series: [
      {
        name: "价格",
        type: "line",
        showSymbol: false,
        data: props.points.map((p) => p.price),
        lineStyle: { color: "#16876a", width: 2 },
      },
      {
        name: "MA5",
        type: "line",
        showSymbol: false,
        data: props.points.map((p) => p.ma5),
        lineStyle: { color: "#d39b48", width: 1 },
      },
      {
        name: "MA10",
        type: "line",
        showSymbol: false,
        data: props.points.map((p) => p.ma10),
        lineStyle: { color: "#7994ae", width: 1 },
      },
    ],
  });
}
function resize() {
  chart?.resize();
}
onMounted(() => {
  if (root.value) {
    chart = echarts.init(root.value);
    draw();
    window.addEventListener("resize", resize);
  }
});
watch(() => props.points, draw, { deep: true });
onUnmounted(() => {
  window.removeEventListener("resize", resize);
  chart?.dispose();
});
</script>
<template>
  <div
    ref="root"
    class="price-chart"
    role="img"
    aria-label="历史价格及均线图"
  ></div>
</template>
