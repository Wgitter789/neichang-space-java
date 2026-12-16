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
/**
 * Java 与 Python AI 服务之间的任务授权管理。
 * 服务密钥验证调用方，短期任务令牌绑定用户、原始登录会话和 Agent 类型；任务令牌保存在当前进程内存中。
 */
@Service
class AiAccess {
  /**
   * 短期任务授权记录：用户、原始会话、Agent 类型及到期时间。
   */
  record Task(long user,String session,String agent,long expires) {}
  final Map<String,Task> tasks=new ConcurrentHashMap<>();final Store db;final Actors actors;final Clock clock;final byte[] serviceKey;
  AiAccess(Store db,Actors actors,Clock clock,@Value("${app.ai.service-key:}")String key){this.db=db;this.actors=actors;this.clock=clock;this.serviceKey=key.getBytes(StandardCharsets.UTF_8);}
  /**
   * 用常量时间字节比较校验内部服务密钥，并要求配置密钥至少 32 字节。
   */
  boolean service(String supplied){return serviceKey.length>=32&&supplied!=null&&MessageDigest.isEqual(serviceKey,supplied.getBytes(StandardCharsets.UTF_8));}
  /**
   * 为当前用户和原始 JWT 会话签发短期任务令牌。
   * 任务同时绑定 Agent 类型，后续内部回调不能任意指定用户身份。
   */
  String issue(String agent){
    long user=agent.equals("admin")?Api.num(actors.staff("reports.view"),"id"):actors.id();
    var jwt=(Jwt)SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    tasks.entrySet().removeIf(e->e.getValue().expires<clock.millis());
    if(tasks.size()>1000)throw Api.fail(429,"AI 请求较多，请稍后再试");
    byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);String key=HexFormat.of().formatHex(bytes);tasks.put(key,new Task(user,jwt.getId(),agent,clock.millis()+180000));return key;
  }
  /**
   * 校验任务令牌、Agent、有效期和原始登录会话。
   * 管理员统计任务还需检查用户当前权限，避免沿用已失效的授权。
   */
  Task require(String key,String agent){
    Task task=key==null?null:tasks.get(key);if(task==null||task.expires<clock.millis()||!task.agent.equals(agent))throw Api.fail(403,"AI 任务凭证无效或已过期");
    if(!actors.session(task.user,task.session,clock.millis()))throw Api.fail(403,"原登录会话已失效");
    var user=db.required("SELECT id,role FROM users WHERE id=?",task.user);if(agent.equals("admin")&&!actors.allowed(user,"reports.view"))throw Api.fail(403,"运营报告权限已失效");return task;
  }
  /**
   * 移除结束的任务令牌，使本次远程调用的授权不再可用。
   */
  void finish(String token){tasks.remove(token);}
}
