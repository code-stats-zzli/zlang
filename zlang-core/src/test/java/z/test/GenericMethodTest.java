package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.Zbc3;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** N2：泛型方法、类型参数上界、调用点类型推断与显式类型实参的双模式一致性。 */
class GenericMethodTest {

    private static final String SOURCE =
            "import std.lang.Integer;\n" +
            "public class Box<T extends Integer> {\n" +
            "  public T value;\n" +
            "  public Box(T v) { this.value = v; }\n" +
            "  public T get() { return this.value; }\n" +
            "  public void set(T v) { this.value = v; }\n" +
            "  public static <U> U identity(U x) { return x; }\n" +
            "  public static <U extends Integer> int doubled(U x) { return x.intValue() * 2; }\n" +
            "}\n" +
            "public static <T> T echo(T value) { return value; }\n" +
            "public static void main() {\n" +
            "  Box<Integer> b = new Box<Integer>(21);\n" +
            "  print(b.get().intValue());\n" +
            "  b.set(new Integer(7));\n" +
            "  print(b.get().intValue());\n" +
            "  print(Box.identity(\"hi\"));\n" +
            "  print(Box.<String>identity(\"ok\"));\n" +
            "  print(Box.doubled(new Integer(6)));\n" +
            "  print(echo(\"z\"));\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList("21", "7", "hi", "ok", "12", "z");

    @Test
    void genericMethodsAndBoundsAreConsistentAcrossModes() throws Exception {
        ZbcLibrary lib = ZbcLibrary.loadPath(Paths.get("build/stdlib/lib"));
        NativeRegistry natives = NativeRegistry.standard();
        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(interpreted::add);
        engine.loadLibrary(lib);
        engine.loadSource(SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, interpreted);

        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program, lib.signatures(), natives);
        Bytecode.ProgramCode compiled = Compiler.compile(program, natives, lib.signatures());
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(compiled));
        List<String> vmOut = new ArrayList<>();
        new Vm(restored, vmOut::add, null, null, natives, lib.classes(), new StaticStore())
                .runMain(Collections.emptyList());
        assertEquals(interpreted, vmOut);

        // ZBC3 往返保留方法级类型参数与上界
        byte[] encoded = Zbc3.writeClass(compiled.classes.get("Box"));
        Bytecode.ClassCode roundTrip = Zbc3.readClass(encoded);
        assertTrue(roundTrip.typeParams.contains("T"));
        assertEquals("Integer", roundTrip.typeBounds.get("T").className);
        Bytecode.MethodCode doubled = restored.classes.get("Box").methods.get("doubled(Integer)");
        assertTrue(doubled.typeParams.contains("U"));
        assertEquals("Integer", doubled.typeBounds.get("U").className);
        assertEquals(10, Zbc3.VERSION);
    }

    @Test
    void genericBoundViolationIsRejected() {
        String bad = "public static <T extends Integer> int len(T x) { return x.intValue(); }\n" +
                "public static void main() { print(len(\"oops\")); }\n";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> Sema.check(Parser.parse(bad)));
        assertTrue(error.getMessage().contains("没有匹配的方法") || error.getMessage().contains("上界"),
                error.getMessage());
    }
}
