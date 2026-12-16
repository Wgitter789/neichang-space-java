<script setup lang="ts">
import {onMounted,onBeforeUnmount,ref,watch} from 'vue';
import {createIslandScene} from '../island/islandScene';
import {rendererDiagnostics} from '../island/sceneResources';
import type {IslandSceneProps} from '../island/types';
import {manorModel} from '../island/modelAsset';
import type {ModelTransfer} from '../island/modelTransfer';
const props=withDefaults(defineProps<IslandSceneProps>(),{weather:'sunny',timeOfDay:'day',autoRotate:false,interactive:true,paused:false,roaming:true,smoke:true,waterFlow:true,renderMode:'auto',modelUrl:manorModel.url,fallbackUrl:'/island/fallback.png'});
const emit=defineEmits<{ready:[value:unknown];error:[message:string];disposed:[value:unknown]}>();
const host=ref<HTMLElement>(),progress=ref(0),error=ref(''),ready=ref(false);
const transfer=ref<ModelTransfer>({phase:'download',receivedBytes:0,totalBytes:null});
function megabytes(bytes:number){return (bytes/1_000_000).toFixed(1);}
let instance:Awaited<ReturnType<typeof createIslandScene>>|undefined,abort:AbortController|undefined,generation=0,mounted=false;
function apply(){if(!instance)return;instance.setEnvironment({weather:props.weather,timeOfDay:props.timeOfDay});instance.setAutoRotate(props.autoRotate);instance.setInteractive(props.interactive);instance.setPaused(props.paused);instance.setRoaming(props.roaming);instance.setSmoke(props.smoke);instance.setWaterFlow(props.waterFlow);instance.setLevel(props.level,props.unlockedElements);}
function stop(){generation++;abort?.abort();abort=undefined;if(instance){const previous=instance.inspect();instance.dispose();instance=undefined;emit('disposed',{previous,...rendererDiagnostics()});}ready.value=false;}
async function start(){
  stop();progress.value=0;transfer.value={phase:'download',receivedBytes:0,totalBytes:null};error.value='';if(!mounted||props.renderMode==='fallback')return;
  const id=generation;const controller=new AbortController();abort=controller;
  try{
    const next=await createIslandScene(host.value!,{modelUrl:props.modelUrl,signal:controller.signal,onProgress:(n,details)=>{if(id===generation){progress.value=n;if(details)transfer.value=details;}},onContextLost:()=>{if(id===generation){error.value='三维画面暂不可用';ready.value=false;emit('error',error.value);}}});
    if(id!==generation||controller.signal.aborted){next.dispose();return;}
    instance=next;apply();ready.value=true;emit('ready',next.inspect());
  }catch(e){if(id!==generation||controller.signal.aborted)return;error.value='三维画面暂不可用';emit('error',e instanceof Error?e.message:String(e));}
}
watch(()=>[props.weather,props.timeOfDay,props.autoRotate,props.interactive,props.paused,props.roaming,props.smoke,props.waterFlow,props.level,props.unlockedElements],apply);
watch(()=>[props.modelUrl,props.renderMode],()=>{if(mounted)void start();});
onMounted(()=>{mounted=true;void start();});onBeforeUnmount(()=>{mounted=false;stop();});
defineExpose({inspect:()=>instance?.inspect()??{...rendererDiagnostics(),ready:false},capture:()=>instance?.capture(),view:(type:'island'|'animals')=>instance?.view(type),reload:start});
</script>
<template>
  <div class="lib-island" :aria-busy="!ready&&!error&&renderMode==='auto'">
    <div ref="host" class="lib-island-canvas"></div>
    <div v-if="error||renderMode==='fallback'" class="lib-island-fallback">
      <img :src="fallbackUrl" alt="Lib庄园完整场景预览" @error="($event.target as HTMLImageElement).style.display='none'">
      <div role="status"><p>{{error||'庄园静态预览'}}</p><button v-if="renderMode==='auto'" class="secondary" @click="start">重新加载</button></div>
    </div>
    <div v-else-if="!ready" class="lib-island-loading" role="status"><div>
      <p v-if="transfer.phase==='prepare'">正在准备三维场景…</p>
      <template v-else><p>正在下载 Lib庄园<template v-if="transfer.totalBytes"> · {{Math.min(100,Math.round(progress/.85*100))}}%</template></p>
      <p class="lib-island-transfer">{{megabytes(transfer.receivedBytes)}}<template v-if="transfer.totalBytes"> / {{megabytes(transfer.totalBytes)}}</template> MB</p>
      <small>首次加载需要下载场景资源，完成后会缓存到此浏览器。</small></template>
    </div></div>
    <slot :ready="ready"></slot>
  </div>
</template>
<style scoped>
.lib-island{position:relative;width:100%;height:100%;min-height:260px;overflow:hidden;background:linear-gradient(165deg,var(--sky-top,#94c7e8),var(--sky-bottom,#dee8db));isolation:isolate}
.lib-island-canvas{position:absolute;inset:0;touch-action:none}.lib-island-canvas :deep(canvas){display:block;width:100%;height:100%}
.lib-island-loading,.lib-island-fallback{position:absolute;inset:0;display:grid;place-items:center;color:var(--accent-deep,#243e33);font-size:16px}.lib-island-loading{background:#e0eae0ef}.lib-island-fallback img{width:100%;height:100%;object-fit:contain}.lib-island-fallback>div{position:absolute;bottom:24px;text-align:center;background:var(--surface,#fffef9);border:1px solid var(--line,#dedbd0);border-radius:var(--radius,7px);padding:10px 18px}.lib-island-fallback p{margin:0 0 8px}
.lib-island-loading{text-align:center;padding:24px}.lib-island-loading p{margin:6px 0}.lib-island-loading small{display:block;max-width:340px;font-size:13px;line-height:1.6;color:var(--muted,#535d51)}.lib-island-transfer{font-variant-numeric:tabular-nums}
</style>
