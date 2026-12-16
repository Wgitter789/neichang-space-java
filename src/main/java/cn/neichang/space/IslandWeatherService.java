package cn.neichang.space;

import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 庄园天气同步与短期缓存。
 * 坐标取一位小数后请求 Open-Meteo；使用坐标缓存和用户请求间隔限制外部调用，并验证天气观测时间。
 */
@Service
class IslandWeatherService {
  private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
  private final Map<String,Entry> cache=new ConcurrentHashMap<>();
  private final Map<Long,Long> lastRequest=new ConcurrentHashMap<>();
  /**
   * 天气缓存项，保存过期毫秒时间及可直接返回的天气数据。
   */
  record Entry(long expires,Map<String,Object> value){}
  final ObjectMapper json;final Clock clock;
  IslandWeatherService(ObjectMapper json,Clock clock){this.json=json;this.clock=clock;}
  /**
   * 将天气代码和近期降水映射为场景天气；晴朗代码结合降水区分晴天与雨后。
   */
  static String weather(int code,double recentRain){if(code>=51)return "lightRain";if(code==0||code==1)return recentRain>0?"afterRain":"sunny";return "cloudy";}
  /**
   * 校验并取整坐标，优先读取缓存，再检查用户请求间隔并调用天气接口。
   * 有效响应要求观测时间距当前不超过一小时；缓存 15 分钟，外部失败返回可手动选择天气的业务错误。
   */
  Object get(long user,Map<String,Object> body){
    double lat=coordinate(body.get("latitude"),90),lon=coordinate(body.get("longitude"),180);String key=lat+","+lon;long now=clock.millis();var cached=cache.get(key);if(cached!=null&&cached.expires>now)return cached.value;
    // 命中缓存时无需请求上游；只有缓存未命中才更新并检查本用户的三十秒请求间隔。
    Long previous=lastRequest.put(user,now);if(previous!=null&&now-previous<30000)throw new Api.Failure(429,"WEATHER_RATE_LIMIT","请稍后再同步天气");
    if(lastRequest.size()>2000)lastRequest.entrySet().removeIf(e->now-e.getValue()>600000);
    try{
      String url=String.format(Locale.ROOT,"https://api.open-meteo.com/v1/forecast?latitude=%.1f&longitude=%.1f&current=weather_code&hourly=precipitation&past_days=1&forecast_days=1&timezone=UTC&timeformat=unixtime",lat,lon);
      var request=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(6)).header("Accept","application/json").GET().build();
      var response=http.send(request,HttpResponse.BodyHandlers.ofString());if(response.statusCode()!=200)throw new IllegalStateException();
      JsonNode root=json.readTree(response.body()),current=root.path("current");if(!current.has("weather_code"))throw new IllegalStateException();
      // 秒时间戳换算为毫秒后检查新鲜度，过旧或明显超前的观测不写入缓存。
      long observed=current.path("time").asLong()*1000;if(Math.abs(now-observed)>3600000)throw new IllegalStateException();
      var times=root.path("hourly").path("time");var rain=root.path("hourly").path("precipitation");double recent=0;for(int i=0;i<times.size();i++){long at=times.get(i).asLong()*1000;if(at>=observed-7200000&&at<=observed)recent+=rain.path(i).asDouble();}
      var result=Api.map("weather",weather(current.path("weather_code").asInt(),recent),"observedAt",observed,"provider","Open-Meteo","attributionUrl","https://open-meteo.com/");
      if(cache.size()>500)cache.clear();cache.put(key,new Entry(now+900000,result));return result;
    }catch(InterruptedException e){Thread.currentThread().interrupt();throw new Api.Failure(503,"WEATHER_UNAVAILABLE","天气暂不可用，可手动选择");}
    catch(Exception e){throw new Api.Failure(503,"WEATHER_UNAVAILABLE","天气暂不可用，可手动选择");}
  }
  /**
   * 要求有限数值且不超出经纬度边界，再四舍五入到一位小数。
   */
  static double coordinate(Object value,int max){if(!(value instanceof Number n)||!Double.isFinite(n.doubleValue())||Math.abs(n.doubleValue())>max)throw Api.fail(400,"定位坐标无效");return Math.round(n.doubleValue()*10)/10d;}
}
/**
 * 庄园天气的登录用户接口。
 * 将请求中的坐标和当前用户编号交给天气服务校验与查询。
 */
@RestController
@RequestMapping("/api/island")
class IslandWeatherController {
  final Actors actors;final IslandWeatherService weather;
  IslandWeatherController(Actors actors,IslandWeatherService weather){this.actors=actors;this.weather=weather;}
  /**
   * 同步当前用户指定坐标的场景天气。
   */
  @PostMapping("/weather")Object weather(@RequestBody Map<String,Object> body){return Api.ok(weather.get(actors.id(),body));}
}
