<script setup lang="ts">
import { Sparkles } from '@lucide/vue';
import {ref,computed,onMounted,onUnmounted} from 'vue';import {request} from '../api';
import {aiState,aiTasks,syncAiSession} from '../aiTasks';import {useSessionStore} from '../session';
type Row=Record<string,any>;
const active=ref(false),error=ref(''),message=ref(''),text=ref(''),availableOnly=ref(false),excludeBorrowed=ref(false),positive=ref(''),negative=ref(''),favorites=ref<Row[]>([]);
const task=computed(()=>aiState.tasks.user),busy=computed(()=>task.value.status==='running'),result=computed(()=>task.value.result);
const recommendationGroups=computed(()=>{
  const items:Row[]=result.value?.items??[];
  const direct=items.filter(item=>item.matchRank>1),support=items.filter(item=>item.matchRank===1),other=items.filter(item=>!item.matchRank);
  return [{title:'直接相关',items:direct},{title:'相关基础',items:support},{title:'推荐书目',items:other}].filter(group=>group.items.length);
});
let ownerKey='',profileController:AbortController|null=null,profileVersion=0;
const tags=(s:string)=>s.split(/[,，、;；\n]/).map(v=>v.trim()).filter(Boolean);
async function profile(){
  const key=ownerKey,version=++profileVersion;profileController?.abort();profileController=new AbortController();
  try{const p=await request<Row>('ai/user/preferences',undefined,profileController.signal);if(key!==ownerKey||version!==profileVersion)return;positive.value=p.positiveTags.join('、');negative.value=p.negativeTags.join('、');favorites.value=p.favorites;}
  catch(e){if(key===ownerKey&&(e as Error).name!=='AbortError')error.value=(e as Error).message;}
}
const supplement = ref('');
async function load(){
  error.value = '';
  message.value = '';
  const query = [text.value.trim(), supplement.value.trim()].filter(Boolean).join('，');
  if(query.length > 500){ error.value = '请把阅读需求和补充信息控制在 500 字以内。'; return; }
  text.value = query;
  supplement.value = '';
  await aiTasks.run('user','ai/user/recommendations',{
    text:query,limit:6,availableOnly:availableOnly.value,excludeBorrowed:excludeBorrowed.value
  },query||'根据借阅与兴趣推荐');
}
async function save(){const key=ownerKey;error.value='';try{await request('ai/user/preferences',{positiveTags:tags(positive.value),negativeTags:tags(negative.value)});if(key===ownerKey)message.value='长期兴趣已保存，下次推荐会使用这些条件。';}catch(e){if(key===ownerKey&&(e as Error).name!=='AbortError')error.value=(e as Error).message;}}
async function reset(){const key=ownerKey;error.value='';try{await request('ai/user/preferences/reset',{});if(key!==ownerKey)return;await profile();if(key!==ownerKey)return;aiTasks.dismiss('user');message.value='画像已重置；借阅记录和收藏保留，重置前行为不参与画像。';}catch(e){if(key===ownerKey&&(e as Error).name!=='AbortError')error.value=(e as Error).message;}}
async function feedback(item:Row,action:string){const key=ownerKey,runId=result.value?.runId;if(!runId)return;error.value='';try{await request('ai/user/feedback',{runId,bookId:item.bookId,action});if(key!==ownerKey)return;message.value=action==='favorite'?'已收藏，可在下方管理。':'反馈已保存，下次推荐会调整。';if(action==='not_interested'&&result.value?.runId===runId)result.value.items=result.value.items.filter((b:Row)=>b.bookId!==item.bookId);if(action==='favorite')await profile();}catch(e){if(key===ownerKey&&(e as Error).name!=='AbortError')error.value=(e as Error).message;}}
async function removeFavorite(bookId:number){const key=ownerKey;try{await request('ai/user/favorites',{bookId,selected:false});if(key===ownerKey)await profile();}catch(e){if(key===ownerKey&&(e as Error).name!=='AbortError')error.value=(e as Error).message;}}
function useExtracted(){const p=result.value?.extractedPreferences;if(!p)return;positive.value=Array.from(new Set([...tags(positive.value),...p.positiveTags])).join('、');negative.value=Array.from(new Set([...tags(negative.value),...p.negativeTags])).join('、');void save();}
function session(e:Event){const d=(e as CustomEvent).detail;syncAiSession(d);const key=useSessionStore().token,was=active.value;if(ownerKey!==key){profileController?.abort();profileVersion++;ownerKey=key;text.value='';supplement.value='';availableOnly.value=false;excludeBorrowed.value=false;positive.value='';negative.value='';favorites.value=[];error.value='';message.value='';}active.value=d.page==='library'&&!!d.user;if(active.value&&(!was||!favorites.value.length))void profile();}
onMounted(()=>window.addEventListener('space:session',session));onUnmounted(()=>{profileController?.abort();window.removeEventListener('space:session',session);});
</script>
<template><section v-if="active&&!task.floating" class="ai-workspace library-recommendation" data-vue-busy aria-labelledby="ai-user-title">
  <div class="ai-panel library-recommendation-entry">
    <div class="ai-result-heading">
      <h2 id="ai-user-title" tabindex="-1"><span class="recommendation-icon"><Sparkles :size="19" aria-hidden="true" /></span>为你推荐</h2>
      <button v-if="task.status!=='idle'" type="button" class="quiet" @click="task.floating=true">收起为小窗</button>
    </div>
    <p class="ai-muted">结合借阅、收藏和兴趣推荐。临时兴趣描述仅用于本次。</p>
    <form @submit.prevent="load">
      <label class="ai-label" for="ai-interest">这次想读什么（可不填）</label>
      <textarea id="ai-interest" v-model="text" maxlength="500" rows="2" placeholder="最近想看悬疑推理，但不太喜欢恐怖题材"></textarea>
      <label v-if="result?.clarification" class="ai-label">
        {{ result.clarification }}
        <input v-model="supplement" maxlength="300" placeholder="补充兴趣、用途或阅读基础">
      </label>
      <div class="actions ai-actions">
        <label class="ai-check"><input type="checkbox" v-model="availableOnly">仅当前可借</label>
        <label class="ai-check"><input type="checkbox" v-model="excludeBorrowed">排除历史借过</label>
        <button class="primary" :disabled="busy">{{busy?'正在匹配…':'获取推荐'}}</button>
        <button type="button" class="quiet" v-if="busy" @click="aiTasks.cancel('user')">取消</button>
      </div>
    </form>
    <p v-if="error||task.error" role="alert" class="status-message">{{error||task.error}}</p>
    <p v-if="message" role="status" class="ai-muted">{{message}}</p>
  </div>
<template v-if="result && !result.clarification"><p v-if="result.notice" role="status" class="ai-panel">{{result.notice}}</p><section v-for="group in recommendationGroups" :key="group.title"><h3>{{group.title}}</h3><div class="ai-book-grid"><article v-for="item in group.items" :key="item.bookId" class="ai-panel ai-book"><div class="ai-result-heading"><span class="ai-badge">{{item.lane}}</span><span v-if="item.isDemo" class="ai-badge">演示馆藏</span></div><h3>{{item.title}}</h3><p class="ai-muted">{{item.author}} · {{item.category}}</p><p class="ai-reason">{{item.reason}}</p><details v-if="item.summary"><summary>馆藏简介与推荐依据</summary><p>{{item.summary}}</p><p v-for="s in item.evidence" :key="s" class="ai-muted">{{s}}</p></details><p>当前可借 {{item.available}} 册</p><div class="actions"><button type="button" class="secondary" @click="feedback(item,'favorite')">收藏</button><button type="button" class="quiet" @click="feedback(item,'not_interested')">不感兴趣</button><button type="button" class="quiet" @click="feedback(item,'less_like_this')">减少此类</button></div></article></div></section><p v-if="!result.items.length" class="ai-panel">没有符合当前条件的馆藏，可以减少筛选条件或调整兴趣。</p><aside class="ai-panel ai-limitations"><p v-for="s in result.limitations" :key="s">{{s}}</p><p v-if="result.extractedPreferences">本次正向兴趣：{{result.extractedPreferences.positiveTags.join('、')||'未指定'}}；排除：{{result.extractedPreferences.negativeTags.join('、')||'未指定'}}。<button type="button" class="quiet" @click="useExtracted">保存为长期偏好</button></p><small>推荐规则 {{result.ruleVersion}} · 可借数量以借阅时实际状态为准</small></aside></template>
<details class="ai-panel ai-options"><summary>管理兴趣与收藏</summary><form @submit.prevent="save"><label class="ai-label">长期喜欢的主题<input v-model="positive" maxlength="600" placeholder="用顿号或逗号分隔"></label><label class="ai-label">长期排除的主题<input v-model="negative" maxlength="600" placeholder="用顿号或逗号分隔"></label><div class="actions ai-actions"><button class="secondary">保存长期兴趣</button><button type="button" class="quiet" @click="reset">重置画像</button></div></form><p class="ai-muted">重置后，之前的行为不再参与画像，借阅业务记录和收藏仍保留。</p><h3>我的收藏</h3><ul class="ai-favorites"><li v-for="f in favorites" :key="f.bookId"><span>{{f.title}}</span><button type="button" class="quiet" @click="removeFavorite(f.bookId)">取消收藏</button></li></ul><p v-if="!favorites.length" class="ai-muted">还没有收藏。</p></details></section></template>
