package z.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.compiler.Bytecode;
import z.compiler.Zbc3;
import z.compiler.ZbcLibrary;
import z.compiler.ZbcManifest;
import z.compiler.ZbcPackMain;
import z.compiler.ZbcRepo;
import z.engine.ZEngine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** O 阶段：受限反射、资源加载、分发包与本地仓库契约测试。 */
class ReflectionAndToolingTest {

    private static final String REFLECTION_SOURCE =
            "import std.reflect.Class;\n"
            + "import std.reflect.Method;\n"
            + "import std.reflect.Field;\n"
            + "import std.test.Assert;\n"
            + "import std.lang.ClassNotFoundException;\n"
            + "public class Reflected {\n"
            + "    public int value;\n"
            + "    public Reflected(int v) { this.value = v; }\n"
            + "    public int twice() { return this.value * 2; }\n"
            + "    public static String label() { return \"reflected\"; }\n"
            + "}\n"
            + "public static void main() throws ClassNotFoundException {\n"
            + "    Class type = Class.forName(\"Reflected\");\n"
            + "    Method[] methods = type.getDeclaredMethods();\n"
            + "    boolean found = false;\n"
            + "    int i = 0;\n"
            + "    while (i < methods.length) {\n"
            + "        if (methods[i].getName().equals(\"twice\")) found = true;\n"
            + "        i = i + 1;\n"
            + "    }\n"
            + "    Assert.assertTrue(found, \"getDeclaredMethods 应包含 twice\");\n"
            + "    Field[] fields = type.getDeclaredFields();\n"
            + "    Assert.assertTrue(fields.length == 1, \"getDeclaredFields 应包含 value\");\n"
            + "    Object[] args = new Object[1];\n"
            + "    args[0] = 7;\n"
            + "    Object instance = type.newInstance(args);\n"
            + "    Object[] none = new Object[0];\n"
            + "    Assert.assertEquals(14, type.invoke(instance, \"twice\", none));\n"
            + "    Assert.assertEquals(\"reflected\", type.invokeStatic(\"label\", none));\n"
            + "    Assert.assertEquals(\"std.util.Counter\", Class.forName(\"std.util.Counter\").getName());\n"
            + "}\n";

    private static Path writeLibrary(ZbcLibrary library, Path libDir) throws IOException {
        for (Map.Entry<String, Bytecode.ClassCode> entry : library.classes().entrySet()) {
            Path target = libDir.resolve(entry.getKey().replace('.', '/') + ".zbc");
            Files.createDirectories(target.getParent());
            Files.write(target, Zbc3.writeClass(entry.getValue()));
        }
        Files.copy(java.nio.file.Paths.get("stdlib", ZbcManifest.FILE_NAME),
                libDir.resolve(ZbcManifest.FILE_NAME));
        return libDir;
    }

    @Test
    void reflectionExposesSourceAndLibraryClasses(@TempDir Path temp) throws IOException {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        Path libDir = writeLibrary(library, temp.resolve("lib"));
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(out::add);
        engine.loadLibrary(libDir);
        engine.loadSource(REFLECTION_SOURCE);
        engine.runMain();
        assertTrue(out.isEmpty(), "反射断言不应产生输出: " + out);
    }

    @Test
    void reflectionIsRestrictedToLoadedZClasses(@TempDir Path temp) throws IOException {
        Path libDir = writeLibrary(StdlibLibraryTest.buildStdlib(), temp.resolve("lib"));
        String source = "import std.reflect.Class;\n"
                + "public static void main() throws ClassNotFoundException { Class.forName(\"java.lang.Runtime\"); }\n";
        ZEngine engine = ZEngine.withOutput(new ArrayList<>()::add);
        engine.loadLibrary(libDir);
        engine.loadSource(source);
        assertThrows(RuntimeException.class, engine::runMain);
    }

    @Test
    void resourcesAreScopedToAuthorizedRoot(@TempDir Path temp) throws IOException {
        Path libDir = writeLibrary(StdlibLibraryTest.buildStdlib(), temp.resolve("lib"));
        String source = "import std.io.Resources;\n"
                + "import std.io.BufferedWriter;\n"
                + "import std.io.FileNotFoundException;\n"
                + "import std.test.Assert;\n"
                + "public static void main() throws FileNotFoundException {\n"
                + "    try (BufferedWriter w = BufferedWriter.of(\"zlang-junit-resource.txt\")) {\n"
                + "        w.writeLine(\"payload\");\n"
                + "    }\n"
                + "    Assert.assertTrue(Resources.exists(\"zlang-junit-resource.txt\"));\n"
                + "    Assert.assertTrue(Resources.readText(\"zlang-junit-resource.txt\").contains(\"payload\"));\n"
                + "}\n";
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withCapabilities(out::add, temp, null);
        engine.loadLibrary(libDir);
        engine.loadSource(source);
        engine.runMain();
        assertTrue(out.isEmpty(), "资源断言不应产生输出: " + out);
        assertTrue(Files.exists(temp.resolve("zlang-junit-resource.txt")));
    }

    @Test
    void zpakAndRepoRoundTrip(@TempDir Path temp) throws IOException {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        Path libDir = writeLibrary(library, temp.resolve("lib"));
        ZbcManifest manifest = ZbcManifest.load(libDir.resolve(ZbcManifest.FILE_NAME));
        assertEquals("z.stdlib", manifest.name);
        assertEquals("3.5.0", manifest.version);
        assertEquals(9, manifest.minZbcVersion);

        Path archive = temp.resolve("stdlib.zpak");
        assertEquals(library.size(), ZbcPackMain.pack(libDir, archive));
        ZbcManifest inspected = ZbcPackMain.inspect(archive);
        assertEquals(manifest.version, inspected.version);
        assertEquals(library.size(), ZbcPackMain.unpack(archive, temp.resolve("unpacked")));
        assertTrue(Files.isRegularFile(temp.resolve("unpacked").resolve("zlib.json")));
        assertTrue(Files.isRegularFile(temp.resolve("unpacked").resolve("std/test/Assert.zbc")));

        Path repo = temp.resolve("repo");
        Path installed = ZbcRepo.install(libDir, repo);
        assertEquals(repo.resolve("z.stdlib").resolve("3.5.0"), installed);
        List<Path> resolved = ZbcRepo.resolve(repo, "z.stdlib", "3.5");
        assertEquals(1, resolved.size());
        assertEquals(installed, resolved.get(0));
        assertThrows(IOException.class, () -> ZbcRepo.resolve(repo, "z.stdlib", "9.9"));
    }
}
