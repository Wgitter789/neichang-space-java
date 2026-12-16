<script setup lang="ts">
import {computed,onBeforeUnmount,onMounted,reactive,ref} from 'vue';
import {Minus,Plus,Move,LocateFixed,Sun,Cloud,CloudRain,CloudSun} from '@lucide/vue';
import {weatherPresets,timePresets} from '../island/environmentConfig';
import type {IslandSceneProps,WeatherState,TimeOfDay} from '../island/types';
const state=defineModel<Required<Pick<IslandSceneProps,'weather'|'timeOfDay'|'autoRotate'|'interactive'|'paused'|'roaming'|'smoke'|'waterFlow'>>>({required:true});
defineProps<{disabled?:boolean;weatherStatus?:string}>();const emit=defineEmits<{capture:[];manualWeather:[];syncWeather:[]}>();
const panel=ref<HTMLElement>(),collapsed=ref(false),box=reactive({x:0,y:0,w:270,h:365});
const icons={sunny:Sun,cloudy:Cloud,lightRain:CloudRain,afterRain:CloudSun};
const style=computed(()=>({left:box.x+'px',top:box.y+'px',width:box.w+'px',height:collapsed.value?'54px':box.h+'px'}));
let end:(()=>void)|undefined;
function fit(){box.w=Math.min(Math.max(220,box.w),innerWidth-16);box.h=Math.min(Math.max(210,box.h),innerHeight-100);box.x=Math.max(8,Math.min(innerWidth-box.w-8,box.x));box.y=Math.max(72,Math.min(innerHeight-(collapsed.value?54:box.h)-8,box.y));}
function dock(){box.x=innerWidth-294;box.y=innerWidth<600?innerHeight-80:86;box.h=Math.min(365,innerHeight-110);fit();}
function drag(e:PointerEvent,resize=false){if(e.button!==0||(!resize&&(e.target as HTMLElement).closest('button')))return;e.preventDefault();end?.();const a={...box},x=e.clientX,y=e.clientY;
  const move=(p:PointerEvent)=>{if(resize){box.w=a.w+p.clientX-x;box.h=a.h+p.clientY-y;}else{box.x=a.x+p.clientX-x;box.y=a.y+p.clientY-y;}fit();};
  const finish=()=>{window.removeEventListener('pointermove',move);window.removeEventListener('pointerup',finish);window.removeEventListener('pointercancel',finish);end=undefined;};window.addEventListener('pointermove',move);window.addEventListener('pointerup',finish);window.addEventListener('pointercancel',finish);end=finish;
}
function key(e:KeyboardEvent){if(e.target!==e.currentTarget)return;const v:Record<string,number[]>={ArrowLeft:[-20,0],ArrowRight:[20,0],ArrowUp:[0,-20],ArrowDown:[0,20]};if(v[e.key]){e.preventDefault();box.x+=v[e.key][0];box.y+=v[e.key][1];fit();}}
function responsiveFit(){if(innerWidth<600){collapsed.value=true;box.y=innerHeight-80;}fit();}
onMounted(()=>{dock();responsiveFit();window.addEventListener('resize',responsiveFit);});onBeforeUnmount(()=>{end?.();window.removeEventListener('resize',responsiveFit);});
</script>
<template>
  <aside ref="panel" class="island-controls" :style="style" aria-label="Lib庄园控制栏">
    <header tabindex="0" aria-label="移动控制栏，支持方向键" @pointerdown="drag" @keydown="key"><Move :size="16"/><strong>庄园控制</strong><button class="quiet icon-button" aria-label="控制栏回到右侧" @click="dock"><LocateFixed :size="17"/></button><button class="quiet icon-button" :aria-label="collapsed?'展开控制栏':'收起控制栏'" :aria-expanded="!collapsed" @click="collapsed=!collapsed;fit()"><Plus v-if="collapsed" :size="18"/><Minus v-else :size="18"/></button></header>
    <div v-show="!collapsed" class="island-controls-body">
      <slot name="preview"></slot>
      <fieldset><legend>天气</legend><div class="island-weather"><button v-for="(p,k) in weatherPresets" :key="k" class="secondary" :aria-pressed="state.weather===k" @click="state.weather=k as WeatherState;emit('manualWeather')"><component :is="icons[k]" :size="17"/>{{p.label}}</button></div><p v-if="weatherStatus" class="weather-status">{{weatherStatus}}</p><button v-if="weatherStatus" class="quiet weather-sync" @click="emit('syncWeather')">同步本地天气</button><a v-if="weatherStatus?.includes('已同步')" class="weather-credit" href="https://open-meteo.com/" target="_blank" rel="noopener noreferrer">Open-Meteo</a></fieldset>
      <fieldset><legend>时段</legend><div class="island-time"><button v-for="(p,k) in timePresets" :key="k" class="secondary" :aria-pressed="state.timeOfDay===k" @click="state.timeOfDay=k as TimeOfDay">{{p.label}}</button></div></fieldset>
      <fieldset class="island-switches" :disabled="disabled"><label><input v-model="state.autoRotate" type="checkbox">缓慢环绕</label></fieldset>
      <button class="quiet" :disabled="disabled" @click="emit('capture')">保存画面</button>
    </div>
    <button v-if="!collapsed" class="island-resize" aria-label="调整控制栏大小" @pointerdown="drag($event,true)" @keydown.right.prevent="box.w+=20;fit()" @keydown.down.prevent="box.h+=20;fit()" @keydown.left.prevent="box.w-=20;fit()" @keydown.up.prevent="box.h-=20;fit()">◢</button>
  </aside>
</template>
<style scoped>
.island-controls{position:fixed;z-index:30;background:var(--surface);color:var(--accent-deep);border:1px solid var(--line);border-radius:var(--radius);overflow:hidden;display:flex;flex-direction:column;box-shadow:0 8px 25px #223c3612}.island-controls header{display:flex;align-items:center;gap:8px;flex-shrink:0;height:53px;border-bottom:1px solid var(--line);padding:8px 12px;cursor:grab;touch-action:none;user-select:none}.island-controls strong{flex:1;font-size:15px;font-weight:550}.island-controls button{font-size:14px;min-height:36px}.island-controls .icon-button{padding:5px;min-width:28px;min-height:28px;width:28px;height:28px}.island-controls-body{overflow-y:auto;overscroll-behavior:contain;min-height:0;padding:18px;scrollbar-width:thin}.island-controls fieldset{border:0;padding:0;margin:0 0 22px;min-width:0}.island-controls legend{font-size:14px;margin-bottom:10px;font-weight:550}.island-weather{display:grid;grid-template-columns:1fr 1fr;gap:7px}.island-weather button{display:flex;align-items:center;justify-content:center;gap:7px;padding:9px}.island-time{display:flex;gap:5px}.island-time button{flex:1;padding:8px 3px}.island-controls button[aria-pressed=true]{background:var(--accent);color:var(--surface);border-color:var(--accent)}.island-switches label{display:flex;align-items:center;gap:9px;font-size:14px;margin-bottom:12px}.island-switches input{width:15px;height:15px;accent-color:var(--accent);margin:0}.island-control-actions{display:grid;grid-template-columns:1fr 1fr;gap:8px}.island-control-actions button{padding:8px 3px}.island-resize{position:absolute;right:0;bottom:0;width:22px;height:22px!important;min-height:22px!important;padding:0;border:0;background:transparent;color:var(--muted);cursor:nwse-resize;touch-action:none}
</style>
<style scoped>
/* Use Libflow's shared typography for native fieldsets as well as buttons. */
.island-controls{font:400 14px/1.5 var(--sans-font);letter-spacing:normal}
.island-controls strong{font:650 18px/1.3 var(--heading-font)}
.island-controls :is(button,input,legend,label,a,p){font-family:var(--sans-font);letter-spacing:normal;line-height:1.5}
.island-controls button{font-weight:550}
.island-controls .weather-credit{display:inline-block;margin-left:12px;color:var(--muted);font-size:14px}
</style>
