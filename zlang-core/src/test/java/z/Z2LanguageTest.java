package z;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.Interpreter;
import z.runtime.ZObject;
import z.vm.Vm;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Z2LanguageTest {
    private static final String SOURCE =
            "public class Counter {\n" +
            "  private int value;\n" +
            "  private int step;\n" +
            "  public Counter(int value, int step) { this.value = value; this.step = step; }\n" +
            "  public int inc() { this.value = this.value + this.step; return this.value; }\n" +
            "}\n" +
            "public static int factorial(int n) { if (n <= 1) return 1; return n * factorial(n - 1); }\n" +
            "public static void main() {\n" +
            "  byte b = 1; short s = 2; int i = b + s; long l = i + 3L;\n" +
            "  float f = 1.5f; double d = f + 2.0d; char c = 'A'; boolean ok = true;\n" +
            "  print(i); print(l); print(d); print(c); print(ok);\n" +
            "  Counter counter = new Counter(10, 2);\n" +
            "  print(counter.inc()); print(counter.inc()); print(factorial(5));\n" +
            "  for (int k = 0; k < 3; k++) { print(k); }\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList(
            "3", "6", "3.5", "A", "true", "12", "14", "120", "0", "1", "2");

    @Test
    void interpreterRunsJavaStyleProgram() {
        List<String> output = new ArrayList<>();
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        new Interpreter(program, output::add).runMain(Collections.emptyList());
        assertEquals(EXPECTED, output);
    }

    @Test
    void bytecodeVmMatchesInterpreter() {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);

        List<String> interpreted = new ArrayList<>();
        new Interpreter(program, interpreted::add).runMain(Collections.emptyList());

        Bytecode.ProgramCode code = Compiler.compile(program);
        byte[] bytes = Bytecode.write(code);
        Bytecode.ProgramCode restored = Bytecode.read(bytes);
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add).runMain(Collections.emptyList());

        assertEquals(interpreted, compiled);
    }

    @Test
    void javaStyleExamplesArePresentAndRunnable() throws Exception {
        assertExample("examples/v2/main.z", EXPECTED);
        assertExample("examples/v2/class_field.z", Arrays.asList("5", "35", "12", "23"));
        assertExample("examples/v2/gc_stress.z", Collections.singletonList("299"));
    }

    private static void assertExample(String path, List<String> expected) throws Exception {
        Path p = java.nio.file.Paths.get(path);
        assertTrue(Files.exists(p), "缺少 Java 语法示例: " + path);
        String text = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        assertTrue(text.contains("public"), "示例必须使用 Java 语法: " + path);
        assertTrue(!text.contains("fn main") && !text.contains("var "),
                "示例不得使用 v1 语法: " + path);

        Ast.Program program = Parser.parse(text);
        Sema.check(program);
        List<String> output = new ArrayList<>();
        new Interpreter(program, output::add).runMain(Collections.emptyList());
        assertEquals(expected, output, path);
    }
}
