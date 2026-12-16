<script setup lang="ts">
import {ref,onMounted,onBeforeUnmount,watch} from 'vue';
import {Sprout,SlidersHorizontal} from '@lucide/vue';
import {useSessionStore} from '../session';
const user=ref<{role:string}|null>(null),page=ref('');
function session(e:Event){const d=(e as CustomEvent).detail;user.value=d.user;page.value=d.page;}
watch(()=>useSessionStore().token,()=>user.value=null);
onMounted(()=>window.addEventListener('space:session',session));onBeforeUnmount(()=>window.removeEventListener('space:session',session));
</script>
<template><nav v-if="user" class="island-entries" aria-label="庄园入口"><a href="#manor" :aria-current="page==='manor'?'page':undefined"><Sprout :size="19"/><span>Lib庄园</span></a><a v-if="user.role==='admin'" href="#manor-admin" :aria-current="page==='manor-admin'?'page':undefined"><SlidersHorizontal :size="18"/><span>庄园管理</span></a></nav></template>
<style scoped>.island-entries{display:flex;align-items:center;gap:8px;flex-shrink:0}.island-entries a{display:flex;gap:7px;align-items:center;border:1px solid var(--line);border-radius:var(--radius);padding:8px 12px;color:var(--accent);font-size:14px;text-decoration:none}.island-entries a[aria-current=page],.island-entries a:hover{background:var(--paper-raised);border-color:var(--accent)}@media(max-width:650px){.island-entries{gap:5px}.island-entries a{padding:7px;font-size:13px;gap:4px}}</style>
