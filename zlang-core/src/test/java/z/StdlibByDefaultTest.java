package z;

import org.junit.jupiter.api.Test;
import z.engine.ZEngine;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 源码直跑入口默认挂载内嵌标准库，且本地同名类优先于标准库短名。 */
class StdlibByDefaultTest {

    @Test
    void sourceMainAndLauncherLoadEmbeddedStdlibByDefault() throws Exception {
        assertEquals(213, SourceMain.createEngine(false).library().size());
        assertEquals(0, SourceMain.createEngine(true).library().size());
        boolean old = Launcher.stdlibEnabled;
        try {
            Launcher.stdlibEnabled = true;
            assertEquals(213, Launcher.newEngine(s -> {}).library().size());
            Launcher.stdlibEnabled = false;
            assertEquals(0, Launcher.newEngine(s -> {}).library().size());
        } finally {
            Launcher.stdlibEnabled = old;
        }
    }

    @Test
    void sourceMainRunsStdlibImportWithoutFlag() throws Exception {
        Path file = Files.createTempFile("z-stdlib-default", ".z");
        Files.write(file, ("import std.util.ArrayList;\n"
                + "public static void main() {\n"
                + "    ArrayList<String> list = new ArrayList<String>();\n"
                + "    list.add(\"Z\");\n"
                + "    print(list.size());\n"
                + "}\n").getBytes(StandardCharsets.UTF_8));
        PrintStream original = System.out;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(buf, true, "UTF-8"));
            SourceMain.main(new String[]{file.toString()});
        } finally {
            System.setOut(original);
        }
        assertTrue(buf.toString("UTF-8").contains("\n1"), buf.toString("UTF-8"));
        assertThrows(IllegalArgumentException.class,
                () -> SourceMain.main(new String[]{"--no-stdlib", file.toString()}));
    }

    @Test
    void localClassShadowsSameNamedStdlibShortName() throws Exception {
        ZEngine engine = ZEngine.withStandardLibrary(s -> {});
        engine.loadSource("class Counter {\n"
                + "  int step;\n"
                + "  Counter(int s) { this.step = s; }\n"
                + "}\n"
                + "public static void main() {\n"
                + "  Counter c = new Counter(7);\n"
                + "  print(c.step);\n"
                + "}\n");
        assertEquals(213, engine.library().size());
        engine.runMain();
    }
}
