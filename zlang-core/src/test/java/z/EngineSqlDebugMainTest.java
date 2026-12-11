package z;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineSqlDebugMainTest {
    @TempDir
    Path tempDir;

    @Test
    void loadsSourceIntoSqlConsoleAndCallsMethod() throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream original = System.out;
        try (PrintStream capture = new PrintStream(buffer, true, "UTF-8")) {
            System.setOut(capture);
            EngineSqlDebugMain.main(new String[]{
                    "--dir", tempDir.resolve("zrun").toString(),
                    "--src", "examples/v2/main.z",
                    "--no-run",
                    "--sql", "SHOW CLASSES; "
                            + "UPDATE Counter SET step = 2 WHERE OID = @1; "
                            + "CALL @1.inc(); "
                            + "SELECT OID, value, step FROM Counter;"
            });
        } finally {
            System.setOut(original);
        }

        String output = buffer.toString(StandardCharsets.UTF_8.name());
        assertTrue(output.contains("Counter"), "SQL 控制台应能看到源码中加载的类");
        assertTrue(output.contains("CALL inc -> 2"), "CALL 应复用解释器执行源码方法");
        assertTrue(output.contains("@1 | 2 | 2"), "CALL 对字段的修改应能在 SELECT 中看到");
    }
}
