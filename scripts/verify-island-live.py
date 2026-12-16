"""Authenticated acceptance on the existing guarded QA instance only.
Study clock boundaries are persisted fixtures, never frontend reward values.
"""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime,timedelta,timezone
from pathlib import Path
import gzip,hashlib,json,os,subprocess,time,uuid
import httpx

ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'.local/lib-manor-stage2';OUT.mkdir(exist_ok=True)
MYSQL='C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe'
assert os.environ.get('QA_DB_NAME')=='neichang_space_qa' and os.environ.get('QA_DB_PORT')=='3307'
def sql(s):
    result=subprocess.run([MYSQL,'--protocol=TCP','--host=127.0.0.1','--port=3307','--user='+os.environ['QA_DB_USER'],'--database=neichang_space_qa','--default-character-set=utf8mb4','--batch','--raw','--skip-column-names'],input=s,text=True,encoding='utf-8',capture_output=True)
    if result.returncode:raise AssertionError('QA SQL failed; details withheld')
    return result.stdout.strip()
assert sql("SELECT CONCAT(DATABASE(),':',@@port)")=='neichang_space_qa:3307'
client=httpx.Client(base_url='http://127.0.0.1:8082/api/',timeout=30,trust_env=False)
accounts={};checks=[]
def call(role,path,body=None,status=200):
    headers={}
    if role:headers['Authorization']='Bearer '+accounts[role]['token']
    if 'imports' in path:headers['Idempotency-Key']=str(uuid.uuid4())
    r=client.request('GET' if body is None else 'POST',path,headers=headers,json=body)
    assert r.status_code==status,(path,r.status_code)
    if status>=400:return None
    return r.json()['data']
def passed(name):checks.append(name)
saved=sql("SELECT value FROM island_metadata WHERE name='activated_at'")
try:
    # Isolated clock fixture only; restore the activation boundary even on failure.
    now=int(time.time()*1000)
    sql("UPDATE island_metadata SET value="+str(now-86400000)+" WHERE name='activated_at'")
    for key,name in [('admin','庄园测试管理员'),('a','庄园测试读者A'),('b','庄园测试读者B')]:
        account='manor-qa-'+key+'-'+uuid.uuid4().hex[:9]+'@example.test';password='ManorQA2026!'
        challenge=call(None,'auth/send-code',{'contact':account,'purpose':'register'},202)
        u=call(None,'register',{'contact':account,'challengeId':challenge['challengeId'],'code':challenge['demoCode'],'name':name,'password':password,'confirmPassword':password},201)
        accounts[key]={'id':u['id'],'account':account,'password':password,'token':u['accessToken']}
    sql("UPDATE users SET role='admin' WHERE id="+str(accounts['admin']['id']))
    accounts['admin']['token']=call(None,'login',{'account':accounts['admin']['account'],'password':accounts['admin']['password']})['accessToken']
    passed('three_real_accounts_registered_and_authenticated')
    resource=sql("SELECT id FROM resources WHERE JSON_UNQUOTE(JSON_EXTRACT(metadata,'$.kind'))='seat' ORDER BY id LIMIT 1")
    user=accounts['a']['id'];end=now-60000;start=end-6*3600000
    for a,z in [(start,start+3*3600000),(start+3*3600000,end)]:
        ident='manor-live-'+uuid.uuid4().hex
        sql(f"INSERT INTO bookings(id,resource_id,user_id,start_at,end_at,planned_end_at,usage_end_at,usage_end_source,people,status,created_at) VALUES('{ident}','{resource}',{user},{a},{z},{z},{z},'USER',1,'completed',{a});INSERT INTO booking_checkins VALUES('{ident}',{a},'seat_qr');")
    first=call('a','island/sync',{});assert first['experience']==35 and first['unlockedElements']==['Island']
    with ThreadPoolExecutor(max_workers=8) as pool:results=list(pool.map(lambda _:call('a','island/sync',{}),range(8)))
    assert all(x['experience']==35 for x in results);passed('six_hours_35_xp_and_eight_concurrent_retries_no_duplicate')
    imported=call('admin','space/library/imports',{'rows':[{'title':'庄园闭环测试-'+uuid.uuid4().hex[:6],'author':'测试作者','category':'技术','location':'QA-ISLAND','quantity':1}]},201);book=imported['bookIds'][0]
    loan=call('a',f'library/books/{book}/borrow',{},201)['id'];assert call('a','island/sync',{})['experience']==35
    call('admin',f'admin/loans/{loan}/approve',{'reason':'隔离测试实际取书'});assert call('a','island/sync',{})['experience']==35
    call('a',f'library/loans/{loan}/request-return',{})
    assert sql('SELECT status FROM library_loans WHERE id='+str(loan))=='returning'
    assert call('a','island')['experience']==40;passed('complete_borrow_return_operation_rewards_5_without_staff_confirmation')
    call('a',f'library/loans/{loan}/request-return',{},409);assert call('a','island/sync',{})['experience']==40
    call('admin',f'admin/loans/{loan}/return',{'reason':'隔离测试验收上架前确认'});assert call('a','island/sync',{})['experience']==40;passed('repeat_return_and_later_staff_confirmation_do_not_duplicate_reward')
    assert call('b','island/sync',{})['experience']==0
    call('b','admin/islands',None,403);call('b',f'admin/islands/{user}/level',{'level':20,'version':0,'reason':'越权测试'},403);passed('second_user_isolated_and_management_forbidden')
    before=call('a','island');raised=call('admin',f'admin/islands/{user}/level',{'level':3,'version':before['version'],'reason':'视觉验收：溪边花草解锁'})
    assert raised['level']==3 and raised['experience']==100 and raised['earnedExperience']==40
    call('admin',f'admin/islands/{user}/level',{'level':20,'version':before['version'],'reason':'过期写入'},409)
    again=call(None,'login',{'account':accounts['a']['account'],'password':accounts['a']['password']});accounts['a']['token']=again['accessToken']
    assert call('a','island')['level']==3;passed('administrator_audit_version_control_and_relogin_persistence')
    before=call('admin','island/sync',{});levels=call('admin','admin/islands/preview-levels')['levels'];assert levels['1']==['Island'] and len(levels['20'])==20
    assert call('admin','island')['experience']==before['experience'];call('b','admin/islands/preview-levels',None,403);passed('administrator_read_only_twenty_level_preview_and_reader_denied')
    with client.stream('GET','http://127.0.0.1:8082/island/manor.glb',headers={'Accept-Encoding':'gzip'}) as response:
        raw=b''.join(response.iter_raw());encoding=response.headers.get('content-encoding','identity');data=gzip.decompress(raw) if encoding=='gzip' else raw
    assert hashlib.sha256(data).hexdigest()==hashlib.sha256((ROOT/'frontend/public/island/manor.glb').read_bytes()).hexdigest()
    passed('served_glb_preserves_original_hash')
    try:weather=call('a','island/weather',{'latitude':52.5,'longitude':13.4});weather_status={'available':True,'weather':weather['weather']}
    except AssertionError:weather_status={'available':False,'fallback':'manual weather selection; no fabricated local weather'}
    report={'checks':checks,'count':len(checks),'database':'neichang_space_qa:3307','study_clock_fixture':True,'production_data_used':False,'model':{'bytes':len(data),'transferBytes':len(raw),'encoding':encoding},'weather':weather_status}
    (OUT/'live-report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
    (OUT/'ui-accounts.json').write_text(json.dumps({k:{a:v for a,v in u.items() if a!='token'} for k,u in accounts.items()},ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(report,ensure_ascii=False))
finally:
    sql("UPDATE island_metadata SET value="+saved+" WHERE name='activated_at'")
    for u in accounts.values():
        if 'token' in u:
            try:client.post('logout',headers={'Authorization':'Bearer '+u['token']},json={})
            except Exception:pass
    client.close()
