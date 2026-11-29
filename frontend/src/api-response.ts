type ApiEnvelope = { code: string; message: string; data: unknown };

export async function readApiEnvelope(response: Response): Promise<ApiEnvelope> {
  const contentType = response.headers.get('Content-Type')?.split(';', 1)[0].trim().toLowerCase();
  if (contentType === 'application/json' || contentType?.endsWith('+json')) {
    try {
      const envelope: unknown = await response.json();
      if (envelope && typeof envelope === 'object' && 'code' in envelope && 'message' in envelope &&
        'data' in envelope && typeof envelope.code === 'string' && typeof envelope.message === 'string') {
        return { code: envelope.code, message: envelope.message, data: envelope.data };
      }
    } catch (error) {
      if (error instanceof Error && error.name === 'AbortError') throw error;
    }
  }

  const { status } = response;
  let message = '收到异常响应，请刷新页面后重试。';
  if (status === 401 || status === 403) message = '访问验证失败，请刷新页面后重试。';
  if (status === 429) message = '请求过于频繁，请稍后重试。';
  if (status >= 500) message = '服务暂时无法连接，请稍后重试。';
  throw Object.assign(new Error(message), { status, code: 'INVALID_API_RESPONSE' });
}
