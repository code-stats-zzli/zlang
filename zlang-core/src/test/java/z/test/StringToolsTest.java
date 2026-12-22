package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Compiler;
import z.compiler.ZbcLibrary;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;
import z.runtime.StaticStore;
import z.vm.Vm;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** H 阶段：内置 String 增强、StringBuilder 可变缓冲与 Objects/Optional/Arrays 工具的双模式一致性。 */
class StringToolsTest {

    private static final String SOURCE =
            "import std.lang.StringBuilder;\n" +
            "import std.util.Arrays;\n" +
            "import std.util.Objects;\n" +
            "import std.util.Optional;\n" +
            "public static void main() {\n" +
            "  String s = \"  Hello,World  \";\n" +
            "  print(s.trim());\n" +
            "  print(s.trim().toLower());\n" +
            "  print(s.startsWith(\"  Hello\"));\n" +
            "  print(s.endsWith(\"World  \"));\n" +
            "  print(s.contains(\",\"));\n" +
            "  print(s.compareTo(\"  Hello,World  \"));\n" +
            "  print(s.substring(2));\n" +
            "  print(s.replace(\"World\", \"Z\"));\n" +
            "  print(\"ab\".repeat(3));\n" +
            "  String[] parts = s.trim().split(\",\");\n" +
            "  print(parts.length);\n" +
            "  print(parts[0]);\n" +
            "  print(parts[1]);\n" +
            "  print(String.join(\"-\", parts));\n" +
            "  print(String.format(\"%s=%d,%.2f,%b\", new Object[]{\"x\", 7, 1.5, true}));\n" +
            "  StringBuilder sb = new StringBuilder();\n" +
            "  sb.append(\"ab\").appendInt(12).appendChar('!').appendBoolean(true);\n" +
            "  print(sb.toString());\n" +
            "  sb.insert(2, \"XY\");\n" +
            "  print(sb.toString());\n" +
            "  sb.delete(0, 2);\n" +
            "  print(sb.toString());\n" +
            "  sb.reverse();\n" +
            "  print(sb.toString());\n" +
            "  StringBuilder big = StringBuilder.of(\"\");\n" +
            "  for (int i = 0; i < 200; i++) big.append(\"abcd\");\n" +
            "  print(big.length());\n" +
            "  print(Objects.equals(\"a\", \"a\"));\n" +
            "  print(Objects.isNull(null));\n" +
            "  print(Objects.toString(null, \"N/A\"));\n" +
            "  Optional empty = Optional.empty();\n" +
            "  Optional present = Optional.of(42);\n" +
            "  print(empty.isEmpty());\n" +
            "  print(present.get());\n" +
            "  print(present.orElse(0));\n" +
            "  print(empty.orElse(9));\n" +
            "  int[] xs = new int[5];\n" +
            "  xs[0] = 5; xs[1] = 2; xs[2] = 9; xs[3] = 1; xs[4] = 3;\n" +
            "  Arrays.sort(xs);\n" +
            "  print(Arrays.toString(xs));\n" +
            "  print(Arrays.binarySearch(xs, 5));\n" +
            "  String[] words = new String[3];\n" +
            "  words[0] = \"c\"; words[1] = \"a\"; words[2] = \"b\";\n" +
            "  Arrays.sort(words);\n" +
            "  print(Arrays.toString(words));\n" +
            "  Arrays.fill(xs, 8);\n" +
            "  print(Arrays.toString(Arrays.copyOf(xs, 2)));\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList(
            "Hello,World", "hello,world", "true", "true", "true", "0",
            "Hello,World  ", "  Hello,Z  ", "ababab", "2", "Hello", "World",
            "Hello-World", "x=7,1.50,true", "ab12!true", "abXY12!true",
            "XY12!true", "eurt!21YX", "800", "true", "true", "N/A",
            "true", "42", "42", "9", "[1, 2, 3, 5, 9]", "3", "[a, b, c]", "[8, 8]");

    private static ZbcLibrary library() throws Exception {
        return ZbcLibrary.loadPath(Paths.get("build/stdlib/lib"));
    }

    @Test
    void interpretedAndCompiledModesAgree() throws Exception {
        ZbcLibrary libs = library();
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(out::add);
        engine.loadLibrary(libs);
        engine.loadSource(SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, out);

        Ast.Program program = Parser.parse(SOURCE);
        NativeRegistry natives = NativeRegistry.standard();
        Sema.check(program, libs.signatures(), natives);
        List<String> compiled = new ArrayList<>();
        new Vm(Compiler.compile(program, natives, libs.signatures()),
                compiled::add, null, null, natives, libs.classes(), new StaticStore())
                .runMain(Collections.emptyList());
        assertEquals(out, compiled);
    }
}
