package z;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.db.data.engine.SqlEngine;
import z.db.data.engine.SqlResult;
import z.db.data.store.Catalog;
import z.db.data.store.CommandLog;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** SQL 数据平面端到端测试：CRUD、方法调用、事务、WAL、重启恢复。 */
class SqlEngineTest {

    private static final String COUNTER_SOURCE =
            "public class Counter {\n" +
            "  private int value;\n" +
            "  private int step;\n" +
            "  public Counter(int value, int step) { this.value = value; this.step = step; }\n" +
            "  public int inc() { this.value = this.value + this.step; return this.value; }\n" +
            "}";

    @Test
    void ddlAndDmlCrud(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir);
        ok(engine, "CREATE CLASS Counter (value int DEFAULT 0, step int DEFAULT 1);");

        SqlResult ins = ok(engine, "INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID;");
        assertTrue(ins.render().contains("@1"));

        SqlResult sel = ok(engine, "SELECT OID, value, step FROM Counter WHERE value >= 10;");
        assertTrue(sel.render().contains("10"), sel.render());
        assertEquals(1, sel.rows.size());

        ok(engine, "UPDATE Counter SET value = 99 WHERE OID = @1;");
        SqlResult sel2 = ok(engine, "SELECT value FROM Counter WHERE OID = @1;");
        assertTrue(sel2.render().contains("99"), sel2.render());

        ok(engine, "DELETE FROM Counter WHERE OID = @1;");
        SqlResult sel3 = ok(engine, "SELECT OID FROM Counter;");
        assertEquals(0, sel3.rows.size());
    }

    @Test
    void alterClassAddFieldFillsDefault(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir);
        ok(engine, "CREATE CLASS Player (hp int DEFAULT 100);");
        ok(engine, "INSERT INTO Player (hp) VALUES (80);");
        ok(engine, "ALTER CLASS Player ADD FIELD level int DEFAULT 1;");
        SqlResult sel = ok(engine, "SELECT hp, level FROM Player WHERE OID = @1;");
        assertTrue(sel.render().contains("1"), sel.render());
        assertEquals("1", String.valueOf(sel.rows.get(0).get("level")));
    }

    @Test
    void createFromSourceAndCallMethod(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir, line -> {});
        String cmd = "CREATE CLASS Counter FROM SOURCE \"" + COUNTER_SOURCE.replace("\n", "\\n").replace("\"", "\\\"") + "\";";
        ok(engine, cmd);
        ok(engine, "INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID;");

        SqlResult call = ok(engine, "CALL @1.inc();");
        assertTrue(call.render().contains("12"), call.render());
        SqlResult sel = ok(engine, "SELECT value FROM Counter WHERE OID = @1;");
        assertTrue(sel.render().contains("12"), sel.render());
    }

    @Test
    void failedCommandDoesNotWriteLog(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir);
        ok(engine, "CREATE CLASS T (a int DEFAULT 0);");
        long before = new CommandLog(dir).readAll().size();
        SqlResult bad = engine.sql("INSERT INTO NoSuchClass (a) VALUES (1);");
        assertTrue(!bad.ok());
        assertEquals(before, new CommandLog(dir).readAll().size());
    }

    @Test
    void transactionRollbackAndCommit(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir);
        ok(engine, "CREATE CLASS T (a int DEFAULT 0);");
        ok(engine, "INSERT INTO T (a) VALUES (1);");

        ok(engine, "BEGIN;");
        ok(engine, "INSERT INTO T (a) VALUES (2);");
        ok(engine, "ROLLBACK;");
        assertEquals(1, engine.store().count("T"));

        ok(engine, "BEGIN;");
        ok(engine, "INSERT INTO T (a) VALUES (3);");
        ok(engine, "COMMIT;");
        assertEquals(2, engine.store().count("T"));
    }

    @Test
    void restartRecoversFromRunDirectory(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir);
        ok(engine, "CREATE CLASS Counter (value int DEFAULT 0, step int DEFAULT 1);");
        ok(engine, "INSERT INTO Counter (value, step) VALUES (7, 3);");
        ok(engine, "UPDATE Counter SET value = 42 WHERE OID = @1;");
        ok(engine, "CHECKPOINT;");

        SqlEngine reopened = SqlEngine.open(dir);
        assertEquals(1, reopened.store().count("Counter"));
        SqlResult sel = ok(reopened, "SELECT value FROM Counter WHERE OID = @1;");
        assertTrue(sel.render().contains("42"), sel.render());
    }

    @Test
    void committedTransactionSurvivesRestart(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir);
        ok(engine, "CREATE CLASS T (a int DEFAULT 0);");
        ok(engine, "BEGIN;");
        ok(engine, "INSERT INTO T (a) VALUES (11);");
        ok(engine, "INSERT INTO T (a) VALUES (22);");
        ok(engine, "COMMIT;");

        SqlEngine reopened = SqlEngine.open(dir);
        assertEquals(2, reopened.store().count("T"));
        SqlResult sel = ok(reopened, "SELECT a FROM T;");
        assertTrue(sel.render().contains("11"), sel.render());
        assertTrue(sel.render().contains("22"), sel.render());
    }

    @Test
    void readOnlyCommandsAreNotLogged(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir);
        ok(engine, "CREATE CLASS T (a int DEFAULT 0);");
        ok(engine, "INSERT INTO T (a) VALUES (1);");
        long before = new CommandLog(dir).readAll().size();
        ok(engine, "SELECT a FROM T;");
        ok(engine, "SHOW CLASSES;");
        ok(engine, "DESCRIBE CLASS T;");
        assertEquals(before, new CommandLog(dir).readAll().size());
    }

    @Test
    void modifyFieldWideningWorks(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir);
        ok(engine, "CREATE CLASS M (v int DEFAULT 1);");
        ok(engine, "INSERT INTO M (v) VALUES (5);");
        ok(engine, "ALTER CLASS M MODIFY FIELD v FROM int TO long;");
        SqlResult sel = ok(engine, "SELECT v FROM M WHERE OID = @1;");
        assertTrue(sel.render().contains("5"), sel.render());
    }

    @Test
    void showAndDescribe(@TempDir Path dir) throws Exception {
        SqlEngine engine = SqlEngine.open(dir);
        ok(engine, "CREATE CLASS Counter (value int DEFAULT 0);");
        SqlResult show = ok(engine, "SHOW CLASSES;");
        assertTrue(show.render().contains("Counter"));
        SqlResult describe = ok(engine, "DESCRIBE CLASS Counter;");
        assertTrue(describe.render().contains("value"));
    }

    private static SqlResult ok(SqlEngine engine, String sql) {
        SqlResult r = engine.sql(sql);
        assertTrue(r.ok(), sql + " -> " + r.render());
        return r;
    }
}