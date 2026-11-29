<script setup lang="ts">
import { CalendarCheck, CalendarDays, Clock, Layers3, RefreshCw } from '@lucide/vue';
</script>

<template>
<section id="workspace" class="booking-workspace" hidden>
      <div class="page-intro">
        <h1 id="page-title">自习选座</h1><a class="secondary" href="#mine"><CalendarCheck :size="17" />我的预约</a>
      </div>
      <form id="filters" class="filters">
        <label><span><Layers3 :size="16" />楼层</span><select id="floor"></select></label>
        <label><span><CalendarDays :size="16" />预约日期</span><input id="date" type="date" required></label>
        <div class="time-fields">
          <label><span><Clock :size="16" />开始时间</span><input id="start" class="time-entry" type="text" inputmode="numeric" maxlength="5" placeholder="HH:MM" autocomplete="off" aria-describedby="time-help" required></label>
          <span class="time-dash" aria-hidden="true">—</span>
          <label><span>结束时间</span><input id="end" class="time-entry" type="text" inputmode="numeric" maxlength="5" placeholder="HH:MM" autocomplete="off" aria-describedby="time-help" required></label>
        </div>
        <span id="time-help" class="visually-hidden">可输入 14:30 或 1430。</span>
      </form>
      <div class="work-grid">
        <section class="map-card" aria-labelledby="floor-title">
          <div class="map-header">
            <h2 id="floor-title">楼层平面图</h2>
            <div class="availability-badge"><i aria-hidden="true"></i><span id="availability-count" aria-live="polite">读取座位…</span></div>
          </div>
          <div class="map-toolbar">
            <div class="legend"><span><i class="available"></i>可预约</span><span><i class="occupied"></i>已占用</span><span><i class="closed"></i>不可约</span><span><i class="selected"></i>已选</span></div>
            <button class="quiet refresh" id="refresh" type="button"><RefreshCw :size="15" />刷新状态</button>
          </div>
          <p class="status-message" id="map-message" role="status" hidden></p>
          <div class="plan-scroller" id="plan-scroller" tabindex="0" role="region" aria-label="楼层平面图，可左右滚动查看"><div class="plan" id="plan" aria-label="可预约位置"></div></div>
          <p class="mobile-map-help">座位图可左右滑动，查看全部位置。</p><div class="map-footer"><span id="floor-hours"></span><details class="layout-note"><summary>布局说明</summary><p>按系统位置编号分组展示，实际位置以现场标识为准。</p></details></div>
        </section>
        <aside class="inspector" aria-labelledby="choice-title">
          <div class="inspector-heading"><h2 id="choice-title">选择一个座位</h2><p id="choice-note">选择座位后，查看位置和当天占用。</p></div>
          <div class="window-summary"><div><span>所选时段</span><strong id="chosen-range">—</strong></div><span class="duration" id="duration">—</span></div>
          <div class="timeline-heading"><span id="timeline-title">调整起止时间</span></div>
          <div class="timeline" id="timeline" aria-label="可拖动起点和终点的时间轴">
            <div class="track" id="track"><div id="busy-spans"></div><div class="range-fill" id="range-fill"></div>
              <input type="range" id="drag-start" aria-label="拖动开始时间" step="1">
              <input type="range" id="drag-end" aria-label="拖动结束时间" step="1">
            </div>
            <div class="ticks" id="ticks"></div>
          </div>
          <p class="busy-caption" id="busy-caption">选中座位后，这里会标出当天已预约的区间。</p>
          <label id="people-field" hidden>使用人数 <input id="people" type="number" min="2" value="2"></label>
          <p class="status-message" id="booking-message" role="status" hidden></p>
          <div class="inspector-footer"><button class="secondary" id="manage-occupancy" type="button" hidden>处理此位置占用</button><button class="primary" id="book" type="button" disabled>请先选座</button><p id="booking-hint">点击上方时间，直接输入 14:30 或 1430。</p></div>
        </aside>
      </div>
    </section>
</template>
