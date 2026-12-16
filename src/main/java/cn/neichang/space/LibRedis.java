package cn.neichang.space;

import java.net.URI;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;

/** 单实例 Redis。认证数据不可用时拒绝请求，展示数据不可用时回源。 */
@Component
class LibRedis implements AutoCloseable {
  private final JedisPooled client;
  final String prefix;

  LibRedis(@Value("${app.redis.url:}") String url,
           @Value("${app.redis.prefix:libflow:v1:}") String prefix) {
    if (prefix.isBlank()) throw new IllegalArgumentException("Redis namespace required");
    this.prefix = prefix;
    client = url.isBlank() ? null : new JedisPooled(URI.create(url), 1500);
  }

  boolean enabled() { return client != null; }
  public void close() { if (enabled()) client.close(); }

  private Object eval(String script, List<String> keys, String... args) {
    try {
      return client.eval(script, keys.stream().map(k -> prefix + k).toList(), List.of(args));
    } catch (JedisException e) {
      org.slf4j.LoggerFactory.getLogger(LibRedis.class).warn("Redis unavailable: {}", e.getClass().getSimpleName());
      throw Api.fail(503, "认证服务暂不可用，请稍后重试");
    }
  }

  // 同一邮箱跨用途共享冷却和滚动限额，验证码本身按用途隔离。
  void issue(String account, String ip, String purpose, String id, String hash, boolean deliver) {
    var ok = eval("""
        local t=redis.call('TIME')
        local now=t[1]*1000+math.floor(t[2]/1000)
        if redis.call('EXISTS',KEYS[1])==1 then return 0 end
        for i=2,3 do redis.call('ZREMRANGEBYSCORE',KEYS[i],'-inf',now-3600000) end
        if redis.call('ZCARD',KEYS[2])>=5 or redis.call('ZCARD',KEYS[3])>=25 then return 0 end
        redis.call('SET',KEYS[1],ARGV[1],'EX',60)
        for i=2,3 do
          redis.call('ZADD',KEYS[i],now,ARGV[1])
          redis.call('EXPIRE',KEYS[i],3600)
        end
        redis.call('HMSET',KEYS[4],'id',ARGV[1],'digest',ARGV[2],'errors',0)
        redis.call('EXPIRE',KEYS[4],600)
        return 1
        """, keys(account, ip, purpose), id, deliver ? hash : "-");
    if (!Long.valueOf(1).equals(ok)) throw Api.fail(429, "验证码发送太频繁");
  }

  private List<String> keys(String account, String ip, String purpose) {
    return List.of("cool:"+account, "email:"+account, "ip:"+ip, "code:"+purpose+":"+account);
  }

  void cancel(String account, String ip, String purpose, String id) {
    eval("""
        if redis.call('GET',KEYS[1])==ARGV[1] then redis.call('DEL',KEYS[1]) end
        for i=2,3 do redis.call('ZREM',KEYS[i],ARGV[1]) end
        if redis.call('HGET',KEYS[4],'id')==ARGV[1] then redis.call('DEL',KEYS[4]) end
        return 1
        """, keys(account, ip, purpose), id);
  }

  void consume(String account, String purpose, String id, String hash) {
    var result = eval("""
        local k=KEYS[1]
        if redis.call('HGET',k,'id')~=ARGV[1] then return -1 end
        if redis.call('HGET',k,'digest')~=ARGV[2] then
          if redis.call('HINCRBY',k,'errors',1)>=5 then redis.call('DEL',k) end
          return 0
        end
        redis.call('DEL',k)
        return 1
        """, List.of("code:"+purpose+":"+account), id, hash);
    if (!Long.valueOf(1).equals(result))
      throw Api.fail(400, Long.valueOf(0).equals(result) ? "验证码不正确" : "验证码已失效");
  }

  // 校验密码前计入并发尝试，通过后重置。限制只作用于同一来源和账号。
  void reserveAttempt(String bucket) {
    Object attempts = eval("""
        local n=redis.call('INCR',KEYS[1])
        if n==1 then redis.call('EXPIRE',KEYS[1],300) end
        return n
        """, List.of("login:"+bucket));
    if ((long) attempts > 8) throw Api.fail(429,"登录尝试过于频繁，请稍后再试");
  }

  void clearAttempts(String bucket) {
    eval("return redis.call('DEL',KEYS[1])",List.of("login:"+bucket));
  }

  // 每位读者一个有序集合，分数是该设备登录的独立到期时间。
  void login(long user, String id, long now) {
    eval("""
        redis.call('ZREMRANGEBYSCORE',KEYS[1],'-inf',ARGV[1])
        redis.call('ZADD',KEYS[1],ARGV[2],ARGV[3])
        redis.call('EXPIRE',KEYS[1],43200)
        return 1
        """, List.of("sessions:"+user), ""+now, ""+(now+43200000), id);
  }

  boolean valid(long user, String id, long now) {
    return enabled() && Long.valueOf(1).equals(eval("""
        local endAt=redis.call('ZSCORE',KEYS[1],ARGV[1])
        if endAt and tonumber(endAt)>tonumber(ARGV[2]) then return 1 end
        return 0
        """, List.of("sessions:"+user), id, ""+now));
  }

  void revoke(long user, String id) {
    if (!enabled()) return;
    if (id==null) eval("return redis.call('DEL',KEYS[1])",List.of("sessions:"+user));
    else eval("return redis.call('ZREM',KEYS[1],ARGV[1])",List.of("sessions:"+user),id);
  }

  private <T> T optional(Supplier<T> op) {
    try { return enabled() ? op.get() : null; }
    catch (JedisException e) {
      org.slf4j.LoggerFactory.getLogger(LibRedis.class).warn("Redis cache bypassed: {}", e.getClass().getSimpleName());
      return null;
    }
  }

  String read(String key) { return optional(() -> client.get(prefix+key)); }
  void cache(String key, String value, int seconds) {
    optional(() -> client.setex(prefix+key, seconds, value));
  }

  // 负分升序，借阅次数相同时按补零后的书目编号升序，与 SQL 排序一致。
  Map<Long,Long> ranking(String key, int limit) {
    return optional(() -> {
      var rows = new LinkedHashMap<Long,Long>();
      for (var pair : client.zrangeWithScores(prefix+key,0,limit-1))
        rows.put(Long.parseLong(pair.getElement()), -(long)pair.getScore());
      return rows;
    });
  }

  void publish(String key, List<Map<String,Object>> rows) {
    if (rows.isEmpty()) return;
    var args = new ArrayList<String>();
    for (var row : rows) {
      args.add("-"+Api.num(row,"value"));
      args.add(String.format(Locale.ROOT,"%020d",Api.num(row,"bookId")));
    }
    optional(() -> client.eval("""
        if redis.call('EXISTS',KEYS[1])==0 then
          redis.call('ZADD',KEYS[1],unpack(ARGV))
          redis.call('EXPIRE',KEYS[1],60)
        end
        return 1
        """, List.of(prefix+key),args));
  }
}
