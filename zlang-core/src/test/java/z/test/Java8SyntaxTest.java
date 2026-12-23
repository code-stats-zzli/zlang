package z.test;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.ZbcLibrary;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.runtime.Assertions;
import z.runtime.NativeRegistry;
import z.runtime.StaticStore;
import z.vm.Vm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Java 8 语法补齐：字面量、volatile/transient、varargs、multi-catch 与 assert 的双模式一致性。 */
class Java8SyntaxTest {

    private static final String SOURCE =
            "import static std.lang.Integer.parseInt;\n" +
            "import static std.lang.Integer.MAX_VALUE;\n" +
            "extern boolean system.assertionsEnabled();\n" +
            "public class VarSample {\n" +
            "  public volatile int counter;\n" +
            "  public transient String cache;\n" +
            "  public int sum(String label, int... values) {\n" +
            "    int total = 0;\n" +
            "    for (int i = 0; i < values.length; i++) total += values[i];\n" +
            "    return total;\n" +
            "  }\n" +
            "  public static String join(String sep, String... parts) {\n" +
            "    String out = \"\";\n" +
            "    for (int i = 0; i < parts.length; i++) {\n" +
            "      if (i > 0) out = out + sep;\n" +
            "      out = out + parts[i];\n" +
            "    }\n" +
            "    return out;\n" +
            "  }\n" +
            "}\n" +
            "public interface Greeter {\n" +
            "  String greet(String name);\n" +
            "  default String welcome(String name) { return \"Hello, \" + this.greet(name); }\n" +
            "  static String tag() { return \"GREET\"; }\n" +
            "}\n" +
            "public class PoliteGreeter implements Greeter {\n" +
            "  public String greet(String name) { return name + \"!\"; }\n" +
            "}\n" +
            "public static int sumAll(int... xs) {\n" +
            "  int s = 0;\n" +
            "  for (int i = 0; i < xs.length; i++) s += xs[i];\n" +
            "  return s;\n" +
            "}\n" +
            "public static void main() {\n" +
            "  print(0b1010);\n" +
            "  print(0B11_00);\n" +
            "  print(077);\n" +
            "  print(0_77L);\n" +
            "  print(1_000_000);\n" +
            "  print(0xFF_FF);\n" +
            "  print(system.assertionsEnabled());\n" +
            "  print(parseInt(\"42\"));\n" +
            "  print(MAX_VALUE);\n" +
            "  VarSample v = new VarSample();\n" +
            "  v.counter = 7;\n" +
            "  v.cache = \"temp\";\n" +
            "  print(v.counter);\n" +
            "  print(v.cache);\n" +
            "  print(v.sum(\"a\", 1, 2, 3));\n" +
            "  print(v.sum(\"b\"));\n" +
            "  int[] arr = new int[]{4, 5, 6};\n" +
            "  print(v.sum(\"c\", arr));\n" +
            "  print(VarSample.join(\"-\", \"x\", \"y\", \"z\"));\n" +
            "  print(sumAll(10, 20, 30));\n" +
            "  print(sumAll());\n" +
            "  String caught = \"\";\n" +
            "  try {\n" +
            "    throw new IllegalArgumentException(\"bad\");\n" +
            "  } catch (IllegalArgumentException | IllegalStateException e) {\n" +
            "    caught = e.getMessage();\n" +
            "  }\n" +
            "  print(caught);\n" +
            "  PoliteGreeter g = new PoliteGreeter();\n" +
            "  print(g.greet(\"z\"));\n" +
            "  print(g.welcome(\"z\"));\n" +
            "  print(Greeter.tag());\n" +
            "  assert true : \"ok\";\n" +
            "  try {\n" +
            "    assert 1 == 2 : \"assert failed\";\n" +
            "  } catch (AssertionError e) {\n" +
            "    print(\"assert caught\");\n" +
            "  }\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList(
            "10", "12", "63", "63", "1000000", "65535", "true", "42", "2147483647",
            "7", "temp", "6", "0", "15", "x-y-z", "60", "0", "bad",
            "z!", "Hello, z!", "GREET", "assert caught");

    private boolean prevAssertions;

    @BeforeEach
    void enableAssertions() {
        prevAssertions = Assertions.enabled();
        Assertions.setEnabled(true);
    }

    @AfterEach
    void restoreAssertions() {
        Assertions.setEnabled(prevAssertions);
    }

    @Test
    void java8SyntaxIsConsistentAcrossModes() throws Exception {
        ZbcLibrary lib = ZbcLibrary.standard();
        NativeRegistry natives = NativeRegistry.standard();

        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(interpreted::add);
        engine.loadLibrary(lib);
        engine.loadSource(SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, interpreted);

        z.lang.ast.Ast.Program ast = Parser.parse(SOURCE);
        Sema.check(ast, lib.signatures(), natives);
        Bytecode.ProgramCode compiled = Compiler.compile(ast, natives, lib.signatures());
        List<String> vmOut = new ArrayList<>();
        new Vm(compiled, vmOut::add, null, null, natives, lib.classes(), new StaticStore())
                .runMain(Collections.emptyList());
        assertEquals(EXPECTED, vmOut);
    }
}
