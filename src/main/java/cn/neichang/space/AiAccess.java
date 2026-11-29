package cn.neichang.space;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;

/** Opaque request-scoped capability; never sent to the language model. */
@Service
class AiAccess {
  record Task(long user,String session,String agent,long expires) {}
  final Map<String,Task> tasks=new ConcurrentHashMap<>();final Store db;final Actors actors;final Clock clock;final byte[] serviceKey;
  AiAccess(Store db,Actors actors,Clock clock,@Value("${app.ai.service-key:}")String key){this.db=db;this.actors=actors;this.clock=clock;this.serviceKey=key.getBytes(StandardCharsets.UTF_8);}
  boolean service(String supplied){return serviceKey.length>=32&&supplied!=null&&MessageDigest.isEqual(serviceKey,supplied.getBytes(StandardCharsets.UTF_8));}
  String issue(String agent){
    long user=agent.equals("admin")?Api.num(actors.staff("reports.view"),"id"):actors.id();
    var jwt=(Jwt)SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    tasks.entrySet().removeIf(e->e.getValue().expires<clock.millis());
    if(tasks.size()>1000)throw Api.fail(429,"AI 请求较多，请稍后再试");
    byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);String key=HexFormat.of().formatHex(bytes);tasks.put(key,new Task(user,jwt.getId(),agent,clock.millis()+180000));return key;
  }
  Task require(String key,String agent){
    Task task=key==null?null:tasks.get(key);if(task==null||task.expires<clock.millis()||!task.agent.equals(agent))throw Api.fail(403,"AI 任务凭证无效或已过期");
    if(db.one("SELECT jti FROM auth_tokens WHERE jti=? AND user_id=? AND expires_at>?",task.session,task.user,clock.millis())==null)throw Api.fail(403,"原登录会话已失效");
    var user=db.required("SELECT id,role FROM users WHERE id=?",task.user);if(agent.equals("admin")&&!actors.allowed(user,"reports.view"))throw Api.fail(403,"运营报告权限已失效");return task;
  }
  void finish(String token){tasks.remove(token);}
}
