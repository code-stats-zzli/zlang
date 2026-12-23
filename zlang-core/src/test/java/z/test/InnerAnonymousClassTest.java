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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 内部类/匿名类在源码直跑与字节码 VM 双模式下的语义一致性。 */
class InnerAnonymousClassTest {
    private static final String SOURCE = ""
            + "public class Outer {\n"
            + "    private int base = 10;\n"
            + "    public static class Nested { private int v; public Nested(int v) { this.v = v; } public int doubled() { return this.v * 2; } }\n"
            + "    public class Inner {\n"
            + "        private int offset;\n"
            + "        public Inner(int o) { this.offset = o; }\n"
            + "        public int compute(int x) { return base + this.offset + x; }\n"
            + "    }\n"
            + "    public interface Transformer { int apply(int x); }\n"
            + "    public Outer(int b) { this.base = b; }\n"
            + "    public int getBase() { return this.base; }\n"
            + "    public Transformer makeAdder(int delta) {\n"
            + "        int factor = 3;\n"
            + "        return new Transformer() { public int apply(int x) { return base + delta + x * factor; } };\n"
            + "    }\n"
            + "}\n"
            + "public abstract class Greeter {\n"
            + "    protected String prefix;\n"
            + "    public Greeter(String p) { this.prefix = p; }\n"
            + "    public abstract String greet(String name);\n"
            + "}\n"
            + "public static void main() {\n"
            + "    Outer.Nested n = new Outer.Nested(21);\n"
            + "    System.out.println(n.doubled());\n"
            + "    Outer o = new Outer(100);\n"
            + "    Outer.Inner i = o.new Inner(5);\n"
            + "    System.out.println(i.compute(7));\n"
            + "    Outer.Transformer t = o.makeAdder(4);\n"
            + "    System.out.println(t.apply(10));\n"
            + "    Greeter g = new Greeter(\"Hello\") { public String greet(String name) { return this.prefix + \",\" + name; } };\n"
            + "    System.out.println(g.greet(\"Z\"));\n"
            + "}\n";

    private static final List<String> EXPECTED = Arrays.asList("42", "112", "134", "Hello,Z");

    @Test
    void innerAndAnonymousClassesMatchAcrossModes() throws Exception {
        ZbcLibrary lib = ZbcLibrary.standard();
        NativeRegistry natives = NativeRegistry.standard();

        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(interpreted::add);
        engine.loadLibrary(lib);
        engine.loadSource(SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, interpreted);

        Ast.Program ast = Parser.parse(SOURCE);
        Sema.check(ast, lib.signatures(), natives);
        Bytecode.ProgramCode compiled = Compiler.compile(ast, natives, lib.signatures());
        List<String> vmOut = new ArrayList<>();
        new Vm(compiled, vmOut::add, null, null, natives, lib.classes(), new StaticStore())
                .runMain(Collections.emptyList());
        assertEquals(EXPECTED, vmOut);
    }
}
