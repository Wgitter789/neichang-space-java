export interface ModelTransfer {
  phase: 'download' | 'prepare';
  receivedBytes: number;
  totalBytes: number | null;
}

export type ModelProgress = (value: number, transfer?: ModelTransfer) => void;

function positiveLength(value: string | number | null | undefined): number | null {
  const length = Number(value);
  return Number.isFinite(length) && length > 0 ? length : null;
}

export function decodedLength(headers: Headers, expectedBytes?: number): number | null {
  // Fetch streams decoded bytes, while Content-Length can describe compressed bytes.
  return positiveLength(headers.get('x-uncompressed-content-length'))
    ?? positiveLength(expectedBytes)
    ?? (!headers.has('content-encoding') ? positiveLength(headers.get('content-length')) : null);
}

export async function readModelResponse(
  response: Response, signal: AbortSignal, onProgress: ModelProgress, expectedBytes?: number,
): Promise<ArrayBuffer> {
  signal.throwIfAborted();
  const totalBytes = decodedLength(response.headers, expectedBytes);
  const report = (receivedBytes: number) => onProgress(
    totalBytes ? Math.min(.85, receivedBytes / totalBytes * .85) : 0,
    {phase: 'download', receivedBytes, totalBytes},
  );
  report(0);
  const reader = response.body?.getReader();
  if (!reader) {
    const buffer = await response.arrayBuffer();
    signal.throwIfAborted();
    report(buffer.byteLength);
    return buffer;
  }
  const chunks: Uint8Array[] = [];
  let received = 0;
  try {
    while (true) {
      signal.throwIfAborted();
      const {done, value} = await reader.read();
      signal.throwIfAborted();
      if (done) break;
      chunks.push(value);
      received += value.length;
      report(received);
    }
  } finally {
    if (signal.aborted) await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
  const bytes = new Uint8Array(received);
  let offset = 0;
  for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
  return bytes.buffer;
}
