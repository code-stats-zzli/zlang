package z.web;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Web 运行项目测试：一次运行真实 main，编辑器源码即时生效，无 main 时仅加载类结束。 */
class ZDemoServiceRunProjectTest {
    @SuppressWarnings("unchecked")
    @Test
    void runWorkspaceFileExecutesRealMainOnce() {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            Map<String, Object> once = service.runWorkspaceFile(sessionId, "examples/v2/directory-demo/main.z");
            assertEquals("examples/v2/directory-demo/main.z", once.get("path"));
            assertEquals("examples/v2/directory-demo/main.z", once.get("entry"));
            assertEquals("ScoreBoard", once.get("mainClass"));
            assertEquals(Boolean.TRUE, once.get("ran"));
            Map<String, Object> result = (Map<String, Object>) once.get("result");
            assertEquals(2, ((List<?>) result.get("output")).size(), "真实 main 应产生两行输出");

            Map<String, Object> status = service.status(sessionId);
            assertFalse(status.containsKey("liveLoop"), "运行态快照不应再包含循环状态");
            assertTrue(((List<Map<String, Object>>) status.get("logs")).stream()
                    .anyMatch(l -> "run".equals(l.get("kind"))), "运行日志应记录单次运行");
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void runSourceWithoutMainOnlyLoadsClassesAndFinishes() {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            String classOnly = "public class PlainSensor {\n"
                    + "    private int seed;\n"
                    + "    public PlainSensor(int seed) { this.seed = seed; }\n"
                    + "}\n";
            Map<String, Object> out = service.runEditorSource(
                    sessionId, "demos/live-graph/sensor.z", classOnly);
            assertEquals(Boolean.FALSE, out.get("ran"), "无 main 的源码不应执行入口");
            assertNull(out.get("mainClass"));
            Map<String, Object> result = (Map<String, Object>) out.get("result");
            assertEquals(Boolean.TRUE, result.get("skipped"));
            assertTrue(((List<?>) result.get("output")).isEmpty());

            Map<String, Object> status = service.status(sessionId);
            Map<String, Object> sql = (Map<String, Object>) status.get("sqlEngine");
            List<Map<String, Object>> classes = (List<Map<String, Object>>) sql.get("classes");
            assertTrue(classes.stream().anyMatch(c -> "PlainSensor".equals(c.get("name"))),
                    "无 main 时仍应加载类定义: " + classes);
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void runEditorSourceUsesEditedContent() {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            String edited = "public static void main() {\n    print(2026);\n}\n";
            Map<String, Object> out = service.runEditorSource(
                    sessionId, "examples/v2/directory-demo/main.z", edited);
            assertEquals(Boolean.TRUE, out.get("ran"));
            Map<String, Object> result = (Map<String, Object>) out.get("result");
            assertEquals(List.of("2026"), result.get("output"), "应运行编辑器中的最新内容");
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void liveGraphExamplePublishesRealObjectsAndReferences() {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            Map<String, Object> once = service.runWorkspaceFile(sessionId, "demos/live-graph/main.z");
            assertEquals("Sensor", once.get("mainClass"), "复杂示例的主类应是真实 new 出的 Sensor");
            assertEquals(Boolean.TRUE, once.get("ran"));

            Map<String, Object> status = service.status(sessionId);
            Map<String, Object> sql = (Map<String, Object>) status.get("sqlEngine");
            assertTrue(((Number) sql.get("objectCount")).intValue() >= 3,
                    "一次运行应产生 3 个真实堆对象: " + sql.get("objectCount"));
            List<Map<String, Object>> classes = (List<Map<String, Object>>) sql.get("classes");
            for (String name : new String[] {"Sensor", "Reading", "Dashboard"}) {
                assertTrue(classes.stream().anyMatch(c -> name.equals(c.get("name"))),
                        "应注册类 " + name + ": " + classes);
            }

            Map<String, Object> graph = service.graph(sessionId);
            assertTrue(((Number) graph.get("objectCount")).intValue() >= 3, String.valueOf(graph));
            List<Map<String, Object>> edges = (List<Map<String, Object>>) graph.get("edges");
            assertTrue(edges.stream().anyMatch(e -> "type".equals(e.get("kind"))
                    && "class:Reading".equals(e.get("from"))
                    && "class:Sensor".equals(e.get("to"))), "Reading 应引用 Sensor: " + edges);
            assertTrue(edges.stream().anyMatch(e -> "heap".equals(e.get("kind"))
                    && "last".equals(e.get("label"))), "Dashboard 应引用 Reading 实例: " + edges);
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void repeatedRunsCapEachClassAtHundredViaSourceCount() {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            for (int i = 0; i < 130; i++) {
                service.runWorkspaceFile(sessionId, "demos/live-graph/main.z");
            }
            Map<String, Object> status = service.status(sessionId);
            Map<String, Object> sql = (Map<String, Object>) status.get("sqlEngine");
            List<Map<String, Object>> classes = (List<Map<String, Object>>) sql.get("classes");
            for (Map<String, Object> c : classes) {
                String name = String.valueOf(c.get("name"));
                if ("Sensor".equals(name) || "Reading".equals(name) || "Dashboard".equals(name)) {
                    assertEquals(100, ((Number) c.get("instances")).intValue(),
                            name + " 应由示例代码在 100 个实例时停止创建: " + c);
                }
            }
            assertEquals(300, ((Number) sql.get("objectCount")).intValue(),
                    "三个类各封顶 100 个实例: " + sql.get("objectCount"));
        } finally {
            service.destroy();
        }
    }

    @Test
    void exampleDirectoryRunsOnceAndReturnsResult() throws Exception {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            List<Map<String, Object>> dirs = service.directories();
            Map<String, Object> target = dirs.get(0);
            assertEquals("v2-directory", target.get("id"));
            assertNotNull(target.get("mainClass"), "示例目录应带运行主类");

            Map<String, Object> once = service.runDirectory(sessionId, "v2-directory");
            assertEquals("v2-directory", once.get("id"));
            assertNotNull(once.get("result"), "运行应返回真实执行结果");
        } finally {
            service.destroy();
        }
    }
}
