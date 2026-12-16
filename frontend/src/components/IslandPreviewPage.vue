<script setup lang="ts">
import {onMounted,onBeforeUnmount,ref} from 'vue';
import BrandLogo from './BrandLogo.vue';
import IslandScene from './IslandScene.vue';
import IslandControls from './IslandControls.vue';
import {createDeviceEnvironment,localTimeOfDay} from '../island/deviceEnvironment';
import {rendererDiagnostics} from '../island/sceneResources';
import type {IslandSceneProps} from '../island/types';
const state=ref<Required<Pick<IslandSceneProps,'weather'|'timeOfDay'|'autoRotate'|'interactive'|'paused'|'roaming'|'smoke'|'waterFlow'>>>({weather:'sunny',timeOfDay:localTimeOfDay(),autoRotate:false,interactive:true,paused:false,roaming:true,smoke:true,waterFlow:true});
const scene=ref<InstanceType<typeof IslandScene>>(),ready=ref(false);
const env=createDeviceEnvironment(state.value,async(coords,signal)=>{const token=sessionStorage.getItem('neichang-java-token');if(!token)throw new Error('请登录后同步天气');const r=await fetch('/api/island/weather',{method:'POST',signal,headers:{'Content-Type':'application/json',Authorization:'Bearer '+token},body:JSON.stringify(coords)});if(!r.ok)throw new Error('天气暂不可用');return (await r.json()).data;});
function capture(){const url=scene.value?.capture();if(url){const a=document.createElement('a');a.href=url;a.download='Lib庄园.png';a.click();}}
onMounted(()=>{void env.sync();(window as any).__libManorPreview={inspect:()=>({resources:rendererDiagnostics(),scene:scene.value?.inspect(),ready:ready.value})};});onBeforeUnmount(()=>{env.dispose();delete (window as any).__libManorPreview;});
</script>
<template><div class="island-preview-page"><header class="island-preview-header"><div><BrandLogo decorative/><h1>Lib庄园</h1></div><a class="quiet" href="/">返回 Libflow</a></header><main class="island-preview-stage"><IslandScene ref="scene" v-bind="state" @ready="ready=true" @disposed="ready=false"/><IslandControls v-model="state" :disabled="!ready" :weather-status="env.status.text" @manual-weather="env.manualWeather" @sync-weather="env.sync" @capture="capture"/></main></div></template>
<style scoped>.island-preview-page{height:100dvh;background:var(--paper);color:var(--accent-deep)}.island-preview-header{height:68px;display:flex;justify-content:space-between;align-items:center;padding:0 30px;border-bottom:1px solid var(--line)}.island-preview-header>div{display:flex;align-items:center;gap:15px}.island-preview-header img{width:30px;height:30px}.island-preview-header h1{font-family:var(--heading-font);font-size:24px;font-weight:550;margin:0}.island-preview-stage{height:calc(100dvh - 68px);width:100%}@media(max-width:600px){.island-preview-header{padding:0 16px}.island-preview-header h1{font-size:20px}}</style>
