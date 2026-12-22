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
import z.runtime.ZThrowSignal;
import z.vm.Vm;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 标准异常类型体系（stdlib 的 Z 源码实现）、catch 层级匹配与 final 语义。 */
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

    private static ZbcLibrary library() throws Exception {
        return ZbcLibrary.loadPath(Paths.get("build/stdlib/lib"));
    }

    @Test
    void interpreterRunsExceptionHierarchy() throws Exception {
        List<String> output = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(output::add);
        engine.loadLibrary(library());
        engine.loadSource(SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, output);
    }

    @Test
    void interpreterAndVmAgreeOnExceptionHierarchy() throws Exception {
        ZbcLibrary libs = library();
        Ast.Program program = Parser.parse(SOURCE);
        NativeRegistry natives = NativeRegistry.standard();
        Sema.check(program, libs.signatures(), natives);
        Bytecode.ProgramCode restored = Bytecode.read(
                Bytecode.write(Compiler.compile(program, natives, libs.signatures())));
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add, null, null, natives, libs.classes(), new StaticStore())
                .runMain(Collections.emptyList());
        assertEquals(EXPECTED, compiled);
    }

    @Test
    void unhandledExceptionPropagatesAsZThrowSignal() throws Exception {
        String src =
                "public static void boom() {\n" +
                "  throw new IllegalStateException(\"boom\");\n" +
                "}\n" +
                "public static void main() {}\n";
        ZEngine engine = ZEngine.withOutput(s -> {});
        engine.loadLibrary(library());
        engine.loadSource(src);
        ZThrowSignal sig = assertThrows(ZThrowSignal.class, () -> engine.invoke("boom"));
        assertTrue(sig.payload instanceof z.runtime.ZObject);
        assertEquals("std.lang.IllegalStateException", ((z.runtime.ZObject) sig.payload).className);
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
