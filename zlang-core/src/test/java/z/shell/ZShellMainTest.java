package z.shell;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ZShellMain 参数解析、--sql 内联命令与 --file 混合批处理。 */
class ZShellMainTest {

    @Test
    void inlineSqlExecutesMixedZAndSql(@TempDir Path dir) throws Exception {
        List<String> out = new ArrayList<>();
        boolean ok = ZShellMain.run(new String[]{"--dir", dir.toString(),
                "--sql", "int x = 2;\nx + 3;\nCREATE CLASS C (n int DEFAULT 0);\nSHOW CLASSES;"},
                new BufferedReader(new StringReader("")), out::add);
        assertTrue(ok, out.toString());
        assertTrue(out.contains("5"), out.toString());
        assertTrue(out.stream().anyMatch(s -> s.contains("C")), out.toString());
    }

    @Test
    void fileBatchExecutesMixedCommands(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("session.zsh");
        Files.write(script, ("CREATE CLASS Counter (value int DEFAULT 0);\n"
                + "INSERT INTO Counter (value) VALUES (5) RETURN OID;\n"
                + "int x = 1;\nprint(x + 4);\n"
                + "SELECT OID, value FROM Counter;\nEXIT;\n").getBytes(StandardCharsets.UTF_8));
        Path runtime = dir.resolve("runtime");
        List<String> out = new ArrayList<>();
        boolean ok = ZShellMain.run(new String[]{"--dir", runtime.toString(), "--file", script.toString()},
                new BufferedReader(new StringReader("")), out::add);
        assertTrue(ok, out.toString());
        assertTrue(out.contains("5"), out.toString());
        assertTrue(out.stream().anyMatch(s -> s.contains("OID | value")), out.toString());
    }

    @Test
    void helpAndInvalidArgs() throws Exception {
        List<String> out = new ArrayList<>();
        assertTrue(ZShellMain.run(new String[]{"--help"}, new BufferedReader(new StringReader("")), out::add));
        assertTrue(out.stream().anyMatch(s -> s.contains("ZShell")), out.toString());
        assertFalse(ZShellMain.run(new String[]{"--unknown"}, new BufferedReader(new StringReader("")), out::add));
    }
}
