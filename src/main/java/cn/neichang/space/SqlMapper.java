package cn.neichang.space;

import java.util.*;
import org.apache.ibatis.annotations.*;

@Mapper
interface SqlMapper {
  @SelectProvider(type = Provider.class, method = "sql")
  List<Map<String, Object>> query(Command command);

  @SelectProvider(type = Provider.class, method = "sql")
  Long scalar(Command command);

  @UpdateProvider(type = Provider.class, method = "sql")
  int execute(Command command);

  @InsertProvider(type = Provider.class, method = "sql")
  @Options(useGeneratedKeys = true, keyProperty = "id")
  int insert(Command command);

  class Command {
    public final String statement;
    public final Object[] args;
    public Long id;

    Command(String sql, Object... args) {
      this.statement = sql;
      this.args = args;
    }
  }

  class Provider {
    // SQL text comes only from trusted service code, never an HTTP parameter.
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
