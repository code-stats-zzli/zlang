package z.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.Interpreter;
import z.runtime.NativeRegistry;
import z.vm.Vm;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 扩展原生白名单与受根目录约束的文件能力。 */
class NativeRegistryTest {

    private static final String SOURCE =
            "extern double math.floor(double x);\n" +
            "extern double math.ceil(double x);\n" +
            "extern long math.round(double x);\n" +
            "extern int math.sign(double x);\n" +
            "extern void math.seed(long s);\n" +
            "extern double math.random();\n" +
            "extern int str.length(String s);\n" +
            "extern char str.charAt(String s, int index);\n" +
            "extern String str.substring(String s, int from, int to);\n" +
            "extern boolean str.contains(String s, String needle);\n" +
            "extern String str.trim(String s);\n" +
            "extern String str.toUpper(String s);\n" +
            "extern String str.toLower(String s);\n" +
            "extern String str.replace(String s, String from, String to);\n" +
            "extern long time.nanos();\n" +
            "public static void main() {\n" +
            "  print(math.floor(2.9));\n" +
            "  print(math.ceil(2.1));\n" +
            "  print(math.round(2.6));\n" +
            "  print(math.sign(-3.5));\n" +
            "  math.seed(42L);\n" +
            "  print(math.random() > 0.0);\n" +
            "  print(str.length(\"hello\"));\n" +
            "  print(str.charAt(\"hello\", 1));\n" +
            "  print(str.substring(\"hello\", 1, 4));\n" +
            "  print(str.contains(\"hello\", \"ell\"));\n" +
            "  print(str.trim(\"  x  \"));\n" +
            "  print(str.toUpper(\"ab\"));\n" +
            "  print(str.toLower(\"AB\"));\n" +
            "  print(str.replace(\"a-b-c\", \"-\", \",\"));\n" +
            "  print(time.nanos() > 0L);\n" +
            "}\n";

    private static final List<String> EXPECTED = new ArrayList<>(java.util.Arrays.asList(
            "2.0", "3.0", "3", "-1", "true", "5", "e", "ell", "true", "x", "AB", "ab", "a,b,c"));

    @Test
    void extendedNativesAgreeAcrossModes() {
        NativeRegistry natives = NativeRegistry.standard();
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program, Collections.emptyList(), natives);

        List<String> interpreted = new ArrayList<>();
        new Interpreter(program, interpreted::add, null, null, null, natives).runMain(Collections.emptyList());

        Bytecode.ProgramCode code = z.compiler.Compiler.compile(program, natives, Collections.emptyList());
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(code));
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add, null, null, natives, Collections.emptyMap())
                .runMain(Collections.emptyList());

        assertEquals(14, interpreted.size());
        assertEquals(14, compiled.size());
        assertEquals(interpreted, compiled);
        for (int i = 0; i < EXPECTED.size(); i++) assertEquals(EXPECTED.get(i), interpreted.get(i));
        assertTrue(Boolean.parseBoolean(interpreted.get(13)));
    }

    @Test
    void standardRegistryExcludesFileAccess() {
        // 规格变更：官方签名总可用于编译期校验，未授权宿主在运行期拒绝文件与网络能力。
        NativeRegistry registry = NativeRegistry.standard();
        NativeRegistry.Entry read = registry.find("io.fileRead");
        assertNotNull(read);
        assertThrows(SecurityException.class, () -> read.fn.invoke(
                Collections.singletonList("x.z"), new NativeRegistry.Context(null, null)));
        NativeRegistry.Entry http = registry.find("net.httpGet");
        assertNotNull(http);
        assertThrows(SecurityException.class, () -> http.fn.invoke(
                Collections.singletonList("http://127.0.0.1/"), new NativeRegistry.Context(null, null)));
    }

    @Test
    void fileSystemCapabilityIsRootScoped(@TempDir Path temp) throws Exception {
        NativeRegistry natives = NativeRegistry.withFileSystem(temp);
        String src =
                "extern void io.fileWrite(String path, String text);\n" +
                "extern String io.fileRead(String path);\n" +
                "extern boolean io.fileExists(String path);\n" +
                "extern boolean io.fileDelete(String path);\n" +
                "public static void main() {\n" +
                "  io.fileWrite(\"notes/a.txt\", \"hello\");\n" +
                "  print(io.fileExists(\"notes/a.txt\"));\n" +
                "  print(io.fileRead(\"notes/a.txt\"));\n" +
                "  print(io.fileDelete(\"notes/a.txt\"));\n" +
                "  print(io.fileExists(\"notes/a.txt\"));\n" +
                "}\n";
        Ast.Program program = Parser.parse(src);
        Sema.check(program, Collections.emptyList(), natives);
        List<String> out = new ArrayList<>();
        new Interpreter(program, out::add, null, null, null, natives).runMain(Collections.emptyList());
        assertEquals(java.util.Arrays.asList("true", "hello", "true", "false"), out);
        assertFalse(Files.exists(temp.resolve("notes/a.txt")));
    }

    @Test
    void pathTraversalIsRejected(@TempDir Path temp) {
        NativeRegistry natives = NativeRegistry.withFileSystem(temp);
        String src =
                "extern String io.fileRead(String path);\n" +
                "public static void main() { print(io.fileRead(\"../secret.txt\")); }\n";
        Ast.Program program = Parser.parse(src);
        Sema.check(program, Collections.emptyList(), natives);
        assertThrows(SecurityException.class,
                () -> new Interpreter(program, s -> {}, null, null, null, natives)
                        .runMain(Collections.emptyList()));
    }
}
