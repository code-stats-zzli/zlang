package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.ZbcLibrary;
import z.db.data.store.ObjectStore;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;
import z.vm.Vm;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** L 阶段：增强 for、instanceof 与日期时间类库的双模式一致性测试。 */
class LanguageAndTimeTest {
    private static final String SOURCE =
            "import std.time.LocalDate;\n"
            + "import std.time.LocalDateTime;\n"
            + "import std.time.DateTimeFormatter;\n"
            + "import std.time.Duration;\n"
            + "import std.lang.Integer;\n"
            + "public static void main() {\n"
            + "    print(LocalDate.of(2024, 1, 1).plusDays(59).toString());\n"
            + "    print(LocalDate.ofEpochDay(LocalDate.of(2024, 2, 29).toEpochDay()).toString());\n"
            + "    print(LocalDateTime.of(2024, 1, 1, 0, 0, 0).toEpochMillis());\n"
            + "    print(DateTimeFormatter.ofPattern(\"yyyy/MM/dd HH:mm:ss\").format(LocalDateTime.of(2024, 1, 1, 12, 3, 4)));\n"
            + "    print(Duration.ofHours(2).toMillis());\n"
            + "    int[] xs = new int[3];\n"
            + "    xs[0] = 7; xs[1] = 8; xs[2] = 9;\n"
            + "    int sum = 0;\n"
            + "    for (int x : xs) sum = sum + x;\n"
            + "    print(sum);\n"
            + "    String[] words = new String[2];\n"
            + "    words[0] = \"a\"; words[1] = \"b\";\n"
            + "    String joined = \"\";\n"
            + "    for (String w : words) joined = joined + w;\n"
            + "    print(joined);\n"
            + "    Object boxed = new Integer(3);\n"
            + "    print(boxed instanceof Integer ? 1 : 0);\n"
            + "    print(boxed instanceof String ? 1 : 0);\n"
            + "    String text = \"x\";\n"
            + "    print(text instanceof String ? 1 : 0);\n"
            + "}\n";

    private static final String EXPECTED = String.join("\n",
            "2024-02-29", "2024-02-29", "1704067200000", "2024/01/01 12:03:04",
            "7200000", "24", "ab", "1", "0", "1");

    @Test
    void enhancedForInstanceOfAndTimeDualModeParity() throws IOException {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();

        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(interpreted::add);
        engine.loadLibrary(library);
        engine.loadSource(SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, String.join("\n", interpreted), "源码直跑输出不符");

        List<String> compiled = new ArrayList<>();
        NativeRegistry natives = NativeRegistry.standard();
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program, library.signatures(), natives);
        Bytecode.ProgramCode code = Compiler.compile(program, natives, library.signatures());
        new Vm(code, compiled::add, null, () -> new ObjectStore(), natives, library.classes())
                .runMain(new ArrayList<>());
        assertEquals(EXPECTED, String.join("\n", compiled), "编译执行输出不符");
    }
}
