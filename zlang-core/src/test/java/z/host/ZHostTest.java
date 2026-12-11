package z.host;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
