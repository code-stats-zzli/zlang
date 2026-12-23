package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.Zbc3;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.Interpreter;
import z.vm.Vm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** M1/M2：abstract 类与方法、构造器重载与 this(...) 委托，双模式一致与 ZBC3 v5 往返。 */
class AbstractAndConstructorOverloadTest {

    private static final String SOURCE =
            "public abstract class Shape {\n" +
            "  public static int inits = 0;\n" +
            "  public int kind;\n" +
            "  public Shape() { this(9); }\n" +
            "  public Shape(int kind) { this.kind = kind; Shape.inits = Shape.inits + 1; }\n" +
            "  public abstract int area();\n" +
            "  public int label() { return this.kind * 10 + this.area(); }\n" +
            "}\n" +
            "public class Rect extends Shape {\n" +
            "  public int w;\n" +
            "  public int h;\n" +
            "  public Rect() { this(1, 2); }\n" +
            "  public Rect(int w) { this(w, w); }\n" +
            "  public Rect(int w, int h) { super(1); this.w = w; this.h = h; }\n" +
            "  public int area() { return this.w * this.h; }\n" +
            "}\n" +
            "public static void main() {\n" +
            "  Rect a = new Rect();\n" +
            "  Rect b = new Rect(3);\n" +
            "  Rect c = new Rect(2, 5);\n" +
            "  print(a.label());\n" +
            "  print(b.label());\n" +
            "  print(c.label());\n" +
            "  print(Shape.inits);\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList("12", "19", "20", "3");

    @Test
    void abstractAndConstructorOverloadsAreConsistentAcrossModes() {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(Compiler.compile(program)));

        List<String> interpreted = new ArrayList<>();
        new Interpreter(program, interpreted::add).runMain(Collections.emptyList());
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add).runMain(Collections.emptyList());

        assertEquals(EXPECTED, interpreted);
        assertEquals(interpreted, compiled);
    }

    @Test
    void zbc3V5PreservesAbstractFlagsAndAllConstructors() throws Exception {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Bytecode.ProgramCode code = Compiler.compile(program);
        assertTrue(code.classes.get("Shape").isAbstract);
        assertEquals(2, code.classes.get("Shape").constructors.size());
        assertEquals(3, code.classes.get("Rect").constructors.size());

        Bytecode.ClassCode restoredShape = Zbc3.readClass(Zbc3.writeClass(code.classes.get("Shape")));
        assertTrue(restoredShape.isAbstract);
        assertEquals(2, restoredShape.constructors.size());
        Ast.ClassDecl sig = Zbc3.signature(restoredShape);
        assertTrue(sig.isAbstract);
        assertEquals(2, sig.constructors.size());

        Bytecode.MethodCode area = restoredShape.methods.get("area()");
        org.junit.jupiter.api.Assertions.assertNotNull(area);
        assertTrue(area.isAbstract);
    }

    @Test
    void abstractClassCannotBeInstantiated() {
        String bad =
                "public abstract class A { public abstract int f(); }\n" +
                "public static void main() { A a = new A(); }\n";
        Ast.Program program = Parser.parse(bad);
        assertThrows(RuntimeException.class, () -> Sema.check(program));
    }

    @Test
    void concreteSubclassMustImplementAbstractMethods() {
        String bad =
                "public abstract class A { public abstract int f(); public abstract int g(int x); }\n" +
                "public class B extends A { public int f() { return 1; } }\n" +
                "public static void main() {}\n";
        Ast.Program program = Parser.parse(bad);
        RuntimeException error = assertThrows(RuntimeException.class, () -> Sema.check(program));
        assertTrue(error.getMessage().contains("未实现抽象方法"));
    }

    @Test
    void abstractMethodCannotHaveBodyOrFinalModifier() {
        String withBody =
                "public abstract class A { public abstract int f() { return 1; } }\n" +
                "public static void main() {}\n";
        assertThrows(RuntimeException.class, () -> Sema.check(Parser.parse(withBody)));
        String both =
                "public abstract final class A {}\n" +
                "public static void main() {}\n";
        assertThrows(RuntimeException.class, () -> Sema.check(Parser.parse(both)));
    }

    @Test
    void duplicateConstructorSignatureIsRejected() {
        String bad =
                "public class P { public P(int x) {} public P(int y) {} }\n" +
                "public static void main() {}\n";
        assertThrows(RuntimeException.class, () -> Parser.parse(bad));
    }

    @Test
    void constructorDelegationChainIsRejected() {
        String bad =
                "public class P { public P() { this(1); } public P(int x) { this(); } }\n" +
                "public static void main() {}\n";
        Ast.Program program = Parser.parse(bad);
        assertThrows(RuntimeException.class, () -> Sema.check(program));
    }
}
