package z.host;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 宿主门面测试：SQL 建的类对源码可见，RUN 与运行态快照可用。 */
class ZHostTest {
    @TempDir
    Path tempDir;

    @Test
    void sqlClassesAreVisibleToSourceEngine() throws Exception {
        ZHost host = new ZHost(tempDir.resolve("zrun"));
        List<Map<String, Object>> results = host.sql(
                "CREATE OR REPLACE CLASS Acc (total int DEFAULT 0); "
                + "INSERT INTO Acc (total) VALUES (5); "
                + "ALTER CLASS Acc ADD METHOD bump AS $$public int bump(int x) { "
                + "this.total = this.total + x; return this.total; }$$; "
                + "RUN CLASS Acc CALL bump(3); "
                + "RUN SOURCE $$fn main() { print(99); }$$;");
        for (int i = 0; i < results.size(); i++) {
            Map<String, Object> result = results.get(i);
            assertTrue(Boolean.TRUE.equals(result.get("ok")), i + ": " + result);
        }
        assertTrue(String.valueOf(results.get(3).get("message")).contains("成功 1"));
        assertTrue(String.valueOf(results.get(4).get("rows")).contains("99"), String.valueOf(results.get(4)));

        // catalogSourcePrefix：SQL 里的 Acc 被渲染成 Z 源码，用户源码可直接 new Acc(...)。
        Map<String, Object> executed = host.execute(
                "fn main() { var a: Acc = new Acc(2); print(a.bump(4)); }");
        assertEquals("OK", executed.get("return") == null ? "OK" : executed.get("return"));
        assertTrue(String.valueOf(executed.get("output")).contains("6"), String.valueOf(executed));

        Map<String, Object> snapshot = host.runtimeSnapshot();
        @SuppressWarnings("unchecked")
        Map<String, Object> sql = (Map<String, Object>) snapshot.get("sqlEngine");
        assertEquals(1, sql.get("classCount"));
        assertEquals(1, sql.get("objectCount"));
    }

    @Test
    void directoryRunAndRuntimeSnapshotExposeLiveState() throws Exception {
        Path src = tempDir.resolve("java-src");
        Files.createDirectories(src);
        Files.write(src.resolve("lib.z"),
                "public static int twice(int x) { return x * 2; }\n".getBytes(StandardCharsets.UTF_8));
        Files.write(src.resolve("main.z"),
                "public static void main() { print(twice(21)); }\n".getBytes(StandardCharsets.UTF_8));

        ZHost host = new ZHost(tempDir.resolve("zrun-dir"));
        Map<String, Object> result = host.executeDirectory(src);
        @SuppressWarnings("unchecked")
        Map<String, Object> executed = (Map<String, Object>) result.get("result");
        assertTrue(String.valueOf(executed.get("output")).contains("42"), String.valueOf(result));
        host.checkpoint();

        Map<String, Object> snapshot = host.runtimeSnapshot();
        @SuppressWarnings("unchecked")
        Map<String, Object> source = (Map<String, Object>) snapshot.get("sourceEngine");
        assertTrue(String.valueOf(source.get("sourceFiles")).contains("main.z"), String.valueOf(source));
        assertTrue(String.valueOf(source.get("functionNames")).contains("twice"), String.valueOf(source));
        assertEquals("OK", source.get("lastRun"));

        @SuppressWarnings("unchecked")
        Map<String, Object> directories = (Map<String, Object>) snapshot.get("directories");
        @SuppressWarnings("unchecked")
        Map<String, Object> sourceDir = (Map<String, Object>) directories.get("source");
        assertTrue(String.valueOf(sourceDir.get("children")).contains("lib.z"), String.valueOf(sourceDir));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> executions = (List<Map<String, Object>>) snapshot.get("executions");
        assertTrue(executions.stream().anyMatch(e -> "source".equals(e.get("kind"))), String.valueOf(executions));
    }

    @Test
    void builtinExamplesUseJavaSyntax() {
        ZHost host = new ZHost(tempDir.resolve("zrun-java-examples"));
        for (Map<String, Object> example : host.examples()) {
            String content = String.valueOf(example.get("content"));
            assertTrue(!content.contains("fn main"), "内置示例不应使用 v1 main: " + example.get("id"));
            assertTrue(!content.contains("var "), "内置示例不应使用 v1 var: " + example.get("id"));
        }
        Map<String, Object> executed = host.resetSource();
        assertTrue(String.valueOf(executed.get("output")).contains("11"), String.valueOf(executed));
    }
}
