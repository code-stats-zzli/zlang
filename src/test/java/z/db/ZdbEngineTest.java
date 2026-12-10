package z.db;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.db.api.ResultSet;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** zlang 内嵌 zdb 引擎的运行类、脚本与 JDBC 集成测试。 */
class ZdbEngineTest {

    @Test
    void engineExecutesSqlAndTransactionRollback() {
        try (ZdbEngine engine = ZdbEngine.openInMemory()) {
            engine.execute("CREATE TABLE t (id INT PRIMARY KEY, v INT);");
            engine.execute("INSERT INTO t VALUES (1, 10);");
            engine.execute("INSERT INTO t VALUES (2, 20);");

            ResultSet filtered = engine.executeOne("SELECT v FROM t WHERE id = 2;");
            assertEquals(1, filtered.rowCount());
            assertTrue(filtered.next());
            assertEquals(20, filtered.getInt("v"));

            engine.execute("BEGIN;");
            engine.execute("INSERT INTO t VALUES (3, 30);");
            engine.execute("ROLLBACK;");

            ResultSet count = engine.executeOne("SELECT COUNT(*) FROM t;");
            assertTrue(count.next());
            assertEquals(2L, count.getLong("COUNT(*)"));
        }
    }

    @Test
    void demoScriptProducesExpectedOutput() throws Exception {
        Path demo = demoPath();
        assertTrue(Files.isRegularFile(demo), "示例 SQL 应存在: " + demo);

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (PrintStream out = new PrintStream(bytes, true, "UTF-8");
             ZdbEngine engine = ZdbEngine.openInMemory()) {
            engine.executeFile(demo, out);
        }
        String output = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        assertTrue(output.contains("Alice"), output);
        assertTrue(output.contains("Carol"), output);
        assertTrue(output.contains("OK, 0 row(s) affected."), "ROLLBACK 后应打印 DDL/控制语句结果");
        assertFalse(output.contains("ERROR"), "演示脚本不应报错: " + output);
    }

    @Test
    void launcherRunsInlineSql() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream original = System.out;
        try (PrintStream capture = new PrintStream(bytes, true, "UTF-8")) {
            System.setOut(capture);
            ZdbEngineMain.main(new String[]{
                    "--sql",
                    "CREATE TABLE t (id INT PRIMARY KEY); INSERT INTO t VALUES (7); SELECT * FROM t;"
            });
        } finally {
            System.setOut(original);
        }
        String output = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        assertEquals(true, output.contains("7"), "内联 SQL 应输出插入的主键值");
    }

    @Test
    void jdbcServiceIsRegisteredInFatJarClasspath() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:zdb:mem:zlang");
             Statement statement = statement(connection)) {
            statement.executeUpdate("CREATE TABLE t (id INT PRIMARY KEY, name VARCHAR(20))");
            statement.executeUpdate("INSERT INTO t VALUES (1, '移植成功')");
            java.sql.ResultSet rs = statement.executeQuery("SELECT name FROM t WHERE id = 1");
            assertEquals(true, rs.next());
            assertEquals("移植成功", rs.getString("name"));
        }
    }

    private static Statement statement(Connection connection) throws Exception {
        return connection.createStatement();
    }

    private static Path demoPath() {
        String configured = System.getProperty("examplesDir");
        Path base = configured == null ? Paths.get("examples") : Paths.get(configured);
        return base.resolve("zdb").resolve("demo.sql");
    }
}
