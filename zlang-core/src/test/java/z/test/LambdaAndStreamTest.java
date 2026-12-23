package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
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

/** N1：Lambda（含捕获/块体/方法引用）、函数式接口与 Stream 的双模式一致性。 */
class LambdaAndStreamTest {

    private static final String SOURCE =
            "import std.util.Stream;\n" +
            "import std.util.function.Predicate;\n" +
            "import std.util.function.Function;\n" +
            "import std.util.function.Consumer;\n" +
            "import std.util.function.Supplier;\n" +
            "import std.util.function.IntPredicate;\n" +
            "import std.util.function.IntFunction;\n" +
            "import std.util.function.IntUnaryOperator;\n" +
            "public static void main() {\n" +
            "  int base = 10;\n" +
            "  Predicate even = (Object x) -> ((Integer) x).intValue() % 2 == 0;\n" +
            "  Function twice = (Object x) -> ((Integer) x).intValue() * 2 + base;\n" +
            "  Object[] data = new Object[]{1, 2, 3, 4};\n" +
            "  Stream s = Stream.of(data).filter(even).map(twice);\n" +
            "  String out = \"\";\n" +
            "  for (Object v : s.collect()) out = out + v + \",\";\n" +
            "  print(out);\n" +
            "  Consumer printer = (Object x) -> { print(\"got:\" + x); };\n" +
            "  Stream.of(data).forEach(printer);\n" +
            "  int sum = (int) Stream.of(data).reduce(0, (Object a, Object b) -> ((Integer) a).intValue() + ((Integer) b).intValue());\n" +
            "  print(sum);\n" +
            "  IntPredicate gt2 = n -> n > 2;\n" +
            "  print(gt2.test(3));\n" +
            "  print(gt2.test(1));\n" +
            "  IntUnaryOperator inc = (int x) -> { return x + 1; };\n" +
            "  print(inc.applyAsInt(9));\n" +
            "  Supplier sup = () -> base + 5;\n" +
            "  print((int) sup.get());\n" +
            "  IntFunction toStr = Integer::toString;\n" +
            "  print(toStr.apply(7));\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList(
            "14,16,", "got:1", "got:2", "got:3", "got:4", "10", "true", "false", "10", "15", "7");

    @Test
    void lambdaAndStreamAreConsistentAcrossModes() throws Exception {
        ZbcLibrary lib = ZbcLibrary.loadPath(Paths.get("build/stdlib/lib"));
        NativeRegistry natives = NativeRegistry.standard();
        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(interpreted::add);
        engine.loadLibrary(lib);
        engine.loadSource(SOURCE);
        engine.runMain();

        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program, lib.signatures(), natives);
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(
                Compiler.compile(program, natives, lib.signatures())));
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add, null, null, natives, lib.classes(), new StaticStore())
                .runMain(Collections.emptyList());

        assertEquals(EXPECTED, interpreted);
        assertEquals(interpreted, compiled);
    }
}
