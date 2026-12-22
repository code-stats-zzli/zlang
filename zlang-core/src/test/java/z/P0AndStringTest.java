package z;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.db.data.engine.SqlEngine;
import z.db.data.store.ObjectStore;
import z.engine.ZEngine;
import z.host.ZHost;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.Interpreter;
import z.runtime.ObjectHeap;
import z.runtime.ObjectTable;
import z.runtime.ZObject;
import z.runtime.ZString;
import z.vm.Vm;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P0 统一 OID / 方法重载 与 P1 String 标准库类的回归测试。 */
class P0AndStringTest {

    @TempDir Path tempDir;

    private static List<String> compileAndRun(String source, ObjectTable table) {
        Ast.Program program = Parser.parse(source);
        Sema.check(program);
        Bytecode.ProgramCode code = Compiler.compile(program);
        List<String> out = new ArrayList<>();
        Vm vm = new Vm(code, out::add, null, () -> table);
        vm.runMain(new ArrayList<>());
        return out;
    }

    private static List<String> interpretAndRun(String source, ObjectTable table) {
        Ast.Program program = Parser.parse(source);
        Sema.check(program);
        List<String> out = new ArrayList<>();
        Interpreter interpreter = new Interpreter(program, out::add, null, null, () -> table);
        interpreter.runMain(new ArrayList<>());
        return out;
    }

    @Test
    void unifiedOidHeapAllocatesDirectlyIntoObjectStore() {
        ObjectStore store = new ObjectStore();
        ObjectHeap heap = new ObjectHeap(() -> store);
        ZObject a = heap.alloc("Node");
        ZObject b = heap.alloc("Node");
        assertSame(a, store.get(a.oid));
        assertSame(b, store.get(b.oid));
        assertNotEquals(a.oid, b.oid);
        assertEquals(2, store.count("Node"));
        assertEquals(2, heap.liveCount());

        heap.setRootSource(List.of(a));
        heap.collect();
        assertEquals(1, store.count("Node"), "GC 应从统一对象表中移除未标记对象");
        assertSame(a, store.get(a.oid));
        assertEquals(null, store.get(b.oid));
    }

    @Test
    void zEngineWithStoreWritesRuntimeObjectsIntoStore() {
        ObjectStore store = new ObjectStore();
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withStore(out::add, () -> store);
        engine.loadSource("public class Node { public int v = 1; }\n"
                + "public static void main() { Node a = new Node(); Node b = new Node(); print(count(Node)); }");
        engine.runMain();
        assertEquals(List.of("2"), out);
        assertEquals(2, store.count("Node"));
        assertEquals(2, engine.liveCount());
    }

    @Test
    void methodOverloadingWorksInBothModes() {
        String source = "public class Calc {\n"
                + "  public int add(int a) { return a + 1; }\n"
                + "  public int add(int a, int b) { return a + b; }\n"
                + "  public String show(int a) { return \"one\"; }\n"
                + "  public String show(String a) { return a; }\n"
                + "}\n"
                + "public static void main() {\n"
                + "  Calc c = new Calc();\n"
                + "  print(c.add(5));\n"
                + "  print(c.add(5, 7));\n"
                + "  print(c.show(1));\n"
                + "  print(c.show(\"text\"));\n"
                + "}\n";
        List<String> expected = List.of("6", "12", "one", "text");
        assertEquals(expected, interpretAndRun(source, new ObjectStore()));
        assertEquals(expected, compileAndRun(source, new ObjectStore()));
    }

    @Test
    void stringLiteralsAreInternedAndConcatCreatesNonInternedObject() {
        ObjectStore store = new ObjectStore();
        String source = "public static void main() {\n"
                + "  String a = \"hello\";\n"
                + "  String b = \"hello\";\n"
                + "  print(a == b);\n"
                + "  print(count(String));\n"
                + "  String c = a + \" world\";\n"
                + "  print(c);\n"
                + "  print(count(String));\n"
                + "}\n";
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withStore(out::add, () -> store);
        engine.loadSource(source);
        engine.runMain();
        // "hello" 与 " world" 两个字面量驻留，拼接结果另分配一个非驻留对象
        assertEquals(List.of("true", "1", "hello world", "3"), out);
        assertEquals(3, store.count("String"));
        assertTrue(store.ofClass("String").get(0) instanceof ZString);
    }

    @Test
    void stringMethodsAndPrintWorkInBothModes() {
        String source = "public static void main() {\n"
                + "  String s = \"Hello\";\n"
                + "  String t = s + \", \" + 42;\n"
                + "  print(t);\n"
                + "  print(t.length());\n"
                + "  print(t.charAt(0));\n"
                + "  print(t.substring(0, 5));\n"
                + "  print(t.equals(\"Hello, 42\"));\n"
                + "  print(t.isEmpty());\n"
                + "  print(t.indexOf(\"42\"));\n"
                + "  print(t.concat(\"!\"));\n"
                + "  print(\"123\".parseInt());\n"
                + "}\n";
        List<String> expected = List.of("Hello, 42", "9", "H", "Hello", "true",
                "false", "7", "Hello, 42!", "123");
        assertEquals(expected, interpretAndRun(source, new ObjectStore()));
        assertEquals(expected, compileAndRun(source, new ObjectStore()));
    }

    @Test
    void stringSupportsFieldsParametersAndReturnValues() {
        String source = "public class Greeter {\n"
                + "  private String prefix;\n"
                + "  public Greeter(String prefix) { this.prefix = prefix; }\n"
                + "  public String greet(String name) { return this.prefix + name; }\n"
                + "}\n"
                + "public static void main() {\n"
                + "  Greeter g = new Greeter(\"Hi, \");\n"
                + "  print(g.greet(\"Z\"));\n"
                + "}\n";
        assertEquals(List.of("Hi, Z"), interpretAndRun(source, new ObjectStore()));
        assertEquals(List.of("Hi, Z"), compileAndRun(source, new ObjectStore()));
    }

    @Test
    void sqlStringColumnPersistsAndRestores() throws Exception {
        Path dir = tempDir.resolve("zrun-string");
        ZHost host = new ZHost(dir);
        List<Map<String, Object>> results = host.sql(
                "CREATE CLASS Person (name String DEFAULT \"anon\"); "
                + "INSERT INTO Person (name) VALUES (\"Ada\"); "
                + "SELECT OID, name FROM Person;");
        for (Map<String, Object> r : results) {
            assertTrue(Boolean.TRUE.equals(r.get("ok")), String.valueOf(r));
        }
        assertTrue(String.valueOf(results.get(2).get("rows")).contains("Ada"), String.valueOf(results.get(2)));
        host.checkpoint();

        ZHost reopened = new ZHost(dir);
        List<Map<String, Object>> queried = reopened.sql("SELECT OID, name FROM Person;");
        assertTrue(String.valueOf(queried.get(0).get("rows")).contains("Ada"), String.valueOf(queried));
        assertTrue(String.valueOf(reopened.runtimeSnapshot().get("sqlEngine")).contains("Person"));
    }

    @Test
    void stringDemoRunsEndToEndThroughHost() throws Exception {
        Path demo = java.nio.file.Paths.get("demos", "string-demo", "main.z");
        String source = new String(java.nio.file.Files.readAllBytes(demo), java.nio.charset.StandardCharsets.UTF_8);
        ZHost host = new ZHost(tempDir.resolve("zrun-demo"));
        Map<String, Object> result = host.execute(source);
        assertEquals("OK", result.get("return") == null ? "OK" : result.get("return"), String.valueOf(result));
        String output = String.valueOf(result.get("output"));
        assertTrue(output.contains("Hello, Z"), output);
        assertTrue(output.contains("Hello, "), output);
        Map<String, Object> graph = host.graphSnapshot();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) graph.get("nodes");
        assertTrue(nodes.stream().anyMatch(n -> Boolean.TRUE.equals(n.get("builtin"))
                && "String".equals(n.get("name"))), String.valueOf(graph));
        assertTrue(((Number) graph.get("objectCount")).intValue() > 0);
    }

    @Test
    void sqlViewShowsStringBuiltinClass() {
        ObjectStore store = new ObjectStore();
        ZString s = store.intern("builtin");
        assertEquals(1, store.count("String"));
        assertEquals("builtin", s.value());
        assertEquals("builtin", s.toString());
    }
}
