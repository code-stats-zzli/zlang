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

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** M3：Iterable 契约、增强 for 遍历集合、Collections 工具与有序/双端集合。 */
class CollectionsAndIterableTest {

    private static final String SOURCE =
            "import std.util.ArrayList;\n" +
            "import std.util.HashSet;\n" +
            "import std.util.LinkedList;\n" +
            "import std.util.ArrayDeque;\n" +
            "import std.util.LinkedHashMap;\n" +
            "import std.util.TreeMap;\n" +
            "import std.util.TreeSet;\n" +
            "import std.util.Collections;\n" +
            "import std.util.Comparator;\n" +
            "public class Desc implements Comparator {\n" +
            "  public int compare(Object a, Object b) {\n" +
            "    int x = ((Integer) a).intValue();\n" +
            "    int y = ((Integer) b).intValue();\n" +
            "    return x < y ? 1 : (x > y ? -1 : 0);\n" +
            "  }\n" +
            "}\n" +
            "public static void main() {\n" +
            "  int[] nums = new int[3]; nums[0] = 3; nums[1] = 1; nums[2] = 2;\n" +
            "  int sum = 0;\n" +
            "  for (int n : nums) sum = sum + n;\n" +
            "  print(sum);\n" +
            "  ArrayList list = new ArrayList();\n" +
            "  list.add(\"a\"); list.add(\"b\"); list.add(\"c\");\n" +
            "  String acc = \"\";\n" +
            "  for (String s : list) acc = acc + s;\n" +
            "  print(acc);\n" +
            "  HashSet set = new HashSet();\n" +
            "  set.add(\"z\"); set.add(\"y\");\n" +
            "  int setCount = 0;\n" +
            "  for (String s : set) setCount = setCount + 1;\n" +
            "  print(setCount);\n" +
            "  LinkedList ll = new LinkedList();\n" +
            "  ll.addFirst(\"x\"); ll.addLast(\"y\");\n" +
            "  String lls = \"\";\n" +
            "  for (String s : ll) lls = lls + s;\n" +
            "  print(lls);\n" +
            "  ArrayDeque dq = new ArrayDeque();\n" +
            "  dq.addLast(1); dq.addFirst(2);\n" +
            "  print(dq.poll());\n" +
            "  print(dq.peek());\n" +
            "  TreeSet ts = new TreeSet(new Desc());\n" +
            "  ts.add(5); ts.add(2); ts.add(9);\n" +
            "  String tss = \"\";\n" +
            "  for (Object v : ts) tss = tss + v;\n" +
            "  print(tss);\n" +
            "  LinkedHashMap lm = new LinkedHashMap();\n" +
            "  lm.put(\"k1\", 10); lm.put(\"k2\", 20);\n" +
            "  String lms = \"\";\n" +
            "  for (Object k : lm) lms = lms + k;\n" +
            "  print(lms);\n" +
            "  TreeMap tm = new TreeMap();\n" +
            "  tm.put(\"b\", 2); tm.put(\"a\", 1); tm.put(\"c\", 3);\n" +
            "  print(tm.firstKey());\n" +
            "  print(tm.lastKey());\n" +
            "  String tms = \"\";\n" +
            "  for (Object k : tm) tms = tms + k;\n" +
            "  print(tms);\n" +
            "  ArrayList ints = new ArrayList();\n" +
            "  ints.add(3); ints.add(1); ints.add(2);\n" +
            "  Collections.sort(ints);\n" +
            "  String is = \"\";\n" +
            "  for (Object v : ints) is = is + v;\n" +
            "  print(is);\n" +
            "  Collections.reverse(ints);\n" +
            "  String rs = \"\";\n" +
            "  for (Object v : ints) rs = rs + v;\n" +
            "  print(rs);\n" +
            "  print(Collections.max(ints, null));\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList(
            "6", "abc", "2", "xy", "2", "1", "952", "k1k2", "a", "c", "abc", "123", "321", "3");

    @Test
    void iterableForEachAndCollectionsWorkInBothModes() throws Exception {
        ZbcLibrary lib = ZbcLibrary.loadPath(Paths.get("build/stdlib/lib"));
        NativeRegistry natives = NativeRegistry.standard();
        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(interpreted::add);
        engine.loadLibrary(lib);
        engine.loadSource(SOURCE);
        engine.runMain();

        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program, lib.signatures(), natives);
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(
                Compiler.compile(program, natives, lib.signatures())));
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add, null, null, natives, lib.classes(), new StaticStore())
                .runMain(Collections.emptyList());

        assertEquals(EXPECTED, interpreted);
        assertEquals(interpreted, compiled);
    }

    @Test
    void forEachRequiresArrayOrIterable() {
        String bad =
                "public class Plain { public int x; }\n" +
                "public static void main() { Plain p = new Plain(); for (int x : p) {} }\n";
        assertThrows(RuntimeException.class, () -> Sema.check(Parser.parse(bad)));
    }
}
