<script setup lang="ts">
import {
  Armchair, Barcode, BarChart3, BellRing, CalendarCheck, CalendarDays, LibraryBig,
  MessagesSquare, Presentation, ShieldCheck, Tickets,
} from '@lucide/vue';

const links = [
  { page: 'seats', label: '自习选座', icon: Armchair },
  { page: 'rooms', label: '预约研讨间', icon: Presentation },
  { page: 'mine', label: '我的预约', icon: CalendarCheck },
  { page: 'operations', label: '通知与待办', icon: BellRing },
  { page: 'calendar', label: '开放日历', icon: CalendarDays },
  { page: 'library', label: '馆藏与借阅', icon: LibraryBig },
  { page: 'circulation', label: '馆藏运营', icon: Barcode, restricted: true },
  { page: 'forum', label: '图书馆论坛', icon: MessagesSquare },
  { page: 'service', label: '候补与工单', icon: Tickets },
  { page: 'reports', label: '运营报告', icon: BarChart3, restricted: true },
  { page: 'admin', label: '值班管理', icon: ShieldCheck, restricted: true },
];
</script>

<template>
<header class="site-header" id="sidebar">
    <a class="brand" href="#seats" aria-label="内厂学习空间"><span class="brand-mark" aria-hidden="true"><i></i><i></i><i></i><i></i></span><span class="brand-copy">内厂 <small>学习空间</small></span></a>
    <div class="sidebar-label">学习与交流</div>
    <nav class="nav" id="main-nav" aria-label="主导航" hidden>
      <a v-for="link in links" :key="link.page" :href="'#' + link.page" :data-page="link.page"
        :hidden="link.restricted" :aria-label="link.label">
        <component :is="link.icon" class="nav-icon" :size="20" :stroke-width="1.8" aria-hidden="true" />
        <span class="nav-label">{{ link.label }}</span>
      </a>
    </nav>
    <div class="sidebar-bottom"><p class="sidebar-note">留一段时间，<br>给专注的自己。</p><button class="account" id="account" type="button" hidden></button></div>
  </header>
</template>
