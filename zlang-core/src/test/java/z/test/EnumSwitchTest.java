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
import z.runtime.Interpreter;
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

/** enum 语法、name/ordinal/values/valueOf 与 switch 枚举支持（含双模式一致性）。 */
class EnumSwitchTest {

    private static final String SOURCE =
            "public enum Color { RED, GREEN, BLUE }\n" +
            "public static String describe(Color c) {\n" +
            "  switch (c) {\n" +
            "    case Color.RED: return \"red\";\n" +
            "    case Color.GREEN: return \"green\";\n" +
            "    case Color.BLUE: return \"blue\";\n" +
            "    default: return \"?\";\n" +
            "  }\n" +
            "}\n" +
            "public static String classify(int n) {\n" +
            "  String kind = \"other\";\n" +
            "  switch (n) {\n" +
            "    case 1:\n" +
            "    case 2: kind = \"small\"; break;\n" +
            "    case 3: kind = \"three\"; break;\n" +
            "    default: kind = \"big\";\n" +
            "  }\n" +
            "  return kind;\n" +
            "}\n" +
            "public static String greet(String who) {\n" +
            "  switch (who) {\n" +
            "    case \"z\": return \"hello z\";\n" +
            "    case \"java\": return \"hello java\";\n" +
            "    default: return \"hello\";\n" +
            "  }\n" +
            "}\n" +
            "public static void main() {\n" +
            "  Color c = Color.GREEN;\n" +
            "  print(c.name());\n" +
            "  print(c.ordinal());\n" +
            "  print(c.toString());\n" +
            "  print(describe(c));\n" +
            "  print(Color.values().length);\n" +
            "  print(Color.valueOf(\"BLUE\").ordinal());\n" +
            "  print(classify(1));\n" +
            "  print(classify(2));\n" +
            "  print(classify(3));\n" +
            "  print(classify(9));\n" +
            "  print(greet(\"z\"));\n" +
            "  print(greet(\"unknown\"));\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList(
            "GREEN", "1", "GREEN", "green", "3", "2",
            "small", "small", "three", "big", "hello z", "hello");

    @Test
    void enumAndSwitchWorkInInterpreter() {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        List<String> out = new ArrayList<>();
        new Interpreter(program, out::add).runMain(Collections.emptyList());
        assertEquals(EXPECTED, out);
    }

    @Test
    void interpreterAndVmAgreeAndZbc3RoundTrips() throws Exception {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Bytecode.ProgramCode code = Compiler.compile(program);
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(code));

        Ast.ClassDecl signature = Zbc3.signature(Zbc3.readClass(Zbc3.writeClass(code.classes.get("Color"))));
        assertEquals("Color", signature.qualifiedName());
        assertEquals(3, signature.fields.stream().filter(f -> f.isStatic).count());
        assertTrue(signature.isFinal);
        assertTrue(signature.methods.stream().anyMatch(m -> m.name.equals("values") && m.isStatic));
        assertTrue(signature.methods.stream().anyMatch(m -> m.name.equals("valueOf") && m.isStatic));

        List<String> interpreted = new ArrayList<>();
        new Interpreter(program, interpreted::add, null, null, null,
                NativeRegistry.standard(), null, new z.runtime.StaticStore())
                .runMain(Collections.emptyList());
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add, null, null,
                NativeRegistry.standard(), Collections.emptyMap(), new z.runtime.StaticStore())
                .runMain(Collections.emptyList());
        assertEquals(EXPECTED, interpreted);
        assertEquals(EXPECTED, compiled);
    }

    @Test
    void enumRejectsInheritanceAndConstantReassignment() {
        assertThrows(IllegalArgumentException.class, () -> Sema.check(Parser.parse(
                "public enum Suit { SPADE, HEART }\n" +
                "public class Bad extends Suit {}\n" +
                "public static void main() {}\n")));
        Ast.Program program = Parser.parse(
                "public enum Suit { SPADE, HEART }\n" +
                "public static void main() { Suit.SPADE = Suit.HEART; }\n");
        assertThrows(IllegalArgumentException.class, () -> Sema.check(program));
    }

    @Test
    void enumWithCustomMembersAndValueOfError() throws Exception {
        String src =
                "public enum Level {\n" +
                "  LOW, HIGH;\n" +
                "  public int score() { return this.ordinal() * 10; }\n" +
                "}\n" +
                "public static void main() {\n" +
                "  print(Level.HIGH.score());\n" +
                "  try { Level.valueOf(\"NONE\"); } catch (IllegalArgumentException e) { print(e.getMessage()); }\n" +
                "}\n";
        ZbcLibrary libs = ZbcLibrary.loadPath(Paths.get("build/stdlib/lib"));
        NativeRegistry natives = NativeRegistry.standard();
        Ast.Program program = Parser.parse(src);
        Sema.check(program, libs.signatures(), natives);
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(out::add);
        engine.loadLibrary(libs);
        engine.loadSource(src);
        engine.runMain();
        assertEquals(Arrays.asList("10", "No enum constant: NONE"), out);
        List<String> vmOut = new ArrayList<>();
        new Vm(Compiler.compile(program, natives, libs.signatures()), vmOut::add, null, null,
                natives, libs.classes(), new StaticStore())
                .runMain(Collections.emptyList());
        assertEquals(out, vmOut);
    }
}
