package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Compiler;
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
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 8 个包装类、自动装箱拆箱与 Map/List/Set 集合的双模式一致性。 */
class CollectionsTest {

    private static final String SOURCE =
            "import std.lang.Integer;\n" +
            "import std.lang.Long;\n" +
            "import std.util.ArrayList;\n" +
            "import std.util.HashMap;\n" +
            "import std.util.HashSet;\n" +
            "import std.util.List;\n" +
            "import std.util.Map;\n" +
            "import std.util.Set;\n" +
            "public static void main() {\n" +
            "  Integer x = 5;\n" +
            "  int n = x;\n" +
            "  print(n);\n" +
            "  print(x + 1);\n" +
            "  Object o = true;\n" +
            "  print(o);\n" +
            "  print(std.lang.Integer.MAX_VALUE);\n" +
            "  print(std.lang.Byte.MIN_VALUE);\n" +
            "  print(x.intValue());\n" +
            "  print(x.toString());\n" +
            "  List list = new ArrayList();\n" +
            "  list.add(1);\n" +
            "  list.add(2);\n" +
            "  list.add(2);\n" +
            "  print(list.size());\n" +
            "  print(list.get(1));\n" +
            "  print(list.contains(2));\n" +
            "  Map map = new HashMap();\n" +
            "  map.put(\"a\", 1);\n" +
            "  map.put(\"b\", 2);\n" +
            "  print(map.get(\"a\"));\n" +
            "  print(map.size());\n" +
            "  Set set = new HashSet();\n" +
            "  set.add(\"x\");\n" +
            "  set.add(\"x\");\n" +
            "  print(set.size());\n" +
            "  print(set.contains(\"x\"));\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList(
            "5", "6", "true", "2147483647", "-128", "5", "5",
            "3", "2", "true", "1", "2", "1", "true");

    private static ZbcLibrary library() throws Exception {
        return ZbcLibrary.loadPath(Paths.get("build/stdlib/lib"));
    }

    @Test
    void interpreterRunsCollectionsAndBoxing() throws Exception {
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(out::add);
        engine.loadLibrary(library());
        engine.loadSource(SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, out);
    }

    @Test
    void compiledAndSourceModesAgree() throws Exception {
        ZbcLibrary libs = library();
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program, libs.signatures(), NativeRegistry.standard());

        List<String> compiled = new ArrayList<>();
        new Vm(Compiler.compile(program, NativeRegistry.standard(), libs.signatures()),
                compiled::add, null, null, NativeRegistry.standard(), libs.classes(), new StaticStore())
                .runMain(java.util.Collections.emptyList());
        assertEquals(EXPECTED, compiled);
    }

    @Test
    void allEightWrappersExposePrimitiveValues() throws Exception {
        String src =
                "import std.lang.*;\n" +
                "public static void main() {\n" +
                "  print(new Boolean(true).booleanValue());\n" +
                "  print(new Byte((byte) 3).byteValue());\n" +
                "  print(new Short((short) 4).shortValue());\n" +
                "  print(new Character('a').charValue());\n" +
                "  print(new Integer(5).intValue());\n" +
                "  print(new Long(6L).longValue());\n" +
                "  print(new Float(1.5f).floatValue());\n" +
                "  print(new Double(2.5).doubleValue());\n" +
                "}\n";
        ZbcLibrary libs = library();
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(out::add);
        engine.loadLibrary(libs);
        engine.loadSource(src);
        engine.runMain();
        assertEquals(Arrays.asList("true", "3", "4", "a", "5", "6", "1.5", "2.5"), out);

        Ast.Program program = Parser.parse(src);
        Sema.check(program, libs.signatures(), NativeRegistry.standard());
        List<String> compiled = new ArrayList<>();
        new Vm(Compiler.compile(program, NativeRegistry.standard(), libs.signatures()),
                compiled::add, null, null, NativeRegistry.standard(), libs.classes(), new StaticStore())
                .runMain(java.util.Collections.emptyList());
        assertEquals(out, compiled);
    }
}
