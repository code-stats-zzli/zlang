package z.web;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Web 运行实例测试：循环执行可停止，且运行期间仍可执行 SQL 改类。 */
class ZDemoServiceLiveLoopTest {
    @SuppressWarnings("unchecked")
    @Test
    void liveLoopTicksWhileSqlCanModifyClasses() throws Exception {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            Map<String, Object> started = service.startLiveLoop(sessionId, 20, 5, 0);
            assertTrue(Boolean.TRUE.equals(started.get("running")), String.valueOf(started));
            assertEquals("TickCounter", started.get("className"));

            List<Map<String, Object>> changed = service.sql(sessionId,
                    "CREATE OR REPLACE CLASS LiveNote (n int DEFAULT 0); "
                    + "INSERT INTO LiveNote (n) VALUES (9);");
            assertTrue(changed.stream().allMatch(r -> Boolean.TRUE.equals(r.get("ok"))),
                    String.valueOf(changed));

            Map<String, Object> loop = waitForCycles(service, sessionId, 3);
            assertEquals(true, loop.get("running"));
            assertTrue(((Number) loop.get("cycles")).intValue() >= 3);

            Map<String, Object> status = service.status(sessionId);
            Map<String, Object> sql = (Map<String, Object>) status.get("sqlEngine");
            List<Map<String, Object>> classes = (List<Map<String, Object>>) sql.get("classes");
            assertTrue(classes.stream().anyMatch(c -> "LiveNote".equals(c.get("name"))),
                    String.valueOf(classes));
            List<Map<String, Object>> logs = (List<Map<String, Object>>) status.get("logs");
            assertTrue(logs.stream().anyMatch(l -> "loop".equals(l.get("kind"))),
                    String.valueOf(logs));

            Map<String, Object> stopped = service.stopLiveLoop(sessionId);
            assertFalse(Boolean.TRUE.equals(stopped.get("running")), String.valueOf(stopped));
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void exampleDirectoryRunsOnceAndAsLoopBody() throws Exception {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            List<Map<String, Object>> dirs = service.directories();
            Map<String, Object> target = dirs.get(0);
            assertEquals("v2-directory", target.get("id"));
            assertNotNull(target.get("mainClass"), "示例目录应带运行主类");

            Map<String, Object> once = service.runDirectory(sessionId, "v2-directory");
            assertEquals("v2-directory", once.get("id"));
            assertNotNull(once.get("result"), "单次运行应返回真实执行结果");

            Map<String, Object> started = service.startExampleLoop(sessionId, "v2-directory", 20L, 2);
            assertEquals("example", started.get("mode"));
            assertEquals("v2-directory", started.get("dirId"));
            assertNotNull(started.get("target"), "循环快照应显示示例主类");

            Map<String, Object> loop = waitForCycles(service, sessionId, 2);
            assertEquals("example", loop.get("mode"));
            assertTrue(((Number) loop.get("cycles")).intValue() >= 2, String.valueOf(loop));
            service.stopLiveLoop(sessionId);
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void workspaceSourceRunsOnceAndAsLoopBody() throws Exception {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            Map<String, Object> once = service.runWorkspaceFile(sessionId, "examples/v2/directory-demo/main.z");
            assertEquals("examples/v2/directory-demo/main.z", once.get("path"));
            assertEquals("examples/v2/directory-demo/main.z", once.get("entry"));
            assertEquals("ScoreBoard", once.get("mainClass"));
            Map<String, Object> result = (Map<String, Object>) once.get("result");
            assertEquals(2, ((List<?>) result.get("output")).size(), "真实 main 应产生两行输出");

            Map<String, Object> started = service.startWorkspaceLoop(
                    sessionId, "demos/dynamic-render/main.z", 20L, 2);
            assertEquals("workspace", started.get("mode"));
            assertEquals("demos/dynamic-render/main.z", started.get("path"));
            assertEquals("Counter", started.get("mainClass"));

            Map<String, Object> loop = waitForCycles(service, sessionId, 2);
            assertEquals("workspace", loop.get("mode"));
            assertTrue(((Number) loop.get("cycles")).intValue() >= 2, String.valueOf(loop));
            service.stopLiveLoop(sessionId);
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void liveGraphExamplePublishesRealObjectsWhileLooping() throws Exception {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            Map<String, Object> started = service.startWorkspaceLoop(
                    sessionId, "demos/live-graph/main.z", 20L, 2);
            assertEquals("workspace", started.get("mode"));
            assertEquals("Sensor", started.get("mainClass"), "复杂示例的主类应是真实 new 出的 Sensor");

            Map<String, Object> loop = waitForCycles(service, sessionId, 2);
            assertTrue(((Number) loop.get("cycles")).intValue() >= 2, String.valueOf(loop));

            Map<String, Object> status = service.status(sessionId);
            Map<String, Object> sql = (Map<String, Object>) status.get("sqlEngine");
            assertTrue(((Number) sql.get("objectCount")).intValue() >= 6,
                    "两轮循环应至少产生 6 个真实堆对象: " + sql.get("objectCount"));
            List<Map<String, Object>> classes = (List<Map<String, Object>>) sql.get("classes");
            assertTrue(classes.stream().anyMatch(c -> "Sensor".equals(c.get("name"))), String.valueOf(classes));
            assertTrue(classes.stream().anyMatch(c -> "Reading".equals(c.get("name"))), String.valueOf(classes));
            assertTrue(classes.stream().anyMatch(c -> "Dashboard".equals(c.get("name"))), String.valueOf(classes));

            Map<String, Object> graph = service.graph(sessionId);
            assertTrue(((Number) graph.get("objectCount")).intValue() >= 6, String.valueOf(graph));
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
    void liveGraphExampleCapsEachClassAtHundredViaSourceCount() throws Exception {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            // 反复运行真实 main：示例用 count(类名) 判断，数据平面每类都封顶 100。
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

    private Map<String, Object> waitForCycles(ZDemoService service, String sessionId, int min) throws Exception {
        long deadline = System.currentTimeMillis() + 5000;
        Map<String, Object> loop = service.liveLoopSnapshot(sessionId);
        while (((Number) loop.get("cycles")).intValue() < min
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
            loop = service.liveLoopSnapshot(sessionId);
        }
        return loop;
    }
}
