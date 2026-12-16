package cn.neichang.space;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;
import tools.jackson.databind.ObjectMapper;

/** Bounded, catalog-grounded retrieval. All expansion and scoring rules live in Java. */
/**
 * 可解释的主题检索与条件解析规则。
 * 主题别名、字段权重及关联词来自配置；显式的并且、或者、排除和可借条件转换为可验证的检索计划。
 */
final class RecommendationSearch {
  /**
   * 配置中的受控主题：标准名称、别名、分类标记及核心和辅助关联词。
   */
  record Concept(String name, List<String> aliases, boolean category, List<String> core, List<String> support) {}
  /**
   * 检索条件计划：组内词项为或者关系，组间为并且关系，排除与可借过滤单独保存。
   */
  record Plan(List<List<String>> groups, List<String> negative, boolean availableOnly,
              boolean excludeBorrowed, List<String> originalTopics, String source) {
    /**
     * 判断是否存在正向主题条件组。
     */
    boolean active() { return !groups.isEmpty(); }
    /**
     * 将各条件组的主题展平并去重。
     */
    List<String> topics() { return groups.stream().flatMap(Collection::stream).distinct().toList(); }
    /**
     * 将检索计划转换为可展示和可追溯的条件说明。
     */
    Map<String,Object> view() {
      return Api.map("positiveTags",topics(),"negativeTags",negative,"requiredGroups",groups,
          "availableOnly",availableOnly,"excludeBorrowed",excludeBorrowed);
    }
  }
  /**
   * 主题命中结果：匹配等级、加权分数及可解释证据。
   */
  record Hit(int rank, double score, List<Map<String,Object>> evidence) {
    /**
     * 匹配等级大于零时表示命中。
     */
    boolean matched() { return rank > 0; }
  }
  final String version;
  final Map<String,Double> fields = new LinkedHashMap<>(), relations = new LinkedHashMap<>();
  final List<Concept> concepts = new ArrayList<>();
  final Map<String,Concept> aliases = new LinkedHashMap<>();
  final double minimumScore;

  /**
   * 读取并校验主题检索配置、权重、概念和别名，配置不一致时拒绝初始化。
   */
  @SuppressWarnings("unchecked")
  RecommendationSearch(ObjectMapper json) {
    try (var stream = getClass().getResourceAsStream("/recommendation-search.json")) {
      if(stream==null) throw new IllegalStateException("Missing recommendation search configuration");
      var config=json.readValue(stream,Map.class);
      version=Objects.toString(config.get("version"));
      if(!version.matches("[a-z0-9][a-z0-9.-]{0,39}")) throw new IllegalStateException("Invalid rule version");
      for(var entry:((Map<String,Number>)config.get("fields")).entrySet()) fields.put(entry.getKey(),entry.getValue().doubleValue());
      for(var entry:((Map<String,Number>)config.get("relations")).entrySet()) relations.put(entry.getKey(),entry.getValue().doubleValue());
      minimumScore=((Number)config.get("minimumScore")).doubleValue();
      if(!fields.keySet().equals(Set.of("title","tag","category","author","summary"))
          || !relations.keySet().equals(Set.of("direct","core","support"))
          || fields.values().stream().anyMatch(v->!Double.isFinite(v)||v<=0||v>100)
          || relations.values().stream().anyMatch(v->!Double.isFinite(v)||v<=0||v>1)
          || !Double.isFinite(minimumScore)||minimumScore<=0
          || !(relations.get("direct")>relations.get("core") && relations.get("core")>relations.get("support")))
        throw new IllegalStateException("Invalid search weights");
      var entries=(List<Map<String,Object>>)config.get("concepts");
      if(entries.size()>60) throw new IllegalStateException("Too many search concepts");
      for(var entry:entries) {
        var c=new Concept((String)entry.get("name"),RecommendationService.tags(entry.get("aliases")),
            Boolean.TRUE.equals(entry.get("category")),RecommendationService.tags(entry.get("core")),RecommendationService.tags(entry.get("support")));
        if(c.name()==null || c.name().isBlank() || c.name().length()>40 || c.aliases().isEmpty()) throw new IllegalStateException("Invalid concept");
        concepts.add(c);
        for(String alias:c.aliases()) if(aliases.putIfAbsent(normalize(alias),c)!=null) throw new IllegalStateException("Duplicate search alias");
      }
    } catch(Exception ex) { throw new IllegalStateException("Invalid recommendation search configuration",ex); }
  }

  /**
   * 返回受控主题名称、别名和分类标记，供界面和模型解析参考。
   */
  List<Map<String,Object>> hints() {
    return concepts.stream().map(c->Api.map("name",c.name(),"aliases",c.aliases(),"category",c.category())).toList();
  }
  /**
   * 用 NFKC 统一兼容字符、转小写并折叠空白，减少同义输入差异。
   */
  static String normalize(String text) {
    return Normalizer.normalize(text,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("\\s+"," ").strip();
  }
  /**
   * 进行转义后的词项匹配；含拉丁字母或数字时额外限制词边界。
   */
  static boolean contains(String value,String term) {
    if(term.isBlank()) return false;
    String expression=Pattern.quote(term).replace(" ","\\E\\s*\\Q");
    if(term.matches(".*[a-z0-9].*")) expression="(?<![a-z0-9])"+expression+"(?![a-z0-9])";
    return Pattern.compile(expression).matcher(value).find();
  }
  /**
   * 清理修饰词并将已知别名转换为受控主题名称，未知具体主题保留原意。
   */
  String canonical(String term) {
    String cleaned=clean(term);
    var concept=aliases.get(normalize(cleaned));
    return concept==null?cleaned:concept.name();
  }
  /**
   * 去除常见推荐请求前缀、书籍修饰后缀和首尾标点，保留主题主体。
   */
  static String clean(String text) {
    String value=normalize(text).replaceAll("^[\\s,，;；。:：]+|[\\s,，;；。:：]+$","").strip();
    value=value.replaceAll("^(?:(?:我)?(?:想要|想了解|想学习|想看看|想看|想读)|给我推荐|帮我找|请推荐|请帮我找|推荐一些|推荐|关于|有关|最近|一些)+\\s*","").strip();
    for(int i=0;i<3;i++) value=value.replaceAll("(?:相关的内容|相关内容|相关书籍|相关的书|相关|方面的书|类的书|类书籍|类书|的书籍|的图书|的书|书籍|图书|内容|题材|作品)$","").strip();
    return value;
  }
  /**
   * 创建条件无法可靠解析的 422 错误，要求调用方明确主题与排除条件。
   */
  static Api.Failure ambiguous() { return Api.fail(422,"阅读条件无法安全解析，请简化为主题、明确的‘不要…’和可借条件。"); }

  /**
   * 从原文或结构化条件构建检索计划。
   * 有原文时由规则重新校验逻辑关系和否定，模型提取结果不能省略原文的硬性条件。
   */
  Plan plan(Map<String,Object> input) {
    for(String flag:List.of("availableOnly","excludeBorrowed"))
      if(input.get(flag)!=null && !(input.get(flag) instanceof Boolean)) throw Api.fail(400,flag+" 必须为布尔值");
    String text=Api.optional(input,"text",500);
    if(!text.isEmpty()) {
      Plan raw=parse(text);
      // Original text enforces conjunctions and negations even if a model omits them.
      return new Plan(raw.groups(),raw.negative(),raw.availableOnly()||Boolean.TRUE.equals(input.get("availableOnly")),
          raw.excludeBorrowed()||Boolean.TRUE.equals(input.get("excludeBorrowed")),raw.originalTopics(),"rules_validated");
    }
    var positive=RecommendationService.tags(input.get("positiveTags"));
    var required=RecommendationService.tags(input.get("requiredTags"));
    var negative=RecommendationService.tags(input.get("negativeTags")).stream().map(this::canonical).distinct().toList();
    String mode=Objects.toString(input.get("matchMode"),"any");
    if(!Set.of("any","all").contains(mode)) throw Api.fail(400,"不支持的主题组合方式");
    var groups=new ArrayList<List<String>>();
    if(mode.equals("all")) for(String tag:positive) groups.add(List.of(canonical(tag)));
    else if(!positive.isEmpty()) groups.add(positive.stream().map(this::canonical).distinct().toList());
    for(String tag:required) groups.add(List.of(canonical(tag)));
    return new Plan(groups,negative,Boolean.TRUE.equals(input.get("availableOnly")),Boolean.TRUE.equals(input.get("excludeBorrowed")),positive,"structured");
  }

  /**
   * 解析支持的并且、或者、排除、当前可借和排除借过条件。
   * 组内是或者、组间是并且；复杂混合逻辑与无法明确解释的否定直接拒绝，不猜测操作优先级。
   */
  Plan parse(String text) {
    String value=normalize(text);
    if(value.matches(".*(?:除非|不是不|不一定|不排除|除外|除了|但是要|但要|而是|如果|否则|删除|修改库存|取消预约|密码|个人明细).*")) throw ambiguous();
    boolean available=value.matches(".*(?:当前|现在)?可借.*");
    boolean history=value.matches(".*(?:排除|不要|不看|没)(?:历史)?借过.*");
    value=value.replaceAll("(?:只看|仅看|只要|仅推荐|只推荐|仅|而且要|而且|并且)?(?:当前|现在)?可借(?:的书籍|的图书|的书|的)?","")
        .replaceAll("(?:排除|不要|不看|没)(?:历史)?借过(?:的)?","");
    var negation=Pattern.compile("(?:但是|但|不过)?(?:不太喜欢|不要|不想看|不想读|不喜欢|排除|不包含|不含|别推荐|不看)").matcher(value);
    String positive=value, negative="";
    if(negation.find()) {
      positive=value.substring(0,negation.start()); negative=value.substring(negation.end());
      if(clean(negative).isBlank()) throw ambiguous();
      if(negative.matches(".*(?:但要|而要|只要|但是|除了|除外|不要|不喜欢|排除|的后端|的前端).*")) throw ambiguous();
    }
    if(positive.matches(".*(?:不|别|仅限|只要).*")) throw ambiguous();
    var groups=new ArrayList<List<String>>();
    String expression=clean(positive).replaceAll("(?:都要|都可以|均可)$","").strip();
    // Mixed OR/AND expressions require explicit UI conditions rather than guessing precedence.
    if(expression.matches(".*(?:或|或者).*")) {
      if(expression.matches(".*(?:并且|同时|以及|都要|和|与).*")) throw ambiguous();
      var terms=new ArrayList<String>();
      for(String part:expression.split("或者|或",-1)) {
        var branch=terms(part);
        if(branch.size()!=1) throw ambiguous();
        terms.addAll(branch);
      }
      if(!terms.isEmpty()) groups.add(terms.stream().distinct().toList());
    } else if(!expression.isBlank()) {
      for(String part:expression.split("并且|同时|以及|和|与|、|[,，;；]")) {
        // Preserve canonical category names containing 与 before splitting.
        if(part.isBlank()) continue;
        for(String term:terms(part)) groups.add(List.of(term));
      }
      if(aliases.containsKey(normalize(expression))) { groups.clear(); groups.add(List.of(canonical(expression))); }
    }
    var exclusions=new ArrayList<String>();
    if(!negative.isBlank()) {
      for(String part:negative.split("或者|或|和|与|以及|、|[,，;；]")) if(!clean(part).isBlank()) exclusions.addAll(terms(part));
      if(exclusions.isEmpty()) throw ambiguous();
    }
    if(groups.size()>15 || exclusions.size()>15) throw ambiguous();
    if(groups.isEmpty()&&exclusions.isEmpty()&&!available&&!history) throw ambiguous();
    return new Plan(groups,exclusions.stream().distinct().toList(),available,history,
        expression.isBlank()?List.of():List.of(expression),"rules");
  }

  /**
   * 将单个子句识别为受控主题或保留的具体主题。
   * 别名按长度优先消解；未识别的具体描述保留，避免因其中的分类片段扩大匹配范围。
   */
  List<String> terms(String clause) {
    String value=clean(clause);
    if(value.isBlank()) return List.of();
    if(value.length()>80 || value.matches(".*(?:[()（）]|不是|不含|不要|不喜欢|排除|\\bnot\\b).*")) throw ambiguous();
    if(aliases.containsKey(value)) return List.of(aliases.get(value).name());
    var found=new LinkedHashSet<String>();
    String remaining=value;
    var names=aliases.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed()).toList();
    for(String alias:names) {
      if(contains(remaining,alias)) {
        found.add(aliases.get(alias).name());
        String regex=Pattern.quote(alias);
        if(alias.matches(".*[a-z0-9].*")) regex="(?<![a-z0-9])"+regex+"(?![a-z0-9])";
        remaining=remaining.replaceAll(regex," ");
      }
    }
    remaining=remaining.replaceAll("^[\\s:：]+|[\\s:：]+$","").strip();
    if(!remaining.isBlank()) {
      // Preserve unknown specific topics instead of interpreting a category fragment broadly.
      if(!found.isEmpty() && !value.matches(".*\\s.*")) return List.of(value);
      if(remaining.codePointCount(0,remaining.length())>40) throw ambiguous();
      found.add(remaining);
    }
    return new ArrayList<>(found);
  }

  /**
   * 对每个条件组选择最优命中，要求所有组满足，再检查最低分。
   * 最终等级取各组中最低等级，保证强条件中的弱匹配不会被其他高分掩盖。
   */
  Hit match(Plan plan,Map<String,Object> book,Set<String> tags) {
    if(!plan.active()) return new Hit(0,0,List.of());
    int rank=3; double score=0;
    var evidence=new ArrayList<Map<String,Object>>();
    // 每组至少命中一个词；多个组必须全部满足，避免把用户的并且条件退化为任选其一。
    for(var group:plan.groups()) {
      Hit best=new Hit(0,0,List.of());
      for(String term:group) {
        Hit hit=matchTerm(term,book,tags,true);
        if(hit.rank()>best.rank() || hit.rank()==best.rank()&&hit.score()>best.score()) best=hit;
      }
      if(!best.matched()) return new Hit(0,0,List.of());
      rank=Math.min(rank,best.rank()); score+=best.score(); evidence.addAll(best.evidence());
    }
    return score>=minimumScore?new Hit(rank,score,evidence):new Hit(0,0,List.of());
  }
  /**
   * 按直接或核心关联判断排除词，不用辅助学习关联扩大排除范围。
   */
  boolean excludes(String term,Map<String,Object> book,Set<String> tags) { return matchTerm(term,book,tags,false).matched(); }
  /**
   * 依次尝试直接、核心与可选辅助关联，优先返回更明确的命中。
   */
  Hit matchTerm(String term,Map<String,Object> book,Set<String> tags,boolean support) {
    Concept concept=aliases.get(normalize(term));
    Hit direct=best(term,concept==null?List.of(term):concept.aliases(),book,tags,"direct",3);
    if(direct.matched()||concept==null) return direct;
    Hit core=best(term,concept.core(),book,tags,"core",2);
    if(core.matched()||!support) return core;
    return best(term,concept.support(),book,tags,"support",1);
  }
  /**
   * 按字段权重和关系权重选取单个主题的最佳命中证据。
   * 标签、分类和作者采用完整值比较；书名及符合长度要求的简介使用词项匹配。
   */
  Hit best(String topic,List<String> words,Map<String,Object> book,Set<String> tags,String relation,int rank) {
    double score=0; Map<String,Object> evidence=null;
    for(String word:words) for(String field:fields.keySet()) {
      var values=field.equals("tag")?tags:List.of(Api.str(book,field));
      for(String value:values) {
        String candidate=normalize(value), term=normalize(word);
        boolean hit=field.equals("tag")||field.equals("category")||field.equals("author")
            ? candidate.equals(term) : (!field.equals("summary")||term.length()>1)&&contains(candidate,term);
        double weight=fields.get(field)*relations.get(relation);
        if(hit&&weight>score) {
          score=weight; evidence=Api.map("topic",topic,"matchedTerm",word,"field",field,
              "value",value.length()>120?value.substring(0,120)+"…":value,"relation",relation);
        }
      }
    }
    return evidence==null?new Hit(0,0,List.of()):new Hit(rank,score,List.of(evidence));
  }
  /**
   * 把命中字段与词项转换为可展示的确定性解释文字。
   */
  static String explain(Map<String,Object> evidence) {
    String field=switch(Api.str(evidence,"field")) { case "tag"->"主题标签";case "title"->"书名";case "category"->"分类";case "author"->"作者";default->"简介";};
    return "“"+evidence.get("topic")+"”："+field+"命中“"+evidence.get("matchedTerm")+"”";
  }
}
