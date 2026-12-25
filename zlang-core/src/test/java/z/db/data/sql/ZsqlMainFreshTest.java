package z.db.data.sql;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** --fresh 清空运行目录，使重复执行同一脚本从干净世界开始。 */
class ZsqlMainFreshTest {

    @Test
    void freshStartsFromEmptyRuntimeDirectory() throws Exception {
        Path dir = Files.createTempDirectory("zsql-fresh");
        String cmd = "CREATE CLASS C (v int DEFAULT 1); INSERT INTO C (v) VALUES (7);";
        String first = run(dir, cmd);
        assertTrue(first.contains("CREATED C version=1"), first);
        assertTrue(Files.exists(dir.resolve("commands.log")), "运行目录应产生命令日志");

        String second = run(dir, "--fresh", cmd + " SELECT OID FROM C;");
        assertTrue(second.contains("CREATED C version=1"), second);
        assertTrue(second.contains("@1"), second);
        assertTrue(!second.contains("@2"), second);
    }

    private static String run(Path dir, String... args) throws Exception {
        PrintStream original = System.out;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        String[] full = new String[args.length + 2];
        full[0] = "--dir";
        full[1] = dir.toString();
        System.arraycopy(args, 0, full, 2, args.length);
        try {
            System.setOut(new PrintStream(buf, true, "UTF-8"));
            ZsqlMain.main(full);
        } finally {
            System.setOut(original);
        }
        return buf.toString("UTF-8");
    }
}
