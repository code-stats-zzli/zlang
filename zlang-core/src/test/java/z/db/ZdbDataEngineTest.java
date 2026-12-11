package z.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.db.api.ResultSet;
import z.db.data.engine.SqlResult;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 验证 zdb 统一引擎同时承载关系表与对象数据面板两套执行能力。 */
class ZdbDataEngineTest {
    @Test
    void bothEnginesWork(@TempDir Path dir) throws Exception {
        try (ZdbDataEngine engine = ZdbDataEngine.open(dir)) {
            // 关系表侧：zdb 原有能力
            assertFalse(engine.tableSql("CREATE TABLE t (id INT PRIMARY KEY, name VARCHAR(20));").isEmpty());
            engine.tableSql("INSERT INTO t VALUES (1, 'Alice');");
            List<ResultSet> rows = engine.tableSql("SELECT * FROM t;");
            assertFalse(rows.isEmpty());

            // 对象数据面板侧：迁入的 Z SQL 能力
            List<SqlResult> results = engine.dataSql(
                    "CREATE CLASS Counter (value int DEFAULT 0);"
                    + "ALTER CLASS Counter ADD METHOD bump AS $$public int bump(int x) {"
                    + " this.value = this.value + x; return this.value; }$$;"
                    + "INSERT INTO Counter (value) VALUES (10) RETURN OID;"
                    + "CALL @1.bump(5);"
                    + "SELECT value FROM Counter WHERE OID = @1;");
            for (SqlResult r : results) {
                assertTrue(r.ok(), r.render());
            }
            SqlResult last = results.get(results.size() - 1);
            assertTrue(last.render().contains("15"), last.render());

            assertNotNull(engine.catalog());
            assertNotNull(engine.store());
        }
    }
}
