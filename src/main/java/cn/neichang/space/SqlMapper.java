package cn.neichang.space;

import java.util.*;
import org.apache.ibatis.annotations.*;

/**
 * Store 使用的通用 MyBatis SQL 执行接口。
 * SQL 模板由服务端业务代码提供；Provider 将问号参数转换为 MyBatis 绑定参数。
 */
@Mapper
interface SqlMapper {
  /**
   * 执行服务端提供的参数化查询，返回多行 Map。
   */
  @SelectProvider(type = Provider.class, method = "sql")
  List<Map<String, Object>> query(Command command);

  /**
   * 将单值查询映射为 Long，供计数或标量读取使用。
   */
  @SelectProvider(type = Provider.class, method = "sql")
  Long scalar(Command command);

  /**
   * 执行更新或删除等 SQL，返回受影响行数。
   */
  @UpdateProvider(type = Provider.class, method = "sql")
  int execute(Command command);

  /**
   * 执行插入并将数据库生成的主键回填到 Command.id。
   */
  @InsertProvider(type = Provider.class, method = "sql")
  @Options(useGeneratedKeys = true, keyProperty = "id")
  int insert(Command command);

  /**
   * 一次 SQL 执行的模板、绑定参数及插入主键回填容器。
   */
  class Command {
    public final String statement;
    public final Object[] args;
    public Long id;

    Command(String sql, Object... args) {
      this.statement = sql;
      this.args = args;
    }
  }

  /**
   * MyBatis SQL 提供器，将可信模板与绑定参数连接起来。
   */
  class Provider {
    // SQL text comes only from trusted service code, never an HTTP parameter.
    /**
     * 将服务端 SQL 中的问号依次转换为 MyBatis 绑定参数表达式。
     * 参数值经 args 绑定，不拼接到 SQL；问号数量必须与实参数量一致，模板本身只能来自可信业务代码。
     */
    public static String sql(Command command) {
      StringBuilder sql = new StringBuilder();
      int index = 0;
      for (char c : command.statement.toCharArray())
        sql.append(
            c == '?' ? "#{args[" + (index++) + "],javaType=java.lang.Object}" : String.valueOf(c));
      if (index != command.args.length) throw new IllegalArgumentException("SQL binding count");
      return sql.toString();
    }
  }
}
