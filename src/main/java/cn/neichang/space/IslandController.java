package cn.neichang.space;
import java.util.*;
import org.springframework.web.bind.annotation.*;
/**
 * 读者庄园与管理员庄园管理接口。
 * 读者操作绑定当前账号；管理员入口检查管理员身份，等级预览仅返回解锁配置。
 */
@RestController
@RequestMapping("/api")
class IslandController {
  final Actors actors;final IslandService islands;
  IslandController(Actors actors,IslandService islands){this.actors=actors;this.islands=islands;}
  /**
   * 读取本人庄园成长视图。
   */
  @GetMapping("/island") Object me(){return Api.ok(islands.view(actors.id()));}
  /**
   * 同步本人尚未结算的成长奖励。
   */
  @PostMapping("/island/sync") Object sync(){return Api.ok(islands.sync(actors.id()));}
  /**
   * 分页查询本人成长流水。
   */
  @GetMapping("/island/events") Object events(@RequestParam(defaultValue="1")int page){return Api.ok(islands.events(actors.id(),page));}
  /**
   * 由管理员搜索庄园用户。
   */
  @GetMapping("/admin/islands") Object users(@RequestParam(defaultValue="")String q,@RequestParam(defaultValue="1")int page){actors.admin();if(q.length()>120)throw Api.fail(400,"搜索内容过长");return Api.ok(islands.users(q,page));}
  /**
   * 由管理员读取各等级解锁配置。
   * 仅返回等级对应的解锁配置，不调用实际等级调整方法。
   */
  @GetMapping("/admin/islands/preview-levels") Object preview(){actors.admin();var levels=new LinkedHashMap<String,Object>();for(int n=1;n<=IslandRules.MAX_LEVEL;n++)levels.put(String.valueOf(n),IslandRules.unlocked(n));return Api.ok(Api.map("levels",levels));}
  /**
   * 由管理员查看指定用户的成长及流水。
   */
  @GetMapping("/admin/islands/{id}") Object user(@PathVariable long id){actors.admin();return Api.ok(Api.map("progress",islands.view(id),"events",islands.events(id,1)));}
  /**
   * 由管理员同步指定用户成长。
   */
  @PostMapping("/admin/islands/{id}/sync") Object syncUser(@PathVariable long id){actors.admin();return Api.ok(islands.sync(id));}
  /**
   * 由管理员提交带版本和原因的等级调整。
   */
  @PostMapping("/admin/islands/{id}/level") Object level(@PathVariable long id,@RequestBody Map<String,Object> body){long admin=Api.num(actors.admin(),"id");return Api.ok(islands.setLevel(admin,id,body));}
}
