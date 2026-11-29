export type AgentKind = 'admin' | 'user';
export type TaskStatus = 'idle' | 'running' | 'complete' | 'degraded' | 'summary_unavailable' | 'error' | 'cancelled' | 'interrupted';
export type Result = Record<string, any>;
export interface AgentTask {
  kind: AgentKind; page: string; label: string; status: TaskStatus; result: Result | null;
  error: string; floating: boolean; startedAt: number; generation: number;
}
export interface TaskState {owner: number | null; page: string; adminAllowed: boolean; tasks: Record<AgentKind, AgentTask>}
interface SessionUser {id: number; role: string; permissions?: string[]}
interface Storage {getItem(key: string): string | null; setItem(key: string, value: string): void; removeItem(key: string): void}
type Executor = (path: string, body: Result, signal: AbortSignal) => Promise<Result>;
const kinds: AgentKind[] = ['admin', 'user'];
const markerKey = 'neichang:ai-pending';
function blank(kind: AgentKind): AgentTask {
  return {kind, page: kind === 'admin' ? 'reports' : 'library', label: '', status: 'idle', result: null,
    error: '', floating: false, startedAt: 0, generation: 0};
}
export function initialTaskState(): TaskState {
  return {owner: null, page: '', adminAllowed: false, tasks: {admin: blank('admin'), user: blank('user')}};
}

/** Requests belong to the authenticated session, independently of route lifetime. */
export function createTaskManager(state: TaskState, execute: Executor, storage?: Storage) {
  let token = '', epoch = 0, initialized = false, unloading = false;
  const controllers: Partial<Record<AgentKind, AbortController>> = {};
  const retries: Partial<Record<AgentKind, {path: string; body: Result; label: string}>> = {};
  function markers() {
    if (unloading || !initialized) return;
    try {
      const pending = kinds.filter(kind => state.tasks[kind].status === 'running');
      if (pending.length) storage?.setItem(markerKey, JSON.stringify({owner: state.owner, pending}));
      else storage?.removeItem(markerKey);
    } catch { /* Storage may be disabled; route persistence remains in memory. */ }
  }
  function clear(kind: AgentKind) {
    controllers[kind]?.abort(); delete controllers[kind]; delete retries[kind];
    state.tasks[kind] = blank(kind);
  }
  function sync(user: SessionUser | null, sessionToken: string, page: string) {
    const owner = user?.id ?? null;
    // Initial anonymous route events can precede the authenticated bootstrap.
    // Defer consuming a refresh marker until the account has been resolved.
    if (!initialized && owner === null) {state.page = page; return;}
    const allowed = !!user && (user.role === 'admin' || !!user.permissions?.includes('reports.view'));
    if (!initialized || owner !== state.owner || token !== sessionToken) {
      let previous: {owner?: number; pending?: AgentKind[]} | null = null;
      if (!initialized && owner !== null) {
        try { previous = JSON.parse(storage?.getItem(markerKey) || 'null'); } catch { /* Invalid marker ignored. */ }
      }
      epoch++; kinds.forEach(clear); state.owner = owner; token = sessionToken; initialized = true;
      if (previous?.owner === owner && Array.isArray(previous.pending)) {
        for (const kind of kinds) if (previous.pending.includes(kind) && (kind !== 'admin' || allowed)) {
          Object.assign(state.tasks[kind], {status: 'interrupted', label: kind === 'admin' ? '上次运营分析' : '上次图书推荐',
            error: '页面已刷新，上次请求的结果无法在此恢复。请返回工作区重新提交。'});
        }
      }
      markers();
    }
    if (!allowed && state.tasks.admin.status !== 'idle') { clear('admin'); markers(); }
    state.adminAllowed = allowed; state.page = page;
  }
  async function run(kind: AgentKind, path: string, body: Result, label: string) {
    if (state.owner === null || !token || (kind === 'admin' && !state.adminAllowed)) return;
    const task = state.tasks[kind];
    if (task.status === 'running') return;
    const ticket = ++task.generation, ownerEpoch = epoch;
    const controller = new AbortController(); controllers[kind] = controller;
    retries[kind] = {path, body: JSON.parse(JSON.stringify(body)), label};
    Object.assign(task, {label, status: 'running', error: '', result: null, startedAt: Date.now()}); markers();
    const current = () => ownerEpoch === epoch && state.tasks[kind] === task && ticket === task.generation;
    try {
      const result = await execute(path, body, controller.signal);
      if (!current()) return;
      task.result = result;
      task.status = ['degraded', 'summary_unavailable'].includes(result.status) ? result.status : 'complete';
      return result;
    } catch (error) {
      if (!current()) return;
      if (controller.signal.aborted || (error as Error).name === 'AbortError') {
        task.status = 'cancelled'; task.error = '已取消等待，本次结果不再显示。';
      } else {
        task.status = 'error';
        const message = (error as Error).message;
        task.error = error instanceof TypeError && /fetch|network|load failed/i.test(message)
          ? '网络连接失败，请检查连接后重试。' : message || '请求失败，请重试。';
      }
    } finally {
      if (current()) { delete controllers[kind]; markers(); }
    }
  }
  function cancel(kind: AgentKind) {
    const task = state.tasks[kind]; if (task.status !== 'running') return;
    task.generation++; controllers[kind]?.abort(); delete controllers[kind];
    task.status = 'cancelled'; task.error = '已取消等待，本次结果不再显示。'; markers();
  }
  function retry(kind: AgentKind) {
    const last = retries[kind];
    if (last) return run(kind, last.path, structuredClone(last.body), last.label);
  }
  function dismiss(kind: AgentKind) {
    if (state.tasks[kind].status !== 'running') { clear(kind); markers(); }
  }
  function suspend() {markers(); unloading = true;}
  function resume() {unloading = false; markers();}
  return {sync, run, cancel, retry, dismiss, suspend, resume};
}

export function clampDock(x: number, y: number, width: number, height: number, viewportWidth: number, viewportHeight: number) {
  const margin = 8;
  const w = Math.min(Math.max(240, width), Math.max(0, viewportWidth - margin * 2));
  const h = Math.min(Math.max(110, height), Math.max(0, viewportHeight - margin * 2));
  return {x: Math.max(margin, Math.min(x, viewportWidth - w - margin)),
    y: Math.max(margin, Math.min(y, viewportHeight - h - margin)), width: w, height: h};
}
