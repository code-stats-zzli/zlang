package z.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.engine.ZTestRunner;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Z 源码级测试 runner：test 前缀函数与 AssertionError 失败约定。 */
class ZTestRunnerTest {

    @Test
    void runsAllTestFunctions() {
        String source =
                "public static void testOne() { if (1 + 1 != 2) throw new AssertionError(\"one\"); }\n" +
                "public static void testTwo() { if (!true) throw new AssertionError(\"two\"); }\n" +
                "public static void helper() {}\n";
        List<String> out = new ArrayList<>();
        ZTestRunner.Result result = ZTestRunner.runSource(source, out::add);
        assertTrue(result.ok());
        assertEquals(2, result.passed);
        assertEquals(0, result.failed);
        assertTrue(out.contains("PASS testOne"));
        assertTrue(out.contains("PASS testTwo"));
    }

    @Test
    void reportsAssertionFailures() {
        String source =
                "public static void testOk() {}\n" +
                "public static void testBad() { throw new AssertionError(\"boom\"); }\n";
        List<String> out = new ArrayList<>();
        ZTestRunner.Result result = ZTestRunner.runSource(source, out::add);
        assertFalse(result.ok());
        assertEquals(1, result.passed);
        assertEquals(1, result.failed);
        assertEquals(1, result.failures.size());
        assertTrue(result.failures.get(0).contains("boom"));
    }

    @Test
    void runsDirectoryOfTestSources(@TempDir Path temp) throws IOException {
        Files.write(temp.resolve("a.z"), ("public static void testA() {}\n")
                .getBytes(StandardCharsets.UTF_8));
        Files.write(temp.resolve("b.z"), ("public static void testB() { if (false) throw new AssertionError(\"b\"); }\n")
                .getBytes(StandardCharsets.UTF_8));
        List<String> out = new ArrayList<>();
        ZTestRunner.Result result = ZTestRunner.runDirectory(temp, z.compiler.ZbcLibrary.empty(), out::add);
        assertTrue(result.ok());
        assertEquals(2, result.passed);
        assertTrue(out.contains("PASS testA"));
        assertTrue(out.contains("PASS testB"));
    }
}
