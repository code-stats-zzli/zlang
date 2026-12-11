package z;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.db.data.engine.SqlEngine;
import z.db.data.engine.SqlResult;
import z.db.data.store.CommandLog;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 从 omni-dev 迁移的 SQL 执行能力：RUN、$$ 美元块、关键字标识符与 DDL 修复。 */
class SqlRunTest {

    private static SqlResult ok(SqlEngine engine, String sql) {
        SqlResult result = engine.sql(sql);
        assertTrue(result.ok(), sql + " -> " + result.render());
        return result;
    }

    @Test
    void runSourceWithDollarBlock(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir, line -> {});
        SqlResult result = ok(engine, "RUN SOURCE $$fn main() { print(42); }$$;");
        assertTrue(result.render().contains("42"), result.render());
        // RUN 是求值命令，不写 WAL，否则每次打开运行目录都会重放历史执行。
        assertEquals(0, new CommandLog(dir).readAll().size());
    }

    @Test
    void runClassCallsMethodOnEveryInstance(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir, line -> {});
        ok(engine, "CREATE CLASS Acc (total int DEFAULT 0);");
        ok(engine, "INSERT INTO Acc (total) VALUES (1);");
        ok(engine, "INSERT INTO Acc (total) VALUES (3);");
        // 方法体引用 this.total：验证 ADD_METHOD 探针已带上已有字段。
        ok(engine, "ALTER CLASS Acc ADD METHOD bump AS $$public int bump(int x) { "
                + "this.total = this.total + x; return this.total; }$$;");

        SqlResult run = ok(engine, "RUN CLASS Acc CALL bump(2);");
        assertEquals(2, run.rows.size());
        assertTrue(run.message.contains("成功 2"), run.message);

        SqlResult select = ok(engine, "SELECT total FROM Acc;");
        assertTrue(select.render().contains("3"), select.render());
        assertTrue(select.render().contains("5"), select.render());
    }

    @Test
    void keywordNamesAndCreateOrReplace(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir, line -> {});
        ok(engine, "CREATE CLASS K (add int DEFAULT 1, from int DEFAULT 2);");
        ok(engine, "CREATE OR REPLACE CLASS K (add int DEFAULT 7, from int DEFAULT 8);");
        ok(engine, "INSERT INTO K (add, from) VALUES (10, 20) RETURN OID;");

        SqlResult select = ok(engine, "SELECT add, from FROM K;");
        assertTrue(select.render().contains("10"), select.render());
        assertTrue(select.render().contains("20"), select.render());
    }
}
