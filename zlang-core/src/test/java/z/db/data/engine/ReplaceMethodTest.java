package z.db.data.engine;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ALTER CLASS ... REPLACE METHOD 单步替换方法体，且纳入事务与静态校验。 */
class ReplaceMethodTest {

    @Test
    void replaceMethodUpdatesBodyAndRollsBackWithTransaction() throws Exception {
        Path dir = Files.createTempDirectory("z-replace-method");
        SqlEngine engine = SqlEngine.open(dir);
        exec(engine, "CREATE OR REPLACE CLASS Evolver (generation int DEFAULT 0);");
        exec(engine, "INSERT INTO Evolver (generation) VALUES (0) RETURN OID;");
        exec(engine, "ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) { return x + 1; }$$;");
        assertTrue(engine.sql("RUN CLASS Evolver CALL policy(10);").render().contains("| OK | 11"));

        exec(engine, "BEGIN;");
        exec(engine, "ALTER CLASS Evolver REPLACE METHOD policy AS $$public int policy(int x) { return x * 2; }$$;");
        assertTrue(engine.sql("RUN CLASS Evolver CALL policy(10);").render().contains("| OK | 20"));
        exec(engine, "COMMIT;");
        assertTrue(engine.sql("DESCRIBE CLASS Evolver;").render().contains("Evolver | 3 |"));

        exec(engine, "BEGIN;");
        exec(engine, "ALTER CLASS Evolver REPLACE METHOD policy AS $$public int policy(int x) { return x - 1; }$$;");
        assertTrue(engine.sql("RUN CLASS Evolver CALL policy(10);").render().contains("| OK | 9"));
        exec(engine, "ROLLBACK;");
        String after = engine.sql("DESCRIBE CLASS Evolver;").render();
        assertTrue(after.contains("Evolver | 3 |"), after);
        assertTrue(engine.sql("RUN CLASS Evolver CALL policy(10);").render().contains("| OK | 20"));
    }

    @Test
    void replaceRejectsMissingMethodAndBadBody() throws Exception {
        Path dir = Files.createTempDirectory("z-replace-method-err");
        SqlEngine engine = SqlEngine.open(dir);
        exec(engine, "CREATE OR REPLACE CLASS Calc (v int DEFAULT 1);");
        exec(engine, "INSERT INTO Calc (v) VALUES (1);");
        assertFalse(engine.sql(
                "ALTER CLASS Calc REPLACE METHOD absent AS $$public int absent() { return 0; }$$;").ok());
        exec(engine, "ALTER CLASS Calc ADD METHOD bad AS $$public int bad() { return this.v; }$$;");
        assertFalse(engine.sql(
                "ALTER CLASS Calc REPLACE METHOD bad AS $$public int bad() { return \"x\"; }$$;").ok());
        assertTrue(engine.sql("RUN CLASS Calc CALL bad();").render().contains("| OK | 1"));
    }

    private static void exec(SqlEngine engine, String sql) {
        SqlResult result = engine.sql(sql);
        assertTrue(result.ok(), sql + " -> " + result.render());
    }
}
