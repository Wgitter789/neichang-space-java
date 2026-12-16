<script setup lang="ts">
import {computed,defineAsyncComponent,onMounted,onBeforeUnmount,ref,watch} from 'vue';
import IslandControls from './IslandControls.vue';
import {request} from '../api';
import {useSessionStore} from '../session';
import {createDeviceEnvironment,localTimeOfDay} from '../island/deviceEnvironment';
import type {IslandProgress} from '../island/progress';
import type {IslandSceneProps} from '../island/types';
const IslandScene=defineAsyncComponent(()=>import('./IslandScene.vue'));
const current=ref<{page:string;user:{id:number;role:string}|null}>({page:'',user:null});
const active=ref(false),ready=ref(false),busy=ref(false),error=ref(''),notice=ref(''),progress=ref<IslandProgress|null>(null);
const scene=ref<InstanceType<typeof import('./IslandScene.vue').default>>();
const previewLevel=ref<number|null>(null),previewLevels=ref<Record<string,string[]>>({}),previewError=ref('');
const shownLevel=computed(()=>previewLevel.value??progress.value?.level);
const shownElements=computed(()=>previewLevel.value===null?(progress.value?.unlockedElements??['Island']):(previewLevels.value[String(previewLevel.value)]??['Island']));
const state=ref<Required<Pick<IslandSceneProps,'weather'|'timeOfDay'|'autoRotate'|'interactive'|'paused'|'roaming'|'smoke'|'waterFlow'>>>({weather:'sunny',timeOfDay:localTimeOfDay(),autoRotate:false,interactive:true,paused:false,roaming:true,smoke:true,waterFlow:true});
let cancel:AbortController|undefined,epoch=0,env:ReturnType<typeof createDeviceEnvironment>|undefined,interval:ReturnType<typeof setInterval>|undefined;
const weatherText=ref('尚未获取本地天气');let stopWeather:(()=>void)|undefined;
function leave(){epoch++;cancel?.abort();cancel=undefined;env?.dispose();env=undefined;stopWeather?.();stopWeather=undefined;if(interval)clearInterval(interval);interval=undefined;progress.value=null;previewLevel.value=null;previewLevels.value={};previewError.value='';notice.value='';error.value='';busy.value=false;ready.value=false;}
async function loadPreview(){if(current.value.user?.role!=='admin')return;const own=epoch;try{const result=await request<{levels:Record<string,string[]>}>('admin/islands/preview-levels',undefined,cancel?.signal);if(own===epoch)previewLevels.value=result.levels;}catch(e){if(own===epoch)previewError.value='等级预览暂不可用';}}
function preview(event:Event){const n=Number((event.target as HTMLInputElement).value);if(previewLevels.value[String(n)])previewLevel.value=n;}
async function load(silent=false){
  if(!active.value||busy.value)return;busy.value=true;const own=epoch;cancel=new AbortController();if(!silent)error.value='';
  try{const next=await request<IslandProgress>('island/sync',{},cancel.signal);if(own!==epoch)return;const old=progress.value;if(old&&next.level>old.level)notice.value='Lib庄园升至 '+next.level+' 级';progress.value=next;error.value='';}
  catch(e){if(own===epoch&&!(e instanceof DOMException&&e.name==='AbortError'))error.value=(e as Error).message;}
  finally{if(own===epoch)busy.value=false;}
}
function enter(){
  state.value={weather:'sunny',timeOfDay:localTimeOfDay(),autoRotate:false,interactive:true,paused:false,roaming:true,smoke:true,waterFlow:true};
  env=createDeviceEnvironment(state.value,(coords,signal)=>request('island/weather',coords,signal));
  stopWeather=watch(()=>env?.status.text,v=>weatherText.value=v??'尚未获取本地天气',{immediate:true});void env.sync();void load();void loadPreview();interval=setInterval(()=>{if(!document.hidden)void load(true);},30000);
}
function session(e:Event){const next=(e as CustomEvent).detail;const was=active.value,changed=next.user?.id!==current.value.user?.id;current.value=next;const enabled=next.page==='manor'&&!!next.user;if(!enabled||changed){leave();active.value=false;}if(enabled&&(!was||changed)){active.value=true;enter();}}
function save(){const url=scene.value?.capture();if(url){const a=document.createElement('a');a.href=url;a.download='Lib庄园.png';a.click();}}
const sessionStore=useSessionStore();watch(()=>sessionStore.token,()=>{leave();active.value=false;});
onMounted(()=>window.addEventListener('space:session',session));onBeforeUnmount(()=>{window.removeEventListener('space:session',session);leave();});
</script>
<template>
  <section v-if="active" class="manor-workspace" aria-label="Lib庄园">
    <header class="manor-progress"><div><h1>Lib庄园</h1><template v-if="progress"><span class="manor-level">Lv.{{progress.level}}</span><span>{{progress.experience}} 经验</span><div class="manor-progress-track" role="progressbar" aria-label="等级成长进度" :aria-valuenow="Math.round(progress.progress*100)" aria-valuemin="0" aria-valuemax="100"><i :style="{width:progress.progress*100+'%'}"></i></div><span>{{progress.nextLevelExperience===null?'已达最高等级':'距下一级 '+Math.max(0,progress.nextLevelExperience-progress.experience)+' 经验'}}</span></template></div><button class="quiet" :disabled="busy" @click="load()">更新成长</button></header>
    <p v-if="error" class="status-message" role="alert">{{error}}</p><p v-if="notice" role="status">{{notice}}</p>
    <div class="manor-stage"><IslandScene ref="scene" v-bind="state" :level="shownLevel" :unlocked-elements="shownElements" @ready="ready=true" @disposed="ready=false"/></div>
    <IslandControls v-model="state" :disabled="!ready" :weather-status="weatherText" @manual-weather="env?.manualWeather()" @sync-weather="env?.sync()" @capture="save">
      <template v-if="current.user?.role==='admin'" #preview><fieldset class="manor-preview"><legend>等级预览 <output>Lv.{{shownLevel??1}}</output></legend><input type="range" min="1" max="20" step="1" :value="shownLevel??1" :disabled="!ready||!previewLevels['1']" aria-label="庄园等级预览" @input="preview"><button v-if="previewLevel!==null" class="quiet" @click="previewLevel=null">退出预览</button><p v-if="previewError" role="status">{{previewError}}</p></fieldset></template>
    </IslandControls>
    <footer class="manor-summary"><template v-if="progress"><span>{{progress.checkInDays}} 天有效打卡</span><span>连续 {{progress.streak}} 天</span><span>{{progress.qualifiedActivities}} 次有效活动</span></template><a href="#mine">自习记录</a><a href="#library/loans">借还记录</a></footer>
  </section>
</template>
<style scoped>
.manor-workspace{min-width:0}.manor-progress{display:flex;justify-content:space-between;align-items:center;gap:14px}.manor-progress>div{display:flex;align-items:center;gap:16px;flex-wrap:wrap}.manor-progress h1{font-family:var(--heading-font);font-size:28px;font-weight:550;margin:0}.manor-progress span{font-size:14px}.manor-level{color:var(--accent);font-weight:650}.manor-progress-track{width:140px;height:6px;border-radius:8px;background:var(--paper-raised);overflow:hidden}.manor-progress-track i{display:block;height:100%;background:var(--accent);transition:width .5s}.manor-stage{height:max(460px,calc(100dvh - 240px));min-height:350px;margin-top:18px;border:1px solid var(--line);border-radius:var(--radius);overflow:hidden}.manor-summary{display:flex;gap:20px;align-items:center;flex-wrap:wrap;font-size:14px;margin-top:15px;color:var(--muted)}.manor-summary a{color:var(--accent)}@media(max-width:650px){.manor-progress>div{gap:10px}.manor-progress h1{font-size:23px}.manor-stage{height:calc(100dvh - 240px);min-height:380px}.manor-summary{gap:12px}}
</style>
<style scoped>.manor-preview{margin:0 0 22px;padding:0;border:0;min-width:0}.manor-preview legend{font:550 14px/1.5 var(--sans-font);margin-bottom:10px}.manor-preview output{margin-left:12px;color:var(--accent)}.manor-preview input{width:100%;accent-color:var(--accent);cursor:ew-resize}.manor-preview button{font:550 14px/1.5 var(--sans-font);padding:6px 0}.manor-preview p{font-size:14px;color:var(--muted)}</style>
