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
import './catalog.css';
import CheckInPage from './components/CheckInPage.vue';
import LibraryPage from './components/LibraryPage.vue';
import CommunityPage from './components/CommunityPage.vue';
import ReservationRecords from './components/ReservationRecords.vue';
import BookingWorkspace from './components/BookingWorkspace.vue';
import AuthEntry from './components/AuthEntry.vue';
import SideNavigation from './components/SideNavigation.vue';
import BrandLogo from './components/BrandLogo.vue';
import SiteRegistration from './components/SiteRegistration.vue';
import LibraryHome from './components/LibraryHome.vue';
import IslandEntries from './components/IslandEntries.vue';
import IslandWorkspace from './components/IslandWorkspace.vue';
import IslandAdminPage from './components/IslandAdminPage.vue';
import './island-workspace.css';
import { onMounted } from 'vue';
function focusMain() { document.getElementById('main')?.focus(); }
onMounted(async () => { await import('./compat/app.js'); });
</script>
<template>
  <a class="skip" href="#main" @click.prevent="focusMain">跳到主要内容</a>
  <SideNavigation />
  <div class="nav-scrim" id="nav-scrim" hidden></div>
  <div class="topbar" id="topbar" hidden><div class="topbar-path"><button class="icon-button" id="toggle-sidebar" type="button" aria-label="收起侧边栏" aria-controls="sidebar" aria-expanded="true"><Menu :size="18" aria-hidden="true" /></button><a class="topbar-brand" href="#home"><BrandLogo decorative />Libflow</a><span class="breadcrumb-divider" aria-hidden="true">/</span><strong id="breadcrumb">首页</strong></div><IslandEntries /></div>
  <main class="shell" id="main" tabindex="-1">
    <AuthEntry />
    <LibraryHome />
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
    <IslandWorkspace />
    <IslandAdminPage />
  </main>
  <footer class="shell footer" id="workspace-footer" hidden><span class="footer-brand"><BrandLogo decorative />Libflow</span><button class="quiet" id="rules" type="button">预约规则</button></footer>
  <SiteRegistration />
  <ApplicationDialog />
  <AiTaskDock />
  <div class="toast" id="toast" role="status" hidden></div>
</template>
