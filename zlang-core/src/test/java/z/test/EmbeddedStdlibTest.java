package z.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.Launcher;
import z.compiler.ZbcBundleMain;
import z.compiler.ZbcLibrary;
import z.compiler.ZbcManifest;
import z.engine.ZEngine;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 内嵌标准库：jar 内 /z/stdlib/stdlib.zbc 与开箱即用入口契约测试。 */
class EmbeddedStdlibTest {

    private static final String DEMO =
            "import std.util.ArrayList;\n"
            + "import std.text.Strings;\n"
            + "import std.json.Json;\n"
            + "public static void main() {\n"
            + "    ArrayList xs = new ArrayList();\n"
            + "    xs.add(3); xs.add(5);\n"
            + "    print(std.util.ArrayUtil.sum(new int[] {2, 4, 6}));\n"
            + "    print(Strings.upper(\"z.stdlib\"));\n"
            + "    print(Json.field(\"ok\", \"true\"));\n"
            + "    print(xs.size());\n"
            + "}\n";

    @Test
    void embeddedLibraryIsAvailableOnClasspath() throws Exception {
        ZbcLibrary library = ZbcLibrary.standard();
        assertEquals(214, library.size(), "jar 应内嵌全部 214 个标准类");
        assertEquals("z.stdlib", library.manifest().name);
        assertEquals("3.5.0", library.manifest().version);
        assertEquals(9, library.manifest().minZbcVersion);
        assertTrue(library.contains("std.util.ArrayList"));
        assertTrue(library.contains("std.test.Assert"));
        assertTrue(library.contains("std.reflect.Class"));
    }

    @Test
    void engineRunsWithoutExternalLibDirectory() throws Exception {
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withStandardLibrary(out::add);
        engine.loadSource(DEMO);
        engine.runMain();
        assertEquals("12\nZ.STDLIB\n\"ok\":true\n2", String.join("\n", out));
    }

    @Test
    void launcherStdlibFlagRunsStandaloneSource(@TempDir Path temp) throws Exception {
        Path source = temp.resolve("demo.z");
        Files.write(source, DEMO.getBytes(StandardCharsets.UTF_8));
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, "UTF-8"));
            Launcher.main(new String[]{"--stdlib", source.toString()});
        } finally {
            System.setOut(original);
        }
        String text = captured.toString("UTF-8");
        assertTrue(text.contains("内嵌标准类=214"), text);
        assertTrue(text.contains("Z.STDLIB"), text);
        assertTrue(text.contains("\"ok\":true"), text);
    }

    @Test
    void engineMainStdlibFlagLoadsEmbeddedStandard(@TempDir Path temp) throws Exception {
        Path source = temp.resolve("demo.z");
        Files.write(source, "import std.time.Time;\n"
                .concat("public static void main() { print(Time.now() > 0L); }\n")
                .getBytes(StandardCharsets.UTF_8));
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, "UTF-8"));
            z.engine.Main.main(new String[]{source.toString(), "--stdlib"});
        } finally {
            System.setOut(original);
        }
        assertTrue(captured.toString("UTF-8").contains("true"), "z.engine.Main --stdlib 应加载内嵌标准库");
    }

    @Test
    void bundleToolRoundTrips(@TempDir Path temp) throws Exception {
        Path outDir = temp.resolve("bundle");
        int count = ZbcBundleMain.bundle(Paths.get("stdlib"), outDir);
        assertEquals(214, count);
        ZbcLibrary loaded = ZbcLibrary.loadBundle(Files.readAllBytes(outDir.resolve("stdlib.zbc")));
        assertEquals(214, loaded.size());
        assertTrue(loaded.contains("std.io.Resources"));
        assertEquals(ZbcManifest.load(Paths.get("stdlib", ZbcManifest.FILE_NAME)).version,
                ZbcManifest.load(outDir.resolve(ZbcManifest.FILE_NAME)).version);
    }
}
