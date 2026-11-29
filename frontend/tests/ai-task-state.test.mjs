import test from 'node:test';
import assert from 'node:assert/strict';
import {createTaskManager,initialTaskState,clampDock} from '../src/aiTaskState.ts';
const admin={id:1,role:'admin'},member={id:2,role:'member'};
function setup(storage){
  const state=initialTaskState(),requests=[];
  const manager=createTaskManager(state,(path,body,signal)=>new Promise((resolve,reject)=>requests.push({path,body,signal,resolve,reject})),storage);
  manager.sync(admin,'session-a','reports');
  return {state,manager,requests};
}
test('switching routes preserves one in-flight request and its result',async()=>{
  const {state,manager,requests}=setup();const done=manager.run('admin','analysis',{question:'借阅'},'借阅');
  manager.sync(admin,'session-a','seats');manager.sync(admin,'session-a','library');
  await manager.run('admin','analysis',{},'重复');
  assert.equal(requests.length,1);assert.equal(requests[0].signal.aborted,false);
  requests[0].resolve({status:'complete',metrics:[{value:3}]});await done;
  manager.sync(admin,'session-a','reports');
  assert.equal(state.tasks.admin.result.metrics[0].value,3);assert.equal(state.tasks.admin.status,'complete');
});
test('switching accounts aborts and discards a late result',async()=>{
  const {state,manager,requests}=setup();const done=manager.run('admin','analysis',{},'旧问题');
  manager.sync(member,'session-b','library');assert.equal(requests[0].signal.aborted,true);
  requests[0].resolve({summary:'旧账号数据'});await done;
  assert.equal(state.owner,2);assert.equal(state.tasks.admin.status,'idle');assert.equal(state.tasks.admin.result,null);
});
test('a new session of the same account also isolates pending responses',async()=>{
  const {state,manager,requests}=setup();const done=manager.run('user','recommend',{},'旧兴趣');
  manager.sync(admin,'new-session','library');requests[0].resolve({items:[{bookId:1}]});await done;
  assert.equal(state.tasks.user.result,null);assert.equal(state.tasks.user.label,'');
});
test('cancel is immediate and an older completion cannot overwrite retry',async()=>{
  const {state,manager,requests}=setup();const first=manager.run('admin','analysis',{question:'原条件'},'原问题');
  manager.cancel('admin');assert.equal(state.tasks.admin.status,'cancelled');
  const second=manager.retry('admin');requests[1].resolve({summary:'重试结果'});await second;
  requests[0].resolve({summary:'取消的结果'});await first;
  assert.equal(state.tasks.admin.result.summary,'重试结果');assert.equal(requests.length,2);
});
test('the two graphs keep separate tasks even when one fails',async()=>{
  const {state,manager,requests}=setup();
  const one=manager.run('admin','analysis',{},'报表'),two=manager.run('user','recommend',{},'兴趣');
  requests[0].reject(new Error('统计服务暂不可用'));requests[1].resolve({items:[{bookId:7}]});await Promise.all([one,two]);
  assert.equal(state.tasks.admin.status,'error');assert.equal(state.tasks.user.status,'complete');
  assert.equal(state.tasks.user.result.items[0].bookId,7);
});
test('permission withdrawal clears only the administrator task',async()=>{
  const {state,manager,requests}=setup();const one=manager.run('admin','analysis',{},'报表'),two=manager.run('user','recommend',{},'兴趣');
  manager.sync({id:1,role:'member',permissions:[]},'session-a','seats');
  assert.equal(requests[0].signal.aborted,true);assert.equal(requests[1].signal.aborted,false);
  requests[0].resolve({summary:'不允许显示'});requests[1].resolve({items:[]});await Promise.all([one,two]);
  assert.equal(state.tasks.admin.status,'idle');assert.equal(state.tasks.user.status,'complete');
  await manager.run('admin','analysis',{},'越权');assert.equal(requests.length,2);
});
test('logout clears floating tasks, errors and retry payloads',async()=>{
  const {state,manager,requests}=setup();const done=manager.run('user','recommend',{},'私有兴趣');
  state.tasks.user.floating=true;manager.sync(null,'','seats');requests[0].reject(new Error('旧错误'));await done;
  await manager.retry('user');assert.equal(requests.length,1);assert.equal(state.tasks.user.error,'');assert.equal(state.tasks.user.floating,false);
});
test('refresh records only task kinds and restores a terminal interrupted notice',async()=>{
  const values=new Map();const storage={getItem:k=>values.get(k)??null,setItem:(k,v)=>values.set(k,v),removeItem:k=>values.delete(k)};
  const {state,manager,requests}=setup(storage);const done=manager.run('admin','analysis',{question:'隐私问题'},'隐私问题');
  assert.ok(![...values.values()].join('').includes('隐私问题'));assert.ok(![...values.values()].join('').includes('session-a'));
  const fresh=initialTaskState();const reboot=createTaskManager(fresh,async()=>{throw Error('must not auto-submit');},storage);
  reboot.sync(admin,'session-a','seats');assert.equal(fresh.tasks.admin.status,'interrupted');assert.equal(fresh.tasks.admin.result,null);
  manager.cancel('admin');requests[0].resolve({});await done;
  assert.equal(state.tasks.admin.status,'cancelled');
});
test('a refresh marker from another owner is ignored',()=>{
  const state=initialTaskState();const storage={getItem:()=>JSON.stringify({owner:99,pending:['admin']}),removeItem:()=>{},setItem:()=>{}};
  createTaskManager(state,async()=>({}),storage).sync(admin,'s','seats');assert.equal(state.tasks.admin.status,'idle');
});
test('anonymous bootstrap and unloading fetch errors preserve a refresh notice',async()=>{
  const values=new Map();const storage={getItem:k=>values.get(k)??null,setItem:(k,v)=>values.set(k,v),removeItem:k=>values.delete(k)};
  const {manager,requests}=setup(storage);const done=manager.run('admin','analysis',{},'测试');
  manager.suspend();requests[0].reject(new TypeError('Failed to fetch'));await done;
  const fresh=initialTaskState(),reboot=createTaskManager(fresh,async()=>({}),storage);
  reboot.resume(); // Initial pageshow occurs before the authenticated config.
  reboot.sync(null,'session-a','reports');reboot.sync(admin,'session-a','reports');
  assert.equal(fresh.tasks.admin.status,'interrupted');assert.match(fresh.tasks.admin.error,/刷新/);
});
test('network failures use a readable message and can retry',async()=>{
  const {state,manager,requests}=setup();const done=manager.run('admin','analysis',{},'报表');
  requests[0].reject(new TypeError('Failed to fetch'));await done;
  assert.match(state.tasks.admin.error,/网络连接失败/);
  const retry=manager.retry('admin');requests[1].resolve({status:'complete'});await retry;
  assert.equal(state.tasks.admin.error,'');assert.equal(state.tasks.admin.status,'complete');
});
test('disabled storage does not prevent route-persistent execution',async()=>{
  const storage={getItem:()=>{throw Error('disabled');},setItem:()=>{throw Error('disabled');},removeItem:()=>{throw Error('disabled');}};
  const {state,manager,requests}=setup(storage);const done=manager.run('user','recommend',{},'兴趣');
  manager.sync(admin,'session-a','seats');requests[0].resolve({items:[]});await done;assert.equal(state.tasks.user.status,'complete');
});
test('viewport and oversized resizing keep every window edge reachable',()=>{
  for(const [vw,vh] of [[1440,900],[375,667],[240,220]]){
    for(const [x,y,w,h] of [[-500,-200,352,260],[9999,9999,9000,9000],[20,20,250,120]]){
      const b=clampDock(x,y,w,h,vw,vh);assert.ok(b.x>=8&&b.y>=8);assert.ok(b.x+b.width<=vw-8);assert.ok(b.y+b.height<=vh-8);
    }
  }
});
