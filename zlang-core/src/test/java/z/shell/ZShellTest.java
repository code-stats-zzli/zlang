package z.shell;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.db.data.engine.SqlEngine;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ZShell 混合执行：Z 与 SQL 共享 ObjectStore、表达式回显、异常回滚与 EXIT。 */
class ZShellTest {

    @Test
    void zAndSqlShareObjectStoreAndSessionState(@TempDir Path dir) throws Exception {
        SqlEngine sql = SqlEngine.open(dir, line -> {});
        List<String> out = new ArrayList<>();
        ZShell shell = new ZShell(sql, out::add);

        assertTrue(shell.execute("CREATE CLASS Counter (value int DEFAULT 0);"));
        assertTrue(shell.execute("INSERT INTO Counter (value) VALUES (10) RETURN OID;"));
        assertEquals(1, sql.store().ofClass("Counter").size());

        assertTrue(shell.execute("int x = 2;"));
        assertTrue(shell.execute("x + 3;"));
        assertTrue(out.contains("5"), out.toString());

        assertTrue(shell.execute("public static int twice(int n) { return n * 2; }"));
        assertTrue(shell.execute("print(twice(x));"));
        assertTrue(out.contains("4"), out.toString());

        assertTrue(shell.execute("Counter c = new Counter(7);"));
        assertEquals(2, sql.store().ofClass("Counter").size(), out.toString());
        assertTrue(sql.store().ofClass("Counter").stream()
                .anyMatch(o -> "7".equals(String.valueOf(o.fields.get("value")))), out.toString());

        assertTrue(shell.execute("SELECT OID, value FROM Counter;"));
        assertTrue(out.stream().anyMatch(s -> s.contains("7")), out.toString());
    }

    @Test
    void incrementalReplDoesNotReplaySideEffectsAndEchoesBareVariable(@TempDir Path dir) throws Exception {
        SqlEngine sql = SqlEngine.open(dir, line -> {});
        List<String> out = new ArrayList<>();
        ZShell shell = new ZShell(sql, out::add);

        shell.execute("CREATE CLASS Counter (value int DEFAULT 0);");
        shell.execute("int x = 10;");
        shell.execute("Counter c = new Counter(x);");
        assertEquals(1, sql.store().ofClass("Counter").size());

        out.clear();
        shell.execute("x");
        assertTrue(out.contains("10"), out.toString());
        out.clear();
        shell.execute("x;");
        assertTrue(out.contains("10"), out.toString());
        shell.execute("x = x + 5;");
        out.clear();
        shell.execute("x");
        assertTrue(out.contains("15"), out.toString());
        shell.execute("x + 1;");
        assertEquals(1, sql.store().ofClass("Counter").size(), out.toString());
        assertEquals(10, sql.store().ofClass("Counter").get(0).fields.get("value"));

        shell.execute("ALTER CLASS Counter ADD FIELD step int DEFAULT 2;");
        shell.execute("Counter d = new Counter(3, 9);");
        assertEquals(2, sql.store().ofClass("Counter").size(), out.toString());
        assertTrue(out.stream().noneMatch(s -> s.startsWith("错误:")), out.toString());
        shell.execute("SELECT OID, value, step FROM Counter;");
        assertTrue(out.stream().anyMatch(s -> s.contains("9")), out.toString());
    }

    @Test
    void zCanReferenceSqlInsertedObjectByOid(@TempDir Path dir) throws Exception {
        SqlEngine sql = SqlEngine.open(dir, line -> {});
        List<String> out = new ArrayList<>();
        ZShell shell = new ZShell(sql, out::add);

        shell.execute("CREATE CLASS Counter (value int DEFAULT 0);");
        shell.execute("ALTER CLASS Counter ADD METHOD inc AS "
                + "\"public int inc() { this.value = this.value + 1; return this.value; }\";");
        shell.execute("INSERT INTO Counter (value) VALUES (10) RETURN OID;");

        out.clear();
        shell.execute("@1.value;");
        assertTrue(out.contains("10"), out.toString());
        out.clear();
        shell.execute("@1.inc();");
        assertTrue(out.contains("11"), out.toString());
        shell.execute("SELECT OID, value FROM Counter;");
        assertTrue(out.stream().anyMatch(s -> s.contains("11")), out.toString());
    }

    @Test
    void failedZInputIsRolledBackWithoutBreakingSession(@TempDir Path dir) throws Exception {
        SqlEngine sql = SqlEngine.open(dir, line -> {});
        List<String> out = new ArrayList<>();
        ZShell shell = new ZShell(sql, out::add);

        assertTrue(shell.execute("int y = 6;"));
        assertTrue(shell.execute("int bad = ;"));
        assertTrue(out.stream().anyMatch(s -> s.startsWith("错误:")), out.toString());

        assertTrue(shell.execute("y + 1;"));
        assertTrue(out.contains("7"), out.toString());
    }

    @Test
    void standardLibraryClassesAreAvailableInRepl(@TempDir Path dir) throws Exception {
        SqlEngine sql = SqlEngine.open(dir, line -> {});
        List<String> out = new ArrayList<>();
        ZShell shell = new ZShell(sql, out::add);

        assertTrue(shell.execute("std.util.ArrayList<String> list = new std.util.ArrayList<String>();"));
        assertTrue(shell.execute("list.add(\"z\");"));
        assertTrue(shell.execute("list.size();"));
        assertTrue(out.contains("1"), out.toString());

        assertTrue(shell.execute("std.util.function.Function<String, Integer> f = (String s) -> s.length();"));
        assertTrue(shell.execute("f.apply(\"hello\");"));
        assertTrue(out.contains("5"), out.toString());
    }

    @Test
    void runReadsInterleavedLinesUntilExit(@TempDir Path dir) throws Exception {
        SqlEngine sql = SqlEngine.open(dir, line -> {});
        List<String> out = new ArrayList<>();
        ZShell shell = new ZShell(sql, out::add);
        String input = "int a = 4;\na + 1;\nSHOW CLASSES;\nEXIT;\nprint(99);\n";
        shell.run(new BufferedReader(new StringReader(input)));
        assertTrue(out.contains("5"), out.toString());
        assertFalse(out.contains("99"), out.toString());
    }

    @Test
    void everyStatementProducesVisibleOutput(@TempDir Path dir) throws Exception {
        SqlEngine sql = SqlEngine.open(dir, line -> {});
        List<String> out = new ArrayList<>();
        ZShell shell = new ZShell(sql, out::add);

        shell.execute("int n = 4;");
        assertTrue(out.contains("[OK] int n = 4;"), out.toString());

        out.clear();
        shell.execute("n = n + 1;");
        assertTrue(out.contains("[OK] n = n + 1;"), out.toString());

        out.clear();
        shell.execute("std.util.ArrayList<String> items = new std.util.ArrayList<String>();");
        assertTrue(out.stream().anyMatch(s -> s.startsWith("[OK]")), out.toString());

        out.clear();
        shell.execute("items.add(\"a\");");
        assertTrue(out.stream().anyMatch(s -> s.startsWith("[OK]")), out.toString());

        out.clear();
        shell.execute("n * 2;");
        assertTrue(out.contains("10"), out.toString());
        assertFalse(out.stream().anyMatch(s -> s.startsWith("[OK]")), out.toString());
    }
}
