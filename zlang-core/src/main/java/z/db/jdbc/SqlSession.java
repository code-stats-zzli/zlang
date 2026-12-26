package z.db.jdbc;

import z.db.api.ResultSet;

import java.util.Collections;
import java.util.List;

/** JdbcProxy 底层会话抽象：可由 Java 内存 zdb 或 Z 语言 zdb 服务实现。 */
public interface SqlSession {
    List<ResultSet> executeAll(String sql);
    boolean hasTransaction();
    void close();

    default ResultSet execute(String sql) {
        List<ResultSet> results = executeAll(sql);
        return results.isEmpty() ? ResultSet.empty(-1) : results.get(results.size() - 1);
    }

    default List<String> listTables() {
        return Collections.emptyList();
    }
}
