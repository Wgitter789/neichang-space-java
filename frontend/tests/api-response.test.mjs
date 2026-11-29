import assert from 'node:assert/strict';
import test from 'node:test';
import { readApiEnvelope } from '../src/api-response.ts';

test('preserves the tunnel access message and status for a JSON error', async () => {
  const payload = { code: 'TUNNEL_ACCESS_REQUIRED', message: '请重新输入外网访问口令。', data: null };
  assert.deepEqual(await readApiEnvelope(Response.json(payload, { status: 401 })), payload);
});

test('shows a retry message for an HTML error from the network edge', async () => {
  const response = new Response('<!doctype html><title>Bad gateway</title>', {
    status: 502,
    headers: { 'Content-Type': 'text/html; charset=utf-8' },
  });
  await assert.rejects(readApiEnvelope(response), {
    message: '服务暂时无法连接，请稍后重试。',
    status: 502,
    code: 'INVALID_API_RESPONSE',
  });
});

test('reports malformed JSON as an invalid response', async () => {
  const response = new Response('{', {
    headers: { 'Content-Type': 'application/json' },
  });
  await assert.rejects(readApiEnvelope(response), {
    message: '收到异常响应，请刷新页面后重试。',
    code: 'INVALID_API_RESPONSE',
  });
});
