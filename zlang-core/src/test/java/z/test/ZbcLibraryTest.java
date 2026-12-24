package z.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.Zbc3;
import z.compiler.ZbcLibrary;
import z.compiler.ZbcMain;
import z.db.data.store.ObjectStore;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ZType;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;
import z.runtime.ObjectTable;
import z.vm.Vm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ZBC3 按类编译、符号表读取与无源码 .zbc 类库调用测试。 */
class ZbcLibraryTest {

    private static final String LIB_SOURCE = "package std.util;\n"
            + "class Counter {\n"
            + "    private int value;\n"
            + "    public Counter(int start) { this.value = start; }\n"
            + "    public void inc() { this.value = this.value + 1; }\n"
            + "    public int get() { return this.value; }\n"
            + "    public static Counter of(int v) { return new Counter(v); }\n"
            + "    public static String label() { return \"counter\"; }\n"
            + "}\n";

    private static final String MAIN_SOURCE = "import std.util.Counter;\n"
            + "public static void main() {\n"
            + "    Counter a = new Counter(3);\n"
            + "    a.inc();\n"
            + "    print(a.get());\n"
            + "    Counter b = Counter.of(9);\n"
            + "    print(b.get());\n"
            + "    print(Counter.label());\n"
            + "    print(count(std.util.Counter));\n"
            + "}\n";

    @Test
    void zbc3WriteReadRoundTrip() throws IOException {
        byte[] data = Compiler.compileClassSource(LIB_SOURCE, null, NativeRegistry.standard());
        assertEquals("ZBC3", new String(data, 0, 4, StandardCharsets.US_ASCII));
        Bytecode.ClassCode cls = Zbc3.readClass(data);
        assertEquals("std.util.Counter", cls.name);
        assertFalse(cls.methods.isEmpty());
        assertTrue(cls.methods.containsKey("get()"));

        Ast.ClassDecl sig = Zbc3.signature(cls);
        assertEquals("std.util.Counter", sig.qualifiedName());
        assertEquals("Counter", sig.name);
        assertEquals(1, sig.fields.size());
        assertEquals(ZType.INT, sig.fields.get(0).type);
        assertEquals("label", sig.methods.stream().filter(m -> m.name.equals("label"))
                .findFirst().orElseThrow(() -> new AssertionError("缺少 label 方法")).name);

        byte[] bundle = Zbc3.writeLibrary(java.util.Collections.singletonMap(cls.name, cls));
        assertEquals(1, Zbc3.readLibrary(bundle).size());
        assertEquals("std.util.Counter", Zbc3.readLibrary(bundle).keySet().iterator().next());

        assertThrows(IOException.class, () -> Zbc3.readClass("NOPE0000".getBytes(StandardCharsets.US_ASCII)));
        byte[] badVersion = Arrays.copyOf(data, data.length);
        badVersion[7] = 99;
        assertThrows(IOException.class, () -> Zbc3.readClass(badVersion));
    }

    @Test
    void compiledLibraryWithoutSource(@TempDir Path temp) throws IOException {
        Path libDir = temp.resolve("lib");
        Path unit = libDir.resolve("std/util/Counter.zbc");
        Files.createDirectories(unit.getParent());
        Files.write(unit, Compiler.compileClassSource(LIB_SOURCE, null, NativeRegistry.standard()));

        ZbcLibrary library = ZbcLibrary.loadPath(libDir);
        assertEquals(1, library.size());
        assertEquals("std.util.Counter", library.resolve("Counter", "", Arrays.asList("std.util.Counter")));

        NativeRegistry natives = NativeRegistry.standard();
        ObjectTable table = new ObjectStore();
        List<String> compiled = new ArrayList<>();
        Ast.Program main = Parser.parse(MAIN_SOURCE);
        Sema.check(main, library.signatures(), natives);
        Bytecode.ProgramCode code = Compiler.compile(main, natives, library.signatures());
        new Vm(code, compiled::add, null, () -> table, natives, library.classes()).runMain(new ArrayList<>());
        assertEquals("4\n9\ncounter\n2", String.join("\n", compiled));

        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withStore(interpreted::add, () -> table);
        engine.loadLibrary(libDir);
        engine.loadSource(MAIN_SOURCE);
        engine.runMain();
        // 两次执行共用同一 ObjectTable，因此 count 看到累计 4 个库对象。
        assertEquals("4\n9\ncounter\n4", String.join("\n", interpreted));

        // 库方法内部创建的对象必须进入同一 ObjectTable，占用统一 OID。
        int libObjects = 0;
        for (z.runtime.ZObject obj : table.all()) {
            if ("std.util.Counter".equals(obj.className)) {
                assertTrue(obj.oid > 0);
                libObjects++;
            }
        }
        assertEquals(4, libObjects);
    }

    @Test
    void staticMethodInSourceUnit() {
        String src = "class Helper {\n"
                + "    public static int twice(int n) { return n + n; }\n"
                + "}\n"
                + "public static void main() { print(Helper.twice(21)); }\n";
        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(interpreted::add);
        engine.loadSource(src);
        engine.runMain();
        assertEquals("42", String.join("\n", interpreted));

        List<String> compiled = new ArrayList<>();
        Ast.Program program = Parser.parse(src);
        Sema.check(program);
        new Vm(Compiler.compile(program), compiled::add).runMain(new ArrayList<>());
        assertEquals("42", String.join("\n", compiled));
    }

    @Test
    void compileToolChainsIndependentUnits(@TempDir Path temp) throws IOException {
        Path src = temp.resolve("src");
        Path libOut = temp.resolve("lib-out");
        Files.createDirectories(src);
        Path base = src.resolve("Base.z");
        Path derived = src.resolve("Derived.z");
        Files.write(base, ("package chain;\n"
                + "class Base { public int value() { return 5; } }\n").getBytes(StandardCharsets.UTF_8));
        Files.write(derived, ("package chain;\n"
                + "class Derived { public int doubled() { Base b = new Base(); return b.value() * 2; } }\n")
                .getBytes(StandardCharsets.UTF_8));

        ZbcMain.run(new String[]{base.toString(), "--out-dir", libOut.toString()});
        ZbcMain.run(new String[]{derived.toString(), "--out-dir", libOut.toString(),
                "--lib", libOut.toString()});
        ZbcLibrary library = ZbcLibrary.loadPath(libOut);
        assertEquals(2, library.size());

        String mainSrc = "import chain.Derived;\n"
                + "public static void main() { Derived d = new Derived(); print(d.doubled()); }\n";
        Ast.Program main = Parser.parse(mainSrc);
        Sema.check(main, library.signatures(), NativeRegistry.standard());
        Bytecode.ProgramCode code = Compiler.compile(main, NativeRegistry.standard(), library.signatures());
        List<String> out = new ArrayList<>();
        new Vm(code, out::add, null, null, NativeRegistry.standard(), library.classes())
                .runMain(new ArrayList<>());
        assertEquals("10", String.join("\n", out));
    }

    @Test
    void cliCompileAndRunWithLibrary(@TempDir Path temp) throws Exception {
        Path libOut = temp.resolve("lib-out");
        Path counterZbc = libOut.resolve("std/util/Counter.zbc");
        Files.createDirectories(counterZbc.getParent());
        Files.write(counterZbc,
                Compiler.compileClassSource(LIB_SOURCE, null, NativeRegistry.standard()));
        Path app = temp.resolve("Main.z");
        Path appBytecode = temp.resolve("Main.zbc2");
        Files.write(app, MAIN_SOURCE.getBytes(StandardCharsets.UTF_8));

        z.compiler.Main.main(new String[]{app.toString(), "-o", appBytecode.toString(),
                "--lib", libOut.toString()});
        java.io.PrintStream original = System.out;
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        try {
            System.setOut(new java.io.PrintStream(captured, true, StandardCharsets.UTF_8.name()));
            z.vm.Main.main(new String[]{appBytecode.toString(), "--lib", libOut.toString()});
        } finally {
            System.setOut(original);
        }
        assertEquals("4\n9\ncounter\n2",
                captured.toString(StandardCharsets.UTF_8.name()).replace("\r\n", "\n").trim());
    }

    @Test
    void librarySignatureIsEnforced() throws IOException {
        byte[] bytes = Compiler.compileClassSource(LIB_SOURCE, null, NativeRegistry.standard());
        ZbcLibrary library = ZbcLibrary.of(java.util.Collections.singletonMap(
                "std.util.Counter", Zbc3.readClass(bytes)));
        assertThrows(RuntimeException.class, () -> {
            String bad = "import std.util.Counter;\n"
                    + "public static void main() { print(Counter.missing()); }\n";
            Ast.Program main = Parser.parse(bad);
            Sema.check(main, library.signatures(), NativeRegistry.standard());
        });
    }
}
