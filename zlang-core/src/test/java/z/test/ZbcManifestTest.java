package z.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.Zbc3;
import z.compiler.ZbcLibrary;
import z.compiler.ZbcManifest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 类库清单、依赖解析与 API 文档导出。 */
class ZbcManifestTest {

    private static final String MANIFEST =
            "{\n" +
            "  \"name\": \"demo.lib\",\n" +
            "  \"version\": \"1.2.3\",\n" +
            "  \"description\": \"demo\",\n" +
            "  \"minZbcVersion\": 3,\n" +
            "  \"natives\": [\"math.abs\", \"io.print\"],\n" +
            "  \"deps\": [\"../base\"]\n" +
            "}\n";

    @Test
    void parsesManifest() throws IOException {
        ZbcManifest m = ZbcManifest.parse(MANIFEST);
        assertEquals("demo.lib", m.name);
        assertEquals("1.2.3", m.version);
        assertEquals("demo", m.description);
        assertEquals(3, m.minZbcVersion);
        assertEquals(Arrays.asList("math.abs", "io.print"), m.natives);
        assertEquals(Collections.singletonList("../base"), m.deps);
    }

    @Test
    void validatesNativeCapabilities() throws IOException {
        ZbcManifest m = ZbcManifest.parse(MANIFEST);
        ZbcLibrary lib = ZbcLibrary.empty();
        m.validate(lib, new HashSet<>(Arrays.asList("math.abs", "io.print")));
        assertThrows(IOException.class,
                () -> m.validate(lib, new HashSet<>(Collections.singletonList("math.abs"))));
    }

    @Test
    void exportsApiMarkdownFromSignatures() throws IOException {
        String source = "package demo;\nextern int math.abs(int x);\n"
                + "public class Util { public static int abs(int x) { return math.abs(x); } }\n";
        Bytecode.ClassCode cls = Zbc3.readClass(Compiler.compileClassSource(
                source, Collections.emptyList(), z.runtime.NativeRegistry.standard()));
        ZbcLibrary library = ZbcLibrary.of(Collections.singletonMap(cls.name, cls),
                ZbcManifest.parse(MANIFEST));
        String doc = library.manifest().toApiMarkdown(library);
        assertTrue(doc.contains("# demo.lib 1.2.3"));
        assertTrue(doc.contains("## demo.Util"));
        assertTrue(doc.contains("static int abs(int x)"));
        assertTrue(doc.contains("math.abs"));
    }

    @Test
    void loadsDependenciesFromManifest(@TempDir Path temp) throws IOException {
        Path base = Files.createDirectories(temp.resolve("base"));
        Path app = Files.createDirectories(temp.resolve("app"));
        writeClass(base, "package base;\npublic class Base { public int v() { return 1; } }\n");
        writeClass(app, "package app;\npublic class App { public int v() { return 2; } }\n");
        Files.write(app.resolve(ZbcManifest.FILE_NAME),
                MANIFEST.replace("\"../base\"", "\"../base\"").getBytes(StandardCharsets.UTF_8));

        ZbcLibrary library = ZbcLibrary.loadDirectory(app);
        assertTrue(library.contains("base.Base"));
        assertTrue(library.contains("app.App"));
        assertEquals("demo.lib", library.manifest().name);
    }

    private static void writeClass(Path dir, String source) throws IOException {
        Bytecode.ClassCode cls = Zbc3.readClass(Compiler.compileClassSource(
                source, Collections.emptyList(), z.runtime.NativeRegistry.standard()));
        Path target = dir.resolve(cls.name.replace('.', '/') + ".zbc");
        if (target.getParent() != null) Files.createDirectories(target.getParent());
        Files.write(target, Zbc3.writeClass(cls));
    }
}
