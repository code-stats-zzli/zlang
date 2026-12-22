package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.Zbc3;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.Interpreter;
import z.runtime.StaticStore;
import z.vm.Vm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 静态字段与 static {} 初始化块：语义、顺序、双模式一致性与字节码往返。 */
class StaticFieldTest {

    private static final String SOURCE =
            "public class Registry {\n" +
            "  public static int count = 10;\n" +
            "  static { print(count); count = count + 5; }\n" +
            "  public static final int LIMIT = 100;\n" +
            "  public static int bump() { count = count + 1; return count; }\n" +
            "  public int snapshot() { return count; }\n" +
            "}\n" +
            "public static void main() {\n" +
            "  print(Registry.LIMIT);\n" +
            "  print(Registry.count);\n" +
            "  Registry.count += 2;\n" +
            "  print(Registry.bump());\n" +
            "  Registry r = new Registry();\n" +
            "  print(r.snapshot());\n" +
            "  Registry.count++;\n" +
            "  print(Registry.count);\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList("10", "100", "15", "18", "18", "19");

    @Test
    void staticFieldsAndInitializerRunInSourceOrder() {
        List<String> output = new ArrayList<>();
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        new Interpreter(program, output::add).runMain(Collections.emptyList());
        assertEquals(EXPECTED, output);
    }

    @Test
    void interpreterAndVmShareStaticSemantics() {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Bytecode.ProgramCode code = Compiler.compile(program);
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(code));

        StaticStore interpretedStore = new StaticStore();
        List<String> interpreted = new ArrayList<>();
        new Interpreter(program, interpreted::add, null, null, null,
                z.runtime.NativeRegistry.standard(), null, interpretedStore).runMain(Collections.emptyList());

        StaticStore compiledStore = new StaticStore();
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add, null, null,
                z.runtime.NativeRegistry.standard(), Collections.emptyMap(), compiledStore)
                .runMain(Collections.emptyList());

        assertEquals(EXPECTED, interpreted);
        assertEquals(EXPECTED, compiled);
        assertEquals(19, ((Number) interpretedStore.get("Registry", "count")).intValue());
        assertEquals(100, ((Number) interpretedStore.get("Registry", "LIMIT")).intValue());
        assertEquals(19, ((Number) compiledStore.get("Registry", "count")).intValue());
        assertEquals(100, ((Number) compiledStore.get("Registry", "LIMIT")).intValue());
    }

    @Test
    void sharedStaticStoreInitializesClassOnlyOnce() {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(Compiler.compile(program)));

        StaticStore store = new StaticStore();
        List<String> first = new ArrayList<>();
        new Interpreter(program, first::add, null, null, null,
                z.runtime.NativeRegistry.standard(), null, store).runMain(Collections.emptyList());
        List<String> second = new ArrayList<>();
        new Vm(restored, second::add, null, null,
                z.runtime.NativeRegistry.standard(), Collections.emptyMap(), store)
                .runMain(Collections.emptyList());

        assertEquals(EXPECTED, first);
        assertEquals(Arrays.asList("100", "19", "22", "22", "23"), second);
        assertEquals(23, ((Number) store.get("Registry", "count")).intValue());
    }

    @Test
    void zbc3PreservesStaticFieldsAndInitializer() throws Exception {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Bytecode.ProgramCode code = Compiler.compile(program);
        Bytecode.ClassCode cls = code.classes.get("Registry");
        assertNotNull(cls);
        assertEquals(2, cls.staticFields.size());
        assertNotNull(cls.staticInitializer);

        byte[] bytes = Zbc3.writeClass(cls);
        Bytecode.ClassCode restored = Zbc3.readClass(bytes);
        assertEquals(2, restored.staticFields.size());
        assertNotNull(restored.staticInitializer);
        assertTrue(restored.staticInitializer.code.size() > 0);
        assertEquals(2, Zbc3.signature(restored).fields.stream().filter(f -> f.isStatic).count());
    }

    @Test
    void finalFieldCannotBeReassignedOutsideInitializer() {
        String bad =
                "public class Config {\n" +
                "  public static final int MAX = 5;\n" +
                "  public void breakIt() { Config.MAX = 6; }\n" +
                "}\n";
        Ast.Program program = Parser.parse(bad);
        assertThrows(RuntimeException.class, () -> Sema.check(program));
    }

    @Test
    void nonStaticFieldCannotBeAccessedViaClassName() {
        String bad =
                "public class Holder {\n" +
                "  public int value = 1;\n" +
                "  public static void main2() { print(Holder.value); }\n" +
                "}\n";
        Ast.Program program = Parser.parse(bad);
        assertThrows(RuntimeException.class, () -> Sema.check(program));
    }
}
