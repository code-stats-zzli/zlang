package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.vm.Vm;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/** 命名空间、数组、extern、接口、异常与泛型的双模式一致性测试。 */
class StdlibFeatureTest {

    @Test
    void packageAndQualifiedName() {
        assertParity("package demo.app;\n"
                + "class Box { public int value() { return 7; } }\n"
                + "public static void main() {\n"
                + "    demo.app.Box b = new demo.app.Box();\n"
                + "    print(b.value());\n"
                + "}\n", "7");
    }

    @Test
    void parserAcceptsImports() {
        assertDoesNotThrow(() -> Parser.parse("package demo;\nimport java.util.List;\n"
                + "import util.*;\npublic static void main() { print(1); }\n"));
    }

    @Test
    void arrays() {
        assertParity("public static void main() {\n"
                + "    int[] a = new int[3];\n"
                + "    a[0] = 10;\n"
                + "    a[1] = a[0] + 5;\n"
                + "    a[2] += 2;\n"
                + "    print(a.length);\n"
                + "    print(a[1]);\n"
                + "    int[] b = new int[] {1, 2, 3};\n"
                + "    print(b[2]);\n"
                + "}\n", "3\n15\n3");
    }

    @Test
    void externNativeFunction() {
        assertParity("extern double math.sqrt(double x);\n"
                + "public static void main() { print(math.sqrt(9.0)); }\n", "3.0");
    }

    @Test
    void interfaceDispatch() {
        assertParity("interface Greeter { String greet(); }\n"
                + "class English implements Greeter {\n"
                + "    public String greet() { return \"hi\"; }\n"
                + "}\n"
                + "public static void main() {\n"
                + "    Greeter g = new English();\n"
                + "    print(g.greet());\n"
                + "}\n", "hi");
    }

    @Test
    void exceptionTryCatchFinally() {
        assertParity("class Boom {}\n"
                + "public static void main() {\n"
                + "    try {\n"
                + "        throw new Boom();\n"
                + "        print(1);\n"
                + "    } catch (Boom e) {\n"
                + "        print(2);\n"
                + "    } finally {\n"
                + "        print(3);\n"
                + "    }\n"
                + "}\n", "2\n3");
    }

    @Test
    void generics() {
        assertParity("class Box<T> {\n"
                + "    T value;\n"
                + "    public Box(T v) { this.value = v; }\n"
                + "    public T get() { return this.value; }\n"
                + "}\n"
                + "public static void main() {\n"
                + "    Box<String> b = new Box<String>(\"hello\");\n"
                + "    print(b.get());\n"
                + "}\n", "hello");
    }

    private static void assertParity(String source, String expected) {
        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(interpreted::add);
        engine.loadSource(source);
        engine.runMain();
        assertEquals(expected, String.join("\n", interpreted), "源码直跑输出不符");

        List<String> compiled = new ArrayList<>();
        Ast.Program program = Parser.parse(source);
        Sema.check(program);
        Bytecode.ProgramCode code = Compiler.compile(program);
        new Vm(code, compiled::add).runMain(new ArrayList<>());
        assertEquals(expected, String.join("\n", compiled), "编译执行输出不符");
    }
}
