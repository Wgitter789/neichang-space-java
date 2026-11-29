import {reactive} from 'vue';
import {request} from './api';
import {useSessionStore} from './session';
import {createTaskManager, initialTaskState, type AgentKind} from './aiTaskState';
export const aiState = reactive(initialTaskState());
function taskStorage() {try{return typeof window === 'undefined' ? undefined : window.sessionStorage;}catch{return undefined;}}
export const aiTasks = createTaskManager(aiState, request, taskStorage());
export function syncAiSession(detail: any) {aiTasks.sync(detail.user ?? null, useSessionStore().token, detail.page);}
export const taskLabels = {idle: '', running: '正在处理', complete: '已完成', degraded: '备用结果', summary_unavailable: '统计完成，建议不可用', error: '执行失败', cancelled: '已取消', interrupted: '刷新已中断'};
export function restoreAgent(kind: AgentKind) {
  const task = aiState.tasks[kind]; task.floating = false;
  if (kind === 'user') window.dispatchEvent(new Event('space:show-library-catalog'));
  window.location.hash = '#/' + task.page;
  requestAnimationFrame(() => requestAnimationFrame(() => {
    const heading = document.getElementById(kind === 'admin' ? 'ai-admin-title' : 'ai-user-title');
    heading?.scrollIntoView({behavior: 'instant', block: 'start'}); heading?.focus({preventScroll: true});
  }));
}
