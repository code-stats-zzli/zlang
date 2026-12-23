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

/** M4：System 门面、异常谱系、包装类别名与 JSON/二进制对象序列化的双模式一致性。 */
class SystemAndSerializationTest {

    private static final String SOURCE =
            "import std.lang.System;\n" +
            "import std.lang.Integer;\n" +
            "import std.lang.Long;\n" +
            "import std.lang.ArrayIndexOutOfBoundsException;\n" +
            "import std.lang.ClassNotFoundException;\n" +
            "import std.lang.OutOfMemoryError;\n" +
            "import std.lang.RuntimeException;\n" +
            "import std.json.ObjectJson;\n" +
            "import std.io.ObjectSerializer;\n" +
            "public class Payload {\n" +
            "  public int id;\n" +
            "  public String label;\n" +
            "  public boolean active;\n" +
            "  public double score;\n" +
            "  public int[] nums;\n" +
            "  public Payload() { this.id = 0; this.label = \"\"; this.active = false; this.score = 0.0; this.nums = new int[0]; }\n" +
            "  public Payload(int id, String label, boolean active, double score, int[] nums) {\n" +
            "    this.id = id; this.label = label; this.active = active; this.score = score; this.nums = nums;\n" +
            "  }\n" +
            "}\n" +
            "public static void main() {\n" +
            "  System.setProperty(\"z.mode\", \"m4\");\n" +
            "  System.out.println(System.getProperty(\"z.mode\"));\n" +
            "  int[] src = new int[]{1, 2, 3};\n" +
            "  int[] dst = new int[3];\n" +
            "  System.arraycopy(src, 0, dst, 1, 2);\n" +
            "  System.out.println(dst[0] + \",\" + dst[1] + \",\" + dst[2]);\n" +
            "  print(Integer.parseInt(\"42\") + Long.compare(3L, 5L));\n" +
            "  print(new ArrayIndexOutOfBoundsException(\"x\") instanceof IndexOutOfBoundsException);\n" +
            "  print(new ClassNotFoundException(\"x\") instanceof ReflectiveOperationException);\n" +
            "  print(new OutOfMemoryError(\"x\") instanceof VirtualMachineError);\n" +
            "  int[] nums = new int[]{7, 8};\n" +
            "  Payload p = new Payload(11, \"中文\", true, 2.5, nums);\n" +
            "  String json = ObjectJson.toJson(p);\n" +
            "  Payload byJson = (Payload) ObjectJson.fromJson(json);\n" +
            "  print(byJson.id + \":\" + byJson.label + \":\" + byJson.active + \":\" + byJson.score + \":\" + byJson.nums[1]);\n" +
            "  byte[] bytes = ObjectSerializer.toBytes(p);\n" +
            "  Payload byBytes = (Payload) ObjectSerializer.fromBytes(bytes);\n" +
            "  print(byBytes.id + \":\" + byBytes.label + \":\" + byBytes.active + \":\" + byBytes.score + \":\" + byBytes.nums[0]);\n" +
            "  boolean caught = false;\n" +
            "  try { System.exit(1); } catch (RuntimeException e) { caught = true; }\n" +
            "  print(caught);\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList(
            "m4", "0,1,2", "41", "true", "true", "true",
            "11:中文:true:2.5:8", "11:中文:true:2.5:7", "true");

    @Test
    void systemAndSerializationAreConsistentAcrossModes() throws Exception {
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
        List<Ast.ClassDecl> sigs = new ArrayList<>(program.classes);
        sigs.addAll(lib.signatures());
        natives.setTypeFields(NativeRegistry.typeFieldsOf(sigs));
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add, null, null, natives, lib.classes(), new StaticStore())
                .runMain(Collections.emptyList());

        assertEquals(EXPECTED, interpreted);
        assertEquals(interpreted, compiled);
    }

    @Test
    void deserializationRejectsUnknownClass() throws Exception {
        ZbcLibrary lib = ZbcLibrary.loadPath(Paths.get("build/stdlib/lib"));
        String bad = "import std.json.ObjectJson;\n" +
                "public static void main() { ObjectJson.fromJson(\"{\\\"t\\\":\\\"java.lang.Runtime\\\",\\\"v\\\":{}}\"); }\n";
        ZEngine engine = ZEngine.withOutput(s -> {});
        engine.loadLibrary(lib);
        engine.loadSource(bad);
        assertThrows(RuntimeException.class, engine::runMain);
    }
}
