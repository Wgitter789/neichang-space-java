package cn.neichang.space;

import java.time.*;
import java.util.*;

/**
 * 庄园成长的纯计算规则。
 * 经验按有效学习时长及等级阈值计算；此类不访问数据库，便于和持久化、接口职责分开阅读。
 */
final class IslandRules {
  static final String VERSION="lib-manor-1";
  static final int MAX_LEVEL=20,XP_PER_LEVEL=50;
  /**
   * 以毫秒时间戳表示的起止区间，供区间合并、求交或按日拆分使用。
   */
  record Span(long start,long end) {}
  /**
   * 按完整小时计算每日学习经验：不足两小时为零，两小时 15，此后每小时增加 5，最多 35。
   */
  static int studyExperience(long minutes){long h=Math.min(6,minutes/60);return h<2?0:(int)(15+(h-2)*5);}
  /**
   * 将经验按每级 50 换算为等级，最低一级、最高二十级。
   */
  static int level(long experience){return (int)Math.min(MAX_LEVEL,Math.max(0,experience)/XP_PER_LEVEL+1);}
  /**
   * 返回指定等级起点所需的累计经验。
   */
  static long threshold(int level){return (long)(level-1)*XP_PER_LEVEL;}
  /**
   * 合并重叠或相邻的学习区间，换算完整分钟并最多计 360 分钟。
   * 先求毫秒并集再换算，避免重复区间计时及逐段舍入造成的偏差。
   */
  static long mergedMinutes(List<Span> spans){
    // 先过滤无效区间再按起点排序，后续扫描只需维护当前并集的起止点。
    var sorted=spans.stream().filter(s->s.end>s.start).sorted(Comparator.comparingLong(Span::start)).toList();long sum=0,a=-1,b=-1;
    for(var s:sorted){if(a<0){a=s.start;b=s.end;}else if(s.start<=b)b=Math.max(b,s.end);else{sum+=b-a;a=s.start;b=s.end;}}
    if(a>=0)sum+=b-a;return Math.min(360,sum/60000);
  }
  /**
   * 按上海时区午夜把使用区间拆分到各自然日，供每日成长结算。
   */
  static Map<LocalDate,List<Span>> split(long start,long end){
    var out=new TreeMap<LocalDate,List<Span>>();
    while(start<end){var day=Instant.ofEpochMilli(start).atZone(Catalog.ZONE).toLocalDate();long next=day.plusDays(1).atStartOfDay(Catalog.ZONE).toInstant().toEpochMilli();long finish=Math.min(next,end);out.computeIfAbsent(day,k->new ArrayList<>()).add(new Span(start,finish));start=finish;}return out;
  }
  /**
   * 按等级返回解锁元素列表的前缀，返回范围限制在一至二十级。
   */
  static List<String> unlocked(int level){
    var groups=List.of("Island","MeadowGrass","StreamPlants","SteppingPaths","MainHouse","GardenShrubs","FlowerBorders","Fences","Bridge","Dog","CherryTree","Chicken01","PottedGarden","Windmill","Chicken02","Grove","GardenFurnishings","WindowGarden","EdgeVines","FinishingTouches");
    return groups.subList(0,Math.max(1,Math.min(MAX_LEVEL,level)));
  }
}
