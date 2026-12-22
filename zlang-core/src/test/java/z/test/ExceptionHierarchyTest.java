package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.Interpreter;
import z.runtime.ZThrowSignal;
import z.vm.Vm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 标准异常类型体系、catch 层级匹配与 final 语义。 */
class ExceptionHierarchyTest {

    private static final String SOURCE =
            "public static void main() {\n" +
            "  try {\n" +
            "    throw new IllegalArgumentException(\"bad arg\");\n" +
            "  } catch (RuntimeException e) {\n" +
            "    print(e.getMessage());\n" +
            "  }\n" +
            "  try {\n" +
            "    throw new IndexOutOfBoundsException(\"oob\");\n" +
            "  } catch (Exception e) {\n" +
            "    print(e.getMessage());\n" +
            "  }\n" +
            "  try {\n" +
            "    throw new NullPointerException(\"null\");\n" +
            "  } catch (IllegalArgumentException e) {\n" +
            "    print(\"wrong\");\n" +
            "  } catch (Throwable t) {\n" +
            "    print(t.getMessage());\n" +
            "  }\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList("bad arg", "oob", "null");

    @Test
    void interpreterRunsExceptionHierarchy() {
        List<String> output = new ArrayList<>();
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        new Interpreter(program, output::add).runMain(Collections.emptyList());
        assertEquals(EXPECTED, output);
    }

    @Test
    void interpreterAndVmAgreeOnExceptionHierarchy() {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(Compiler.compile(program)));
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add).runMain(Collections.emptyList());
        assertEquals(EXPECTED, compiled);
    }

    @Test
    void unhandledExceptionPropagatesAsZThrowSignal() {
        String src =
                "public static void main() {\n" +
                "  throw new IllegalStateException(\"boom\");\n" +
                "}\n";
        Ast.Program program = Parser.parse(src);
        Sema.check(program);
        ZThrowSignal sig = assertThrows(ZThrowSignal.class,
                () -> new Interpreter(program, s -> {}).runMain(Collections.emptyList()));
        assertTrue(sig.payload instanceof z.runtime.ZObject);
        assertEquals("IllegalStateException", ((z.runtime.ZObject) sig.payload).className);
    }

    @Test
    void finalLocalVariableCannotBeReassigned() {
        String bad =
                "public static void main() {\n" +
                "  final int x = 1; x = 2;\n" +
                "}\n";
        assertThrows(RuntimeException.class, () -> Sema.check(Parser.parse(bad)));
    }

    @Test
    void finalParameterCannotBeReassigned() {
        String bad =
                "public static void f(final int x) { x = 3; }\n" +
                "public static void main() { f(1); }\n";
        assertThrows(RuntimeException.class, () -> Sema.check(Parser.parse(bad)));
    }

    @Test
    void finalClassCannotBeExtended() {
        String bad =
                "public final class Base {}\n" +
                "public class Child extends Base {}\n" +
                "public static void main() {}\n";
        assertThrows(RuntimeException.class, () -> Sema.check(Parser.parse(bad)));
    }
}
