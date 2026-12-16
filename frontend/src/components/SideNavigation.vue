<script setup lang="ts">
import {
  Armchair, Barcode, BarChart3, BellRing, CalendarCheck, CalendarDays, House,
  LibraryBig, MessagesSquare, Presentation, ShieldCheck, Tickets,
} from '@lucide/vue';
import BrandLogo from './BrandLogo.vue';

const groups = [
  { title: '馆藏与交流', links: [
  { page: 'home', label: '首页', icon: House },
  { page: 'library', label: '馆藏与借阅', icon: LibraryBig },
  { page: 'forum', label: '图书馆论坛', icon: MessagesSquare },
  ] },
  { title: '学习空间', links: [
  { page: 'seats', label: '自习选座', icon: Armchair },
  { page: 'rooms', label: '预约研讨间', icon: Presentation },
  { page: 'mine', label: '我的预约', icon: CalendarCheck },
  { page: 'calendar', label: '开放日历', icon: CalendarDays },
  ] },
  { title: '服务', links: [
  { page: 'operations', label: '通知与待办', icon: BellRing },
  { page: 'service', label: '候补与工单', icon: Tickets },
  ] },
  { title: '运营管理', links: [
  { page: 'circulation', label: '馆藏运营', icon: Barcode, restricted: true },
  { page: 'reports', label: '运营报告', icon: BarChart3, restricted: true },
  { page: 'admin', label: '值班管理', icon: ShieldCheck, restricted: true },
  ] },
];
</script>

<template>
<header class="site-header" id="sidebar">
    <a class="brand" href="#home" aria-label="Libflow 首页"><BrandLogo class="brand-mark" decorative /><span class="brand-copy">Libflow <small>图书与学习空间</small></span></a>
    <nav class="nav" id="main-nav" aria-label="主导航" hidden>
      <div class="nav-group" v-for="group in groups" :key="group.title" role="group" :aria-label="group.title">
      <p class="nav-group-title">{{ group.title }}</p>
      <a v-for="link in group.links" :key="link.page" :href="'#' + link.page" :data-page="link.page"
        :hidden="'restricted' in link && link.restricted" :aria-label="link.label">
        <component :is="link.icon" class="nav-icon" :size="20" :stroke-width="1.8" aria-hidden="true" />
        <span class="nav-label">{{ link.label }}</span>
      </a>
      </div>
    </nav>
    <div class="sidebar-bottom"><button class="account" id="account" type="button" hidden></button></div>
  </header>
</template>
