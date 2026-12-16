import test from 'node:test';
import assert from 'node:assert/strict';
import {decodedLength,readModelResponse} from '../src/island/modelTransfer.ts';

test('compressed responses never treat wire length as decoded model size',()=>{
  const h=new Headers({'content-encoding':'gzip','content-length':'50'});
  assert.equal(decodedLength(h),null);
  assert.equal(decodedLength(h,100),100);
  h.set('x-uncompressed-content-length','120');
  assert.equal(decodedLength(h,100),120);
  assert.equal(decodedLength(new Headers({'content-length':'100'})),100);
});

test('chunked gzip download reports real increasing progress with the known model size',async()=>{
  const stream=new ReadableStream({start(c){c.enqueue(new Uint8Array([1,2]));c.enqueue(new Uint8Array([3,4]));c.close();}});
  const updates=[];
  const bytes=await readModelResponse(new Response(stream,{headers:{'content-encoding':'gzip'}}),new AbortController().signal,(n,d)=>updates.push({n,...d}),4);
  assert.deepEqual([...new Uint8Array(bytes)],[1,2,3,4]);
  assert.deepEqual(updates.map(p=>p.receivedBytes),[0,2,4]);
  assert.deepEqual(updates.map(p=>p.n),[0,.425,.85]);
  assert.ok(updates.every(p=>p.totalBytes===4));
});

test('unknown transfer sizes still report actual bytes without an invented percentage',async()=>{
  const updates=[];
  await readModelResponse(new Response(new Uint8Array([1,2,3]),{headers:{'content-encoding':'gzip'}}),new AbortController().signal,(n,d)=>updates.push({n,...d}));
  assert.equal(updates.at(-1).receivedBytes,3);
  assert.equal(updates.at(-1).totalBytes,null);
  assert.ok(updates.every(p=>p.n===0));
});

test('leaving during download cancels the reader and cannot report later progress',async()=>{
  const abort=new AbortController();let cancelled=false;const received=[];
  const stream=new ReadableStream({start(c){c.enqueue(new Uint8Array([1]));},cancel(){cancelled=true;}});
  await assert.rejects(readModelResponse(new Response(stream),abort.signal,(_n,p)=>{received.push(p.receivedBytes);if(p.receivedBytes)abort.abort();},2),{name:'AbortError'});
  assert.deepEqual(received,[0,1]);assert.equal(cancelled,true);
});
