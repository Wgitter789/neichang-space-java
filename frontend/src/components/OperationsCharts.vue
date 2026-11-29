<script setup lang="ts">
type Point = { label: string; value: number | null };
type Chart = { id: string; title: string; unit?: string; points: Point[] };
defineProps<{ charts: Chart[] }>();

const format = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 2 });
function relative(points: Point[], value: number | null) {
  return `${value === null ? 0 : Math.max(0, value) / Math.max(1, ...points.map(point => point.value ?? 0)) * 100}%`;
}
function pointLabel(point: Point) {
  return point.value === null ? '—' : format.format(point.value);
}
</script>

<template>
  <div class="report-visuals" v-if="charts.length">
    <figure v-for="chart in charts" :key="chart.id" :class="{ 'report-trend': chart.id.endsWith('.trend') }">
      <figcaption>{{ chart.title }} <small v-if="chart.unit">{{ chart.unit }}</small></figcaption>
      <p v-if="!chart.points.length" class="empty-note">此区间没有记录。</p>
      <div v-else-if="chart.id.endsWith('.trend')" class="report-trend-scroll" tabindex="0">
        <ul class="report-trend-plot">
          <li v-for="(point, index) in chart.points" :key="point.label">
            <span class="report-trend-bar" :title="point.label + '：' + pointLabel(point)">
              <span aria-hidden="true" :style="{ height: relative(chart.points, point.value) }"></span>
              <span class="visually-hidden">{{ point.label }} {{ pointLabel(point) }}</span>
            </span>
            <span aria-hidden="true">{{ index % Math.max(1, Math.ceil(chart.points.length / 9)) === 0 ? point.label.slice(-5) : ' ' }}</span>
          </li>
        </ul>
      </div>
      <ul v-else class="report-comparison">
        <li v-for="point in chart.points" :key="point.label">
          <span>{{ point.label }}</span><span class="report-track" aria-hidden="true"><i :style="{ width: relative(chart.points, point.value) }" /></span><strong>{{ pointLabel(point) }}</strong>
        </li>
      </ul>
    </figure>
  </div>
</template>
