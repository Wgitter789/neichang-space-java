<script setup lang="ts">
import OperationsCharts from './OperationsCharts.vue';
import {ref,computed,onMounted,onUnmounted} from 'vue';
import {aiState,aiTasks,syncAiSession} from '../aiTasks';
import {useSessionStore} from '../session';
type Row=Record<string,any>;
const active=ref(false),question=ref('最近一个月图书借阅和空间预约分别有什么变化？');
const task=computed(()=>aiState.tasks.admin),busy=computed(()=>task.value.status==='running'),error=computed(()=>task.value.error),result=computed(()=>task.value.result);
const domain=ref('integrated'),days=ref(30),spaceType=ref('all');
let ownerKey='';
const examples=['最近一个月哪些图书分类借阅最多？','最近一周哪些自习区的预约计划覆盖率偏低？','最近一个月哪些研讨间未签到率较高？','最近一个月图书借阅用户和空间签到用户的交叉比例如何？'];
const at=(value:string)=>new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false});
const value=(v:unknown)=>v===null||v===undefined?'—':typeof v==='boolean'?(v?'是':'否'):typeof v==='number'?new Intl.NumberFormat('zh-CN',{maximumFractionDigits:2}).format(v):String(v);
async function run(ai:boolean){
  const plan={domain:domain.value,days:days.value,spaceType:spaceType.value,comparison:true};
  await aiTasks.run('admin',ai?'ai/admin/analysis':'ai/admin/statistics',ai?{question:question.value,context:result.value?.plan,fallbackPlan:plan}:plan,ai?question.value:'固定条件运营统计');
}
function download(){if(!result.value)return;const url=URL.createObjectURL(new Blob([JSON.stringify(result.value,null,2)],{type:'application/json;charset=utf-8'}));const a=document.createElement('a');a.href=url;a.download='智能运营分析.json';a.click();setTimeout(()=>URL.revokeObjectURL(url),1000);}
function session(e:Event){const d=(e as CustomEvent).detail;syncAiSession(d);const key=useSessionStore().token;if(ownerKey!==key){ownerKey=key;question.value='最近一个月图书借阅和空间预约分别有什么变化？';domain.value='integrated';days.value=30;spaceType.value='all';}active.value=d.page==='reports'&&aiState.adminAllowed;}
onMounted(()=>window.addEventListener('space:session',session));onUnmounted(()=>window.removeEventListener('space:session',session));
</script>

<template><section v-if="active&&!task.floating" class="operations-page ai-workspace" data-vue-busy aria-labelledby="ai-admin-title">
  <div class="ai-panel"><div class="ai-result-heading"><h2 id="ai-admin-title" tabindex="-1">智能运营分析</h2><button v-if="task.status!=='idle'" type="button" class="quiet" @click="task.floating=true">收起为小窗</button></div><p class="ai-muted">用自然语言提出问题，或选择固定条件查询。统计值由业务后端计算。</p>
    <div class="ai-examples"><button v-for="s in examples" :key="s" type="button" class="quiet" :disabled="busy" @click="question=s">{{s}}</button></div>
    <form @submit.prevent="run(true)"><label class="ai-label" for="ai-question">分析问题</label><textarea id="ai-question" v-model="question" rows="3" maxlength="1200" required placeholder="例如：最近一周哪些自习区预约计划覆盖率偏低？"></textarea>
      <div class="actions ai-actions"><button class="primary" :disabled="busy">{{busy?'正在分析…':'开始分析'}}</button><button type="button" class="quiet" @click="aiTasks.cancel('admin')" v-if="busy">取消</button><button type="button" class="quiet" :disabled="busy||!result" @click="download">导出分析</button></div>
    </form>
    <details class="ai-options"><summary>固定统计条件与不可用时的备用条件</summary><div class="actions ai-actions"><label>领域<select v-model="domain"><option value="integrated">综合运营</option><option value="book">图书借阅</option><option value="space">学习空间</option><option value="users">用户群体</option></select></label><label>最近完整天数<input type="number" min="1" max="90" v-model.number="days"></label><label>空间类型<select v-model="spaceType"><option value="all">全部，分类型比较</option><option value="seat">自习区</option><option value="room">研讨间</option></select></label><button type="button" class="secondary" :disabled="busy" @click="run(false)">查询固定统计</button></div></details>
    <p v-if="busy" role="status" class="ai-muted">请求正在处理，切换页面后可在任务小窗中查看状态。</p><p v-if="error" role="alert" class="status-message">{{error}}</p>
  </div>
  <template v-if="result"><div class="ai-panel"><div class="ai-result-heading"><h3>分析结果</h3><span class="ai-badge">{{result.status==='degraded'?'固定条件备用结果':result.status==='summary_unavailable'?'统计已完成，AI 建议不可用':'统计已完成'}}</span></div><p v-if="result.plan" class="ai-muted">{{at(result.plan.startTime)}} 至 {{at(result.plan.endTime)}}（结束时刻不含，上海时间）</p><p>{{result.summary}}</p><div class="ai-metrics"><article v-for="m in result.metrics" :key="m.id"><span>{{m.label}}</span><strong>{{value(m.value)}}<small>{{m.unit}}</small></strong><p v-if="m.previous!==null">上期 {{value(m.previous)}}<span v-if="m.changePercent!==null"> · {{m.changePercent>0?'+':''}}{{value(m.changePercent)}}%</span></p></article></div></div>
    <section v-if="result.diagnostics?.length" class="ai-panel">
      <h3>运营诊断与复核</h3>
      <p class="ai-muted">阈值用于筛查，签到记录只能估算使用时长。</p>
      <article v-for="finding in result.diagnostics" :key="finding.title" class="ai-insight">
        <strong>{{ finding.title }}</strong>
        <p>{{ finding.detail }}</p>
        <p>{{ finding.action }}</p>
        <p class="ai-muted">效果复核 · {{ finding.review }}</p>
        <details>
          <summary>查看判断依据</summary>
          <p>{{ result.policies[finding.source][0] }} · {{ result.policies[finding.source][1] }}</p>
          <small>{{ finding.evidenceRefs.join('、') }}</small>
        </details>
      </article>
      <details v-if="result.guidance?.length">
        <summary>相关管理指引与案例</summary>
        <p v-for="entry in result.guidance" :key="entry.title">{{ entry.title }} · {{ entry.guidance }}</p>
      </details>
    </section>
    <OperationsCharts :charts="result.chartData || []" />
    <section class="ai-panel" v-if="result.insights?.length"><h3>分析发现与建议</h3><article v-for="(insight,i) in result.insights" :key="i" class="ai-insight"><span class="ai-badge" v-if="insight.kind==='suggestion'">待验证建议</span><p>{{insight.text}}</p><small>依据 {{insight.evidenceRefs?.join('、')}}</small></article></section>
    <details class="ai-panel"><summary>查看统计明细与依据</summary><section v-for="table in result.tableData" :key="table.id" class="report-section"><h3>{{table.title}}</h3><div class="table-scroll"><table class="operation-table"><thead><tr><th v-for="(label,key) in table.columns" :key="key">{{label}}</th></tr></thead><tbody><tr v-for="(row,i) in table.rows" :key="i"><td v-for="(_,key) in table.columns" :key="key">{{value(row[key])}}</td></tr></tbody></table></div><p v-if="!table.rows.length" class="ai-muted">没有符合条件的记录。</p></section></details>
    <aside class="ai-panel ai-limitations"><h3>口径与数据限制</h3><ul><li v-for="(s,i) in result.limitations" :key="i">{{s}}</li></ul><small>生成于 {{at(result.generatedAt)}}<span v-if="result.requestId"> · 请求 {{result.requestId}}</span></small></aside>
  </template>
</section></template>
