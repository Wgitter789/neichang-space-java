<script setup lang="ts">
import { Menu } from '@lucide/vue';
import ApplicationDialog from './components/ApplicationDialog.vue';
import DailyWorkspace from './components/DailyWorkspace.vue';
import CirculationWorkspace from './components/CirculationWorkspace.vue';
import ServiceWorkspace from './components/ServiceWorkspace.vue';
import ReportWorkspace from './components/ReportWorkspace.vue';
import AiAdminWorkspace from './components/AiAdminWorkspace.vue';
import AiTaskDock from './components/AiTaskDock.vue';
import './ai.css';
import './operations.css';
import CheckInPage from './components/CheckInPage.vue';
import LibraryPage from './components/LibraryPage.vue';
import CommunityPage from './components/CommunityPage.vue';
import ReservationRecords from './components/ReservationRecords.vue';
import BookingWorkspace from './components/BookingWorkspace.vue';
import AuthEntry from './components/AuthEntry.vue';
import SideNavigation from './components/SideNavigation.vue';
import { onMounted } from 'vue';
onMounted(async () => { await import('./compat/app.js'); });
</script>
<template>
  <div class="ambient" aria-hidden="true"></div>
  <a class="skip" href="#main">跳到主要内容</a>
  <SideNavigation />
  <div class="nav-scrim" id="nav-scrim" hidden></div>
  <div class="topbar" id="topbar" hidden><div class="topbar-path"><button class="icon-button" id="toggle-sidebar" type="button" aria-label="收起侧边栏" aria-controls="sidebar" aria-expanded="true"><Menu :size="18" aria-hidden="true" /></button><span>学习空间</span><span class="breadcrumb-divider">/</span><strong id="breadcrumb">自习选座</strong></div><span class="topbar-note">专注于此，自有收获</span></div>
  <main class="shell" id="main" tabindex="-1">
    <AuthEntry />
    <BookingWorkspace />
    <ReservationRecords />
    <CommunityPage />
    <LibraryPage />
    <CheckInPage />
    <DailyWorkspace />
    <CirculationWorkspace />
    <ServiceWorkspace />
    <ReportWorkspace />
    <AiAdminWorkspace />
  </main>
  <footer class="shell footer" id="workspace-footer" hidden><span>内厂学习空间</span><button class="quiet" id="rules" type="button">预约规则</button></footer>
  <ApplicationDialog />
  <AiTaskDock />
  <div class="toast" id="toast" role="status" hidden></div>
</template>
