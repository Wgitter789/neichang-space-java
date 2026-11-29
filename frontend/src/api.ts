import { readApiEnvelope } from './api-response';
import { useSessionStore } from './session';
const images = new Map<string, string>();
function clearSession() {
  useSessionStore().clear();
  for (const url of images.values()) URL.revokeObjectURL(url);
  images.clear();
}
async function hydrate(value: unknown): Promise<void> {
  if (!value || typeof value !== 'object') return;
  const record = value as Record<string, unknown>;
  if (typeof record.avatar === 'string' && record.avatar.startsWith('/api/users/')) {
    const path = record.avatar;
    if (!images.has(path)) {
      const result = await fetch(path, { headers: { Authorization: 'Bearer ' + useSessionStore().token } });
      if (result.ok) images.set(path, URL.createObjectURL(await result.blob()));
    }
    record.avatar = images.get(path) || null;
  }
  await Promise.all(Object.values(value).filter(v => v && typeof v === 'object').map(hydrate));
}
export async function request<T = unknown>(path: string, body?: unknown, signal?: AbortSignal, headers: Record<string, string> = {}): Promise<T> {
  const session = useSessionStore();
  const sentToken=session.token;
  const hadToken = Boolean(session.token);
  const response = await fetch('/api/' + path, {
    method: body === undefined ? 'GET' : 'POST', signal,
    headers: { ...headers, ...(session.token ? { Authorization: 'Bearer ' + session.token } : {}), ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
    body: body === undefined ? undefined : JSON.stringify(body)
  }).catch((error: unknown) => {
    if (!(error instanceof TypeError)) throw error;
    throw new Error('网络连接中断，请检查网络后重试。', { cause: error });
  });
  const envelope = await readApiEnvelope(response);
  if (response.status === 401 && envelope.code !== 'TUNNEL_ACCESS_REQUIRED' && hadToken && session.token===sentToken) {
    clearSession();
    window.dispatchEvent(new CustomEvent('space:expired'));
    // The anonymous bootstrap must remain reachable after expiry or key rotation.
    if (path === 'config') return request<T>(path, body, signal);
  }
  if (!response.ok) throw Object.assign(new Error(envelope.message), { status: response.status, code: envelope.code });
  if(hadToken&&session.token!==sentToken)throw new DOMException('会话已变更，请求已取消','AbortError');
  const value = envelope.data;
  if (value && typeof value === 'object' && 'accessToken' in value && typeof value.accessToken === 'string') session.setToken(value.accessToken);
  if (path === 'logout') clearSession();
  await hydrate(value);
  return value as T;
}
