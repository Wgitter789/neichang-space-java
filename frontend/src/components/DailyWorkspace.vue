<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted } from 'vue';
import { request } from '../api';
type Row = Record<string, any>;
const page=ref(''), user=ref<Row|null>(null), loading=ref(false), busy=ref(false), error=ref(''), notice=ref('');
const inbox=ref<Row[]>([]), total=ref(0), current=ref(1), todos=ref<Row>({}), events=ref<Row[]>([]), staff=ref<Row[]>([]), resources=ref<Row[]>([]);
const day=ref(new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(new Date()));
const draft=ref({scopeType:'all',scopeId:'*',kind:'CLOSE',startTime:'09:00',endTime:'10:00',reason:'',force:false});
const affected=ref<Row[]>([]);
const labels:Record<string,string>={'space.manage':'空间管理','library.manage':'馆藏管理','forum.moderate':'论坛审核','support.manage':'工单处理','reports.view':'运营报告'};
const can=(p:string)=>user.value?.role==='admin'||user.value?.permissions?.includes(p);
const floors=computed(()=>[...new Set(resources.value.map(r=>r.floorId))]);
const active=computed(()=>!!user.value&&['operations','calendar'].includes(page.value));
const date=(s:any)=>s?new Date(s).toLocaleString('zh-CN',{hour12:false}):'—';
const iso=(time:string)=>new Date(day.value+'T'+time+':00+08:00').toISOString();
async function load(){if(!active.value)return;loading.value=true;error.value='';try{if(page.value==='operations'){const [a,b]=await Promise.all([request<Row>('space/notifications?page='+current.value),request<Row>('space/todos')]);inbox.value=a.list;total.value=a.total;todos.value=b;if(user.value?.role==='admin')staff.value=await request<Row[]>('space/staff');}else{[events.value,resources.value]=await Promise.all([request<Row[]>('space/calendar?'+new URLSearchParams({startTime:iso('00:00'),endTime:new Date(Date.parse(iso('00:00'))+86400000).toISOString()})),request<Row[]>('space/resources')]);}}catch(e){error.value=(e as Error).message;}finally{loading.value=false;}}
async function mutate(path:string,body:unknown={},key?:string){if(busy.value)return;busy.value=true;error.value='';notice.value='';try{await request(path,body,undefined,key?{'Idempotency-Key':key}:{});notice.value='操作已完成';await load();}catch(e){error.value=(e as Error).message;}finally{busy.value=false;}}
let calendarKey=crypto.randomUUID();
function changeDay(){calendarKey=crypto.randomUUID();void load();}
async function publish(){const body={...draft.value,startTime:iso(draft.value.startTime),endTime:iso(draft.value.endTime)};try{const result=await request<Row>('space/calendar/preview',body);affected.value=result.affected;if(affected.value.length&&!draft.value.force){error.value='请先核对以下受影响预约，再勾选确认处理。';return;}}catch(e){error.value=(e as Error).message;return;}await mutate('space/calendar',body,calendarKey);if(!error.value){calendarKey=crypto.randomUUID();draft.value.reason='';draft.value.force=false;affected.value=[];}}
function session(e:Event){const d=(e as CustomEvent).detail;user.value=d.user;page.value=d.page;void load();}
onMounted(()=>window.addEventListener('space:session',session));onUnmounted(()=>window.removeEventListener('space:session',session));
</script>
<template>
<section v-if="active" class="operations-page">
 <header class="page-heading"><div><p class="eyebrow">{{page==='operations'?'保持同步':'到馆前，先看开放安排'}}</p><h1>{{page==='operations'?'通知与待办':'开放日历'}}</h1><p>{{page==='operations'?'预约、取书与处理进度，集中查看。':'日常开放时间沿用各楼层规则，以下显示临时调整。'}}</p></div><button class="quiet" :disabled="loading" @click="load">刷新</button></header>
 <p v-if="error" class="status-message" role="alert">{{error}}</p><p v-if="notice" role="status">{{notice}}</p>
 <div v-if="loading" class="operations-skeleton" aria-label="正在读取"><i/><i/><i/></div>
 <template v-else-if="page==='operations'">
  <div class="operations-grid"><div><h2>消息 <small>{{todos.unread||0}} 条未读</small></h2><p v-if="!inbox.length" class="empty-note">暂无通知，新的预约和处理结果会出现在这里。</p><article v-for="item in inbox" :key="item.id" class="operation-row" :class="{unread:!item.readAt}"><div><strong>{{item.title}}</strong><p>{{item.body}}</p><small>{{date(item.createdAt)}}</small></div><div class="actions"><a :href="item.href" class="quiet">查看</a><button v-if="!item.readAt" class="quiet" :disabled="busy" @click="mutate('space/notifications/'+item.id+'/read')">标为已读</button></div></article><div v-if="total>10" class="actions"><button class="quiet" :disabled="current<=1" @click="current--;load()">上一页</button><span>{{current}} / {{Math.ceil(total/10)}}</span><button class="quiet" :disabled="current*10>=total" @click="current++;load()">下一页</button></div></div>
  <aside class="operations-panel"><h2>接下来</h2><p v-if="!todos.bookings?.length&&!todos.loans?.length" class="empty-note">当前没有待办理事项。</p><a v-for="item in todos.bookings" :key="item.id" href="#mine" class="todo-item"><strong>{{item.resourceId}}</strong><span>{{date(item.start)}} · 查看预约</span></a><a v-for="item in todos.loans" :key="item.id" href="#library" class="todo-item"><strong>{{item.title}}</strong><span>{{item.status==='requested'?'待取书':'待归还'}} · {{date(item.dueAt||item.pickupBy)}}</span></a></aside></div>
  <details v-if="user?.role==='admin'" class="operations-panel"><summary>工作人员授权</summary><p>按工作职责授予权限，系统管理员保留完整管理权限。</p><form v-for="person in staff.filter(s=>s.role!=='admin')" :key="person.id" class="operation-row" @submit.prevent="mutate('space/staff/'+person.id+'/permissions',{permissions:person.permissions})"><div><strong>{{person.name}}</strong><small> · {{person.account}}</small><div class="permission-list"><label v-for="(label,p) in labels" :key="p"><input type="checkbox" :value="p" v-model="person.permissions">{{label}}</label></div></div><button class="secondary" :disabled="busy">保存授权</button></form></details>
 </template>
 <template v-else>
  <label class="date-filter">查看日期<input type="date" v-model="day" @change="changeDay" required></label>
  <div class="operations-grid"><div><h2>临时开放安排</h2><p v-if="!events.length" class="empty-note">这一天没有临时调整，按楼层常规时间开放。</p><article v-for="item in events" :key="item.id" class="operation-row"><div><span class="badge" :class="item.kind==='CLOSE'?'cancelled':'booked'">{{item.kind==='CLOSE'?'暂停开放':'特别开放'}}</span><h3>{{item.scopeType==='all'?'全馆':item.scopeId}}</h3><p>{{date(item.startTime)}} — {{date(item.endTime)}}</p><p>{{item.reason}}</p></div><button v-if="can('space.manage')" class="quiet" :disabled="busy" @click="mutate('space/calendar/'+item.id+'/disable')">撤销</button></article></div>
  <form v-if="can('space.manage')" class="operations-panel operations-form" @submit.prevent="publish"><h2>发布安排</h2><label>范围<select v-model="draft.scopeType" @change="draft.scopeId=draft.scopeType==='all'?'*':draft.scopeType==='floor'?floors[0]||'':resources[0]?.id||''"><option value="all">全馆</option><option value="floor">楼层</option><option value="resource">指定位置</option></select></label><label v-if="draft.scopeType!=='all'">位置<select v-model="draft.scopeId"><template v-if="draft.scopeType==='floor'"><option v-for="id in floors" :key="id" :value="id">{{id}}</option></template><template v-else><option v-for="r in resources" :key="r.id" :value="r.id">{{r.floorId}} · {{r.code}}</option></template></select></label><label>类型<select v-model="draft.kind"><option value="CLOSE">暂停开放</option><option value="OPEN_WINDOW">调整当日开放窗口</option></select></label><div class="operations-grid time-pair"><label>开始<input type="time" v-model="draft.startTime" required></label><label>结束<input type="time" v-model="draft.endTime" required></label></div><label>原因<textarea v-model="draft.reason" maxlength="200" required placeholder="会随通知发送给受影响的读者"/></label><div v-if="affected.length"><strong>受影响预约 {{affected.length}} 条</strong><p v-for="b in affected" :key="b.id">{{b.name}} · {{b.resourceId}} · {{date(b.startTime)}}</p></div><label class="check-line"><input type="checkbox" v-model="draft.force">确认取消或结束该范围内冲突预约</label><small>存在冲突时默认拒绝发布，原预约将保留。</small><button class="primary" :disabled="busy">{{busy?'正在发布…':'发布安排'}}</button></form></div>
 </template>
</section>
</template>

