package cn.neichang.space;

import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 庄园成长的事实汇总、增量奖励和管理调整。
 * 以启用时间为起点，按上海日期合并有效学习区间及借还事实；每日奖励账本与事件流水共同记录已发经验。
 */
@Service
class IslandService {
  final Store db;final Clock clock;final TransactionTemplate tx;
  // 进程内轮询游标只控制扫描批次；奖励是否已发以数据库每日账本为准，重启不会靠此游标去重。
  private long cursor=0;
  IslandService(Store db,Clock clock,TransactionTemplate tx){this.db=db;this.clock=clock;this.tx=tx;}
  /**
   * 读取成长规则启用的毫秒时间戳，作为计算事实的起点。
   */
  long activated(){return db.count("SELECT value FROM island_metadata WHERE name='activated_at'");}
  /**
   * 锁定用户行并按需创建庄园记录；需在调用方事务内执行。
   */
  void ensure(long user,long now){db.userLock(user);db.exec("INSERT IGNORE INTO user_islands(user_id,created_at,updated_at) VALUES(?,?,?)",user,now,now);}
  /**
   * 单日成长事实：学习区间与当日首个符合条件的借还事实。
   */
  record Facts(List<IslandRules.Span> spans,String loan,long loanAt){Facts(){this(new ArrayList<>(),null,0);}}
  /**
   * 在事务中汇总学习与借还事实，仅发放尚未记账的经验差额。
   * 学习只计座位扫码签到且正常或主动结束的有效时段，按天合并；借还按读者归还操作日每日最多一次，且不补算启用前借出的记录。
   */
  Map<String,Object> sync(long user){return tx.execute(t->{
    long now=clock.millis(),cutoff=activated();ensure(user,now);var days=new TreeMap<LocalDate,Facts>();
    // 仅统计启用之后、座位扫码签到且已正常或主动结束的记录；管理员释放不属于这里的有效学习来源。
    var bookings=db.list("SELECT b.id,b.start_at,b.end_at,b.usage_end_at,c.checked_at FROM bookings b JOIN booking_checkins c ON c.booking_id=b.id JOIN resources r ON r.id=b.resource_id WHERE b.user_id=? AND JSON_UNQUOTE(JSON_EXTRACT(r.metadata,'$.kind'))='seat' AND c.source='seat_qr' AND b.status='completed' AND b.usage_end_source IN ('USER','SCHEDULED') AND b.usage_end_at>=? ORDER BY b.start_at",user,cutoff);
    for(var b:bookings){long a=Math.max(cutoff,Math.max(Api.num(b,"start_at"),Api.num(b,"checked_at"))),z=Math.min(now,Math.min(Api.num(b,"end_at"),Api.num(b,"usage_end_at")));for(var part:IslandRules.split(a,z).entrySet())days.computeIfAbsent(part.getKey(),k->new Facts()).spans.addAll(part.getValue());}
    // 借还奖励以读者申请归还时间优先，管理员确认归还时间作为缺省；借出必须发生在启用之后。
    var loans=db.list("SELECT id,COALESCE(return_requested_at,returned_at) finished FROM library_loans WHERE user_id=? AND borrowed_at>=? AND borrowed_at<=? AND status IN ('returning','returned') AND COALESCE(return_requested_at,returned_at)>=borrowed_at AND COALESCE(return_requested_at,returned_at)<=? ORDER BY finished,id",user,cutoff,now,now);
    for(var l:loans){long at=Api.num(l,"finished");var day=Catalog.today(at);var old=days.computeIfAbsent(day,k->new Facts());if(old.loan==null)days.put(day,new Facts(old.spans,Api.str(l,"id"),at));}
    // 先按天锁定已发账本，再计算应发与已发的非负差额；重复同步只补发新增部分。
    long delta=0;
    for(var entry:days.entrySet()){
      String day=entry.getKey().toString();var f=entry.getValue();
      db.exec("INSERT IGNORE INTO island_daily_growth(user_id,reward_day) VALUES(?,?)",user,day);
      var existing=db.required("SELECT * FROM island_daily_growth WHERE user_id=? AND reward_day=? FOR UPDATE",user,day);
      int minutes=(int)IslandRules.mergedMinutes(f.spans),wanted=IslandRules.studyExperience(minutes),study=Math.max(0,wanted-(int)Api.num(existing,"study_awarded"));
      if(study>0){long at=f.spans.stream().mapToLong(IslandRules.Span::end).max().orElse(now);event(user,"STUDY:"+day+":"+wanted,"STUDY",day,day,study,at,null,"当日有效自习累计 "+minutes+" 分钟");delta+=study;}
      // 同一日无论完成多少次符合条件的借还，借还奖励最多发放一次五经验。
      int loan=f.loan!=null&&Api.num(existing,"loan_awarded")==0?5:0;
      if(loan>0){event(user,"LOAN_CYCLE:"+day,"LOAN_CYCLE",f.loan,day,loan,f.loanAt,null,"完成借书与归还操作");delta+=loan;}
      db.exec("UPDATE island_daily_growth SET study_minutes=GREATEST(study_minutes,?),study_awarded=GREATEST(study_awarded,?),loan_awarded=GREATEST(loan_awarded,?) WHERE user_id=? AND reward_day=?",minutes,wanted,loan,user,day);
    }
    if(delta>0)db.exec("UPDATE user_islands SET experience=experience+?,earned_experience=earned_experience+?,version=version+1,updated_at=? WHERE user_id=?",delta,delta,now,user);
    return view(user);
  });}
  /**
   * 记录一笔成长事件，保存业务时间、入账时间、规则版本及可选管理员原因。
   */
  void event(long user,String key,String type,String source,String day,long delta,long businessAt,Long actor,String reason){
    db.exec("INSERT INTO island_events(user_id,event_key,type,source_id,reward_day,experience_delta,business_at,created_at,actor_id,reason,rule_version) VALUES(?,?,?,?,?,?,?,?,?,?,?)",user,key,type,source,day,delta,businessAt,clock.millis(),actor,reason,IslandRules.VERSION);
  }
  /**
   * 读取经验、等级、下级阈值、活动次数和连续活跃天数。
   * 未持久化的用户以零经验展示；连续天数从今天或昨天开始向前追溯，不在读取方法中发放奖励。
   */
  Map<String,Object> view(long user){
    db.required("SELECT id FROM users WHERE id=?",user);
    var p=db.one("SELECT * FROM user_islands WHERE user_id=?",user);long xp=p==null?0:Api.num(p,"experience");int level=IslandRules.level(xp);long start=IslandRules.threshold(level);Long next=level==20?null:IslandRules.threshold(level+1);
    var days=db.list("SELECT reward_day,study_awarded,loan_awarded FROM island_daily_growth WHERE user_id=? AND (study_awarded>0 OR loan_awarded>0) ORDER BY reward_day DESC",user);
    Set<LocalDate> dates=new HashSet<>();long count=0;for(var d:days){dates.add(LocalDate.parse(d.get("reward_day").toString()));count+=(Api.num(d,"study_awarded")>0?1:0)+(Api.num(d,"loan_awarded")>0?1:0);}
    LocalDate current=Catalog.today(clock.millis());if(!dates.contains(current))current=current.minusDays(1);int streak=0;while(dates.contains(current)){streak++;current=current.minusDays(1);}
    return Api.map("level",level,"experience",xp,"earnedExperience",p==null?0:Api.num(p,"earned_experience"),"levelStartExperience",start,"nextLevelExperience",next,"progress",next==null?1d:(xp-start)/50d,"qualifiedActivities",count,"checkInDays",dates.size(),"streak",streak,"unlockedElements",IslandRules.unlocked(level),"version",p==null?0:Api.num(p,"version"),"activatedAt",activated(),"persisted",p!=null);
  }
  /**
   * 按倒序分页返回用户的成长事件流水。
   */
  Object events(long user,int page){var p=OperationsSupport.paging(page,15);var list=db.list("SELECT id,type,experience_delta experience,business_at businessAt,created_at createdAt,reason FROM island_events WHERE user_id=? ORDER BY id DESC LIMIT ? OFFSET ?",user,p.size(),p.offset());return OperationsSupport.page(list,db.count("SELECT COUNT(*) FROM island_events WHERE user_id=?",user),p);}
  /**
   * 按姓名或账号分页检索用户，并补充当前经验、版本与等级。
   */
  Object users(String q,int page){var p=OperationsSupport.paging(page,12);String search="%"+q+"%";var list=db.list("SELECT u.id,u.name,u.account,COALESCE(i.experience,0) experience,COALESCE(i.version,0) version FROM users u LEFT JOIN user_islands i ON i.user_id=u.id WHERE u.name LIKE ? OR u.account LIKE ? ORDER BY u.id LIMIT ? OFFSET ?",search,search,p.size(),p.offset());for(var row:list)row.put("level",IslandRules.level(Api.num(row,"experience")));return OperationsSupport.page(list,db.count("SELECT COUNT(*) FROM users WHERE name LIKE ? OR account LIKE ?",search,search),p);}
  /**
   * 同步自然成长后，依据客户端版本校验管理员等级调整。
   * 事务内锁定庄园行；版本不符返回冲突，实际经验差额写事件并审计，累计自然获得经验不随人工调整改写。
   */
  Object setLevel(long actor,long user,Map<String,Object> body){
    // 管理员调整需同时提交目标等级、客户端版本和原因；自然成长同步可能使旧版本失效。
    long input=Api.number(body.get("level"));if(input<1||input>20)throw Api.fail(400,"等级范围为1–20");int level=(int)input;long expected=Api.number(body.get("version"));String reason=Api.text(body,"reason",200);
    sync(user);
    return tx.execute(t->{ensure(user,clock.millis());var row=db.required("SELECT * FROM user_islands WHERE user_id=? FOR UPDATE",user);if(Api.num(row,"version")!=expected)throw Api.fail(409,"成长数据已更新，请刷新后再调整");long target=IslandRules.threshold(level),before=Api.num(row,"experience"),delta=target-before;
      if(delta!=0){event(user,"ADMIN:"+UUID.randomUUID(),"ADMIN_SET_LEVEL",String.valueOf(user),null,delta,clock.millis(),actor,reason);db.exec("UPDATE user_islands SET experience=?,version=version+1,updated_at=? WHERE user_id=?",target,clock.millis(),user);db.audit(actor,"island.level",user,"Lv"+IslandRules.level(before)+" → Lv"+level+"："+reason,clock.millis());}return view(user);
    });
  }
  /**
   * 每轮按用户编号扫描最多 50 人同步成长，扫描到末尾后重新开始。
   * 单个用户失败仅记录重试提示，后续轮次可重新按每日账本补齐增量。
   */
  @Scheduled(fixedDelay=15000,initialDelay=15000)
  public void settle(){
    try{var rows=db.list("SELECT id FROM users WHERE id>? ORDER BY id LIMIT 50",cursor);if(rows.isEmpty()){cursor=0;return;}for(var row:rows){cursor=Api.num(row,"id");try{sync(cursor);}catch(Exception e){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Island settlement will retry for user {}",cursor);}}}catch(Exception e){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Island settlement temporarily unavailable");}
  }
}
