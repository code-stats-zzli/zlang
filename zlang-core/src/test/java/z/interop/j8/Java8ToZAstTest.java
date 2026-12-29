package z.interop.j8;

import org.junit.jupiter.api.Test;
import z.db.data.engine.SqlResult;
import z.embed.ZEmbed;
import z.engine.ZEngine;
import z.runtime.ZObject;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TSL-J8 P2：Java 8 字节码 → Z AST → Z 指令执行 + 事务实时改类与回滚。 */
public class Java8ToZAstTest {
    private static java.nio.file.Path demoJar() {
        String examples = System.getProperty("examplesDir");
        java.nio.file.Path p = examples == null ? Paths.get("examples") : Paths.get(examples);
        java.nio.file.Path jar = p.resolve("j8/j8-demo.jar");
        if (java.nio.file.Files.isRegularFile(jar)) return jar;
        return Paths.get("../examples/j8/j8-demo.jar");
    }

    @Test
    public void decodesJarWithNoUnsupportedFeatures() throws Exception {
        Java8ToZAst.Result result = Java8ToZAst.fromJar(demoJar());
        assertEquals("J8Demo", result.mainClass);
        assertEquals(1, result.program.classes.size());
        assertTrue(result.diagnostics.isEmpty(), "诊断: " + result.diagnostics);
        assertTrue(result.unsupported.isEmpty(), "不支持: " + result.unsupported);
    }

    @Test
    public void runsJava8JarByZInstructions() throws Exception {
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withStandardLibrary(out::add);
        engine.loadJar(demoJar());
        engine.runMain();
        assertEquals("J8:15", String.join("\n", out).trim());
    }

    @Test
    public void runsPreJava8JarByZInstructions() throws Exception {
        java.nio.file.Path jar = demoJar().getParent().resolve("j7-demo.jar");
        if (!java.nio.file.Files.isRegularFile(jar)) return;
        Java8ToZAst.Result result = Java8ToZAst.fromJar(jar);
        assertTrue(result.diagnostics.isEmpty(), "诊断: " + result.diagnostics);
        assertTrue(result.unsupported.isEmpty(), "不支持: " + result.unsupported);
        result.requireCompatible();

        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withStandardLibrary(out::add);
        engine.loadJar(jar);
        engine.runMain();
        assertEquals("J8:15", String.join("\n", out).trim());
    }

    @Test
    public void coversTryCatchArrayAndExternDowngrade() throws Exception {
        java.nio.file.Path jar = demoJar().getParent().resolve("j8-coverage.jar");
        Java8ToZAst.Result result = Java8ToZAst.fromJar(jar);
        assertTrue(result.diagnostics.isEmpty(), "诊断: " + result.diagnostics);
        assertTrue(result.unsupported.isEmpty(), "不支持: " + result.unsupported);
        assertEquals(1, result.externDowngrades.size());
        assertEquals(Boolean.FALSE, result.coverage().get("transactionSafe"));

        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withStandardLibrary(out::add);
        engine.loadJar(jar);
        engine.runMain();
        assertEquals("abs:7,catch:-1,sum:6", String.join("\n", out).trim());
    }

    @Test
    public void importsJarBytesRepeatedlyWithoutDuplicateMain() throws Exception {
        byte[] bytes = java.nio.file.Files.readAllBytes(demoJar());
        List<String> out = new ArrayList<>();
        try (ZEmbed embed = ZEmbed.inMemory(out::add)) {
            embed.loadJarBytes(bytes);
            embed.loadJarBytes(bytes);
            embed.invoke("main");
            assertEquals("J8:15", String.join("\n", out).trim());
        }
    }

    @Test
    public void reclassifiesImportedClassInsideTransactionAndRollsBack() throws Exception {
        List<String> out = new ArrayList<>();
        try (ZEmbed embed = ZEmbed.inMemory(out::add)) {
            embed.loadJar(demoJar());
            ZObject obj = embed.newObject("J8Demo", 3);
            long oid = embed.oid(obj);
            assertEquals(15, embed.call(obj, "sumTo", 6));

            String changed = "public class J8Demo {\n"
                    + "  private int base;\n"
                    + "  public J8Demo(int base) { this.base = base; }\n"
                    + "  public int sumTo(int n) { return 999 + this.base; }\n"
                    + "  public static String describe(int n) {\n"
                    + "    J8Demo d = new J8Demo(3);\n"
                    + "    return \"J8\" + \":\" + d.sumTo(n);\n"
                    + "  }\n"
                    + "}\n";
            for (SqlResult r : embed.sql("BEGIN;")) assertTrue(r.ok(), r.error);
            for (SqlResult r : embed.sql("CREATE OR REPLACE CLASS J8Demo FROM SOURCE $$"
                    + changed + "$$;")) assertTrue(r.ok(), r.error);
            assertEquals(1002, embed.call(obj, "sumTo", 6));
            assertEquals(oid, embed.oid(obj));

            for (SqlResult r : embed.sql("ROLLBACK;")) assertTrue(r.ok(), r.error);
            assertEquals(15, embed.call(obj, "sumTo", 6));
            assertEquals(oid, embed.oid(obj));
        }
    }

    @Test
    public void rejectsIncompatibleJarWithoutAffectingLoadedRuntime() throws Exception {
        java.nio.file.Path bad = demoJar().getParent().resolve("j8-incompatible.jar");
        Java8ToZAst.Result result = Java8ToZAst.fromJar(bad);
        assertTrue(result.unsupported.size() >= 2, "不兼容 jar 应给出具体不支持项: " + result.unsupported);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, result::requireCompatible);
        assertTrue(ex.getMessage().contains("导入失败"));
        assertTrue(ex.getMessage().contains("major=55"));
        assertTrue(ex.getMessage().contains("opcode=186"));

        try (ZEmbed embed = ZEmbed.inMemory()) {
            embed.loadJar(demoJar());
            assertThrows(IllegalArgumentException.class, () -> embed.loadJar(bad));
            assertEquals("J8:15", String.valueOf(embed.callStatic("J8Demo", "describe", 6)));
        }
    }
}
