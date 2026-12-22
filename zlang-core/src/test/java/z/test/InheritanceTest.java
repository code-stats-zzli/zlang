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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 类继承 extends、虚方法重写、super 调用与构造器链：双模式一致性与字节码往返。 */
class InheritanceTest {

    private static final String SOURCE =
            "public class Animal {\n" +
            "  public static int created = 0;\n" +
            "  public int legs;\n" +
            "  public int level;\n" +
            "  public Animal(int legs, int level) { this.legs = legs; this.level = level; created = created + 1; }\n" +
            "  public int describe() { return this.legs * 10 + this.level; }\n" +
            "  public final int kind() { return 1; }\n" +
            "}\n" +
            "public class Dog extends Animal {\n" +
            "  public int barkCount;\n" +
            "  public Dog(int legs) { super(legs, 2); this.barkCount = 0; }\n" +
            "  public int describe() { return super.describe() + 100; }\n" +
            "  public int bark() { this.barkCount = this.barkCount + 1; return this.barkCount; }\n" +
            "}\n" +
            "public class Puppy extends Dog {\n" +
            "  public Puppy() { super(3); }\n" +
            "  public int describe() { return super.describe() + 1000; }\n" +
            "}\n" +
            "public static void main() {\n" +
            "  Dog d = new Dog(4);\n" +
            "  Animal a = d;\n" +
            "  print(a.describe());\n" +
            "  print(a.legs);\n" +
            "  print(d.bark());\n" +
            "  Animal p = new Puppy();\n" +
            "  print(p.describe());\n" +
            "  print(p.kind());\n" +
            "  print(Animal.created);\n" +
            "}\n";

    private static final List<String> EXPECTED =
            Arrays.asList("142", "4", "1", "1132", "1", "2");

    @Test
    void interpreterRunsInheritanceChain() {
        List<String> output = new ArrayList<>();
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        new Interpreter(program, output::add).runMain(Collections.emptyList());
        assertEquals(EXPECTED, output);
    }

    @Test
    void interpreterAndVmAgreeOnVirtualDispatch() {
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
    void zbc3PreservesSuperClass() throws Exception {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Bytecode.ProgramCode code = Compiler.compile(program);
        assertEquals("Animal", code.classes.get("Dog").superClass);
        assertEquals("Dog", code.classes.get("Puppy").superClass);

        byte[] bytes = Zbc3.writeClass(code.classes.get("Puppy"));
        Bytecode.ClassCode restored = Zbc3.readClass(bytes);
        assertEquals("Dog", restored.superClass);
        assertEquals("Dog", Zbc3.signature(restored).superClass);
    }

    @Test
    void finalMethodCannotBeOverridden() {
        String bad =
                "public class Base { public final int f() { return 1; } }\n" +
                "public class Child extends Base { public int f() { return 2; } }\n" +
                "public static void main() {}\n";
        Ast.Program program = Parser.parse(bad);
        assertThrows(RuntimeException.class, () -> Sema.check(program));
    }

    @Test
    void cyclicInheritanceIsRejected() {
        String bad =
                "public class A extends B {}\n" +
                "public class B extends A {}\n" +
                "public static void main() {}\n";
        Ast.Program program = Parser.parse(bad);
        assertThrows(RuntimeException.class, () -> Sema.check(program));
    }

    @Test
    void implicitSuperNoArgConstructorWorks() {
        String src =
                "public class Base { public int v = 7; }\n" +
                "public class Child extends Base { public int get() { return this.v; } }\n" +
                "public static void main() { print(new Child().get()); }\n";
        Ast.Program program = Parser.parse(src);
        Sema.check(program);
        List<String> interpreted = new ArrayList<>();
        new Interpreter(program, interpreted::add).runMain(Collections.emptyList());
        List<String> compiled = new ArrayList<>();
        new Vm(Bytecode.read(Bytecode.write(Compiler.compile(program))), compiled::add)
                .runMain(Collections.emptyList());
        assertEquals(Collections.singletonList("7"), interpreted);
        assertEquals(interpreted, compiled);
    }
}
