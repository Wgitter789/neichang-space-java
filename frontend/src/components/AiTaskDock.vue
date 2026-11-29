<script setup lang="ts">
import {computed, onMounted, onUnmounted, reactive, ref, watch} from 'vue';
import {aiState, aiTasks, restoreAgent, syncAiSession, taskLabels} from '../aiTasks';
import {clampDock} from '../aiTaskState';
const panel=ref<HTMLElement|null>(null),collapsed=ref(false);
const box=reactive({x:0,y:0,width:352,height:260});
const tasks=computed(()=>Object.values(aiState.tasks).filter(task=>task.status!=='idle'&&(task.floating||aiState.page!==task.page)));
const title=(kind:string)=>kind==='admin'?'运营分析':'图书推荐';
function fit(){const fitted=clampDock(box.x,box.y,box.width,collapsed.value?62:box.height,window.innerWidth,window.innerHeight);if(collapsed.value){box.x=fitted.x;box.y=fitted.y;box.width=fitted.width;}else Object.assign(box,fitted);}
function resetPosition(){Object.assign(box,{x:window.innerWidth-376,y:window.innerHeight-292,width:352,height:260});collapsed.value=false;fit();}
let stopPointer:(()=>void)|null=null;
function move(event:PointerEvent,resize=false){
  if(event.button!==0||(!resize&&(event.target as HTMLElement).closest('button')))return;
  event.preventDefault();stopPointer?.();
  const origin={...box},x=event.clientX,y=event.clientY;
  const update=(e:PointerEvent)=>{Object.assign(box,clampDock(resize?origin.x:origin.x+e.clientX-x,resize?origin.y:origin.y+e.clientY-y,resize?origin.width+e.clientX-x:origin.width,resize?origin.height+e.clientY-y:origin.height,window.innerWidth,window.innerHeight));};
  const finish=()=>{window.removeEventListener('pointermove',update);window.removeEventListener('pointerup',finish);window.removeEventListener('pointercancel',finish);stopPointer=null;};
  window.addEventListener('pointermove',update);window.addEventListener('pointerup',finish);window.addEventListener('pointercancel',finish);stopPointer=finish;
}
function keyboardMove(e:KeyboardEvent){
  const delta:Record<string,number[]>={ArrowLeft:[-20,0],ArrowRight:[20,0],ArrowUp:[0,-20],ArrowDown:[0,20]};
  if(!delta[e.key]||e.target!==e.currentTarget)return;e.preventDefault();
  box.x+=delta[e.key][0];box.y+=delta[e.key][1];fit();
}
function toggle(){collapsed.value=!collapsed.value;fit();}
function session(event:Event){syncAiSession((event as CustomEvent).detail);}
watch(()=>aiState.owner,()=>{stopPointer?.();resetPosition();});
watch(()=>tasks.value.length,(count,old)=>{if(count&&!old)fit();});
onMounted(()=>{resetPosition();window.addEventListener('space:session',session);window.addEventListener('resize',fit);window.addEventListener('beforeunload',aiTasks.suspend);window.addEventListener('pagehide',aiTasks.suspend);window.addEventListener('pageshow',aiTasks.resume);});
onUnmounted(()=>{stopPointer?.();window.removeEventListener('space:session',session);window.removeEventListener('resize',fit);window.removeEventListener('beforeunload',aiTasks.suspend);window.removeEventListener('pagehide',aiTasks.suspend);window.removeEventListener('pageshow',aiTasks.resume);});
</script>
<template>
  <aside v-if="tasks.length&&aiState.owner!==null" ref="panel" class="ai-task-dock" :class="{'is-collapsed':collapsed}" aria-label="Agent 任务小窗" :style="{left:box.x+'px',top:box.y+'px',width:box.width+'px',height:collapsed?'62px':box.height+'px'}" data-vue-busy>
    <header class="ai-dock-handle" tabindex="0" aria-label="拖动任务小窗，或使用方向键移动" @pointerdown="move($event)" @keydown="keyboardMove">
      <strong>Agent 任务 <span>{{tasks.length}}</span></strong>
      <button class="quiet" type="button" :aria-label="collapsed?'展开任务小窗':'收起任务小窗'" @click="toggle">{{collapsed?'展开':'收起'}}</button>
    </header>
    <div v-if="!collapsed" class="ai-dock-body">
      <article v-for="task in tasks" :key="task.kind" class="ai-dock-task" :aria-label="title(task.kind)+'任务'">
        <div class="ai-result-heading"><strong>{{title(task.kind)}}</strong><span class="ai-badge" role="status">{{taskLabels[task.status]}}</span></div>
        <p class="ai-dock-question">{{task.label}}</p>
        <p v-if="task.status==='running'" class="ai-muted">请求仍在处理，可继续使用其他页面。</p>
        <p v-else-if="task.error" class="ai-muted">{{task.error}}</p>
        <p v-else-if="task.result?.summary" class="ai-muted">{{task.result.summary}}</p>
        <p v-else-if="task.result?.items" class="ai-muted">已返回 {{task.result.items.length}} 本图书，展开查看推荐理由。</p>
        <div class="actions"><button class="secondary" type="button" @click="restoreAgent(task.kind)">放大查看</button><button v-if="task.status==='running'" class="quiet" type="button" @click="aiTasks.cancel(task.kind)">取消</button><button v-if="task.status==='error'||task.status==='cancelled'" class="quiet" type="button" @click="aiTasks.retry(task.kind)">重试</button><button v-if="task.status!=='running'" class="quiet" type="button" @click="aiTasks.dismiss(task.kind)">关闭</button></div>
      </article>
    </div>
    <button v-if="!collapsed" class="ai-dock-resize" type="button" aria-label="调整任务小窗大小" @pointerdown="move($event,true)" @keydown.right.prevent="box.width+=20;fit()" @keydown.down.prevent="box.height+=20;fit()" @keydown.left.prevent="box.width-=20;fit()" @keydown.up.prevent="box.height-=20;fit()">◢</button>
  </aside>
</template>
