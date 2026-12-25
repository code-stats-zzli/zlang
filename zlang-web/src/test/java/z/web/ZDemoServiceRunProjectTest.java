package z.web;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Web 运行项目测试：独立 JVM 一次性运行，常驻服务才保留进程句柄供停止。 */
class ZDemoServiceRunProjectTest {
    @SuppressWarnings("unchecked")
    @Test
    void runWorkspaceFileExecutesRealMainOnceAndExits() {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            Map<String, Object> once = service.runWorkspaceFile(sessionId, "examples/v2/directory-demo/main.z");
            assertEquals("examples/v2/directory-demo/main.z", once.get("path"));
            assertEquals("examples/v2/directory-demo/main.z", once.get("entry"));
            assertEquals("ScoreBoard", once.get("mainClass"));
            assertEquals(Boolean.TRUE, once.get("ran"));
            Map<String, Object> result = (Map<String, Object>) once.get("result");
            List<String> output = (List<String>) result.get("output");
            assertTrue(output.contains("15") && output.contains("30"), "真实 main 应产生两行输出: " + output);

            Map<String, Object> process = (Map<String, Object>) once.get("process");
            assertEquals("once", process.get("mode"), "一次性程序应标记为 once");
            assertEquals(Boolean.FALSE, process.get("running"), "线程结束后进程应自然退出");
            assertEquals(0, ((Number) process.get("exitCode")).intValue());

            Map<String, Object> status = service.status(sessionId);
            assertFalse(status.containsKey("liveLoop"), "运行态快照不应再包含循环状态");
            assertTrue(((List<?>) status.get("processes")).isEmpty(), "一次性运行不应残留进程");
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
            assertFalse(classes.stream().anyMatch(c -> "PlainSensor".equals(c.get("name"))),
                    "独立进程运行不应污染会话类面板: " + classes);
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
            assertTrue(((List<?>) result.get("output")).contains("2026"), "应运行编辑器中的最新内容");
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void liveGraphExampleRunsInIndependentProcessWithoutPollutingSession() {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            Map<String, Object> once = service.runWorkspaceFile(sessionId, "demos/live-graph/main.z");
            assertEquals("Sensor", once.get("mainClass"), "复杂示例的主类应是真实 new 出的 Sensor");
            assertEquals(Boolean.TRUE, once.get("ran"));
            Map<String, Object> process = (Map<String, Object>) once.get("process");
            assertEquals(Boolean.FALSE, process.get("running"));
            assertEquals(0, ((Number) process.get("exitCode")).intValue());

            Map<String, Object> status = service.status(sessionId);
            Map<String, Object> sql = (Map<String, Object>) status.get("sqlEngine");
            assertEquals(0, ((Number) sql.get("objectCount")).intValue(),
                    "运行态对象属于独立进程，不应常驻在会话里");
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void repeatedOneShotRunsLeaveNoProcess() {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            for (int i = 0; i < 3; i++) {
                Map<String, Object> out = service.runWorkspaceFile(sessionId, "examples/v2/directory-demo/main.z");
                assertEquals(Boolean.FALSE, ((Map<String, Object>) out.get("process")).get("running"));
                assertTrue(service.activeProcesses().isEmpty(), "每次运行结束都不应残留进程");
            }
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void residentServiceIsTrackedAndStoppable() throws Exception {
        String previous = System.getProperty("zlang.run.exitWaitMs");
        System.setProperty("zlang.run.exitWaitMs", "500");
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            String serviceSource = "import std.concurrent.Thread;\n"
                    + "public static void main() {\n"
                    + "    print(\"service up\");\n"
                    + "    Thread.sleep(30000);\n"
                    + "}\n";
            Map<String, Object> out = service.runEditorSource(
                    sessionId, "examples/v2/directory-demo/main.z", serviceSource);
            Map<String, Object> proc = (Map<String, Object>) out.get("process");
            assertEquals("service", proc.get("mode"), "常驻服务应进入 service 模式");
            assertEquals(Boolean.TRUE, proc.get("running"));
            assertEquals(1, service.activeProcesses().size());
            assertNotNull(proc.get("pid"), "存活进程应返回进程 ID");

            // 向存活进程发送交互式命令，输出应与主程序共享 stdout
            Map<String, Object> sent = service.sendCommand(String.valueOf(proc.get("id")), "print(777);");
            assertEquals(Boolean.TRUE, sent.get("sent"));
            boolean echoed = false;
            for (int i = 0; i < 30; i++) {
                Map<String, Object> live = service.activeProcesses().get(0);
                if (((List<?>) live.get("output")).contains("[REPL] 777")) { echoed = true; break; }
                Thread.sleep(100);
            }
            assertTrue(echoed, "交互式命令应在存活进程内执行并回显: " + service.activeProcesses());

            Map<String, Object> stopped = service.stopProcess(String.valueOf(proc.get("id")));
            assertEquals(Boolean.FALSE, stopped.get("running"));
            assertTrue(service.activeProcesses().isEmpty(), "停止后应从进程表移除");
        } finally {
            service.destroy();
            if (previous == null) System.clearProperty("zlang.run.exitWaitMs");
            else System.setProperty("zlang.run.exitWaitMs", previous);
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void pureInteractiveProcessKeepsGlobalsUntilStopped() throws Exception {
        ZDemoService service = new ZDemoService();
        String sessionId = service.newSession();
        try {
            Map<String, Object> proc = service.startInteractiveSession(sessionId);
            assertEquals("interactive", proc.get("mode"));
            assertEquals(Boolean.TRUE, proc.get("running"));
            assertNotNull(proc.get("pid"));
            String id = String.valueOf(proc.get("id"));

            service.sendCommand(id, "int x = 10;");
            service.sendCommand(id, "x + 2;");
            boolean echoed = false;
            for (int i = 0; i < 30; i++) {
                Map<String, Object> live = service.activeProcesses().get(0);
                if (((List<?>) live.get("output")).contains("[REPL] 12")) { echoed = true; break; }
                Thread.sleep(100);
            }
            assertTrue(echoed, "纯交互进程应跨命令保留全局变量: " + service.activeProcesses());

            Map<String, Object> stopped = service.stopProcess(id);
            assertEquals(Boolean.FALSE, stopped.get("running"));
            assertTrue(service.activeProcesses().isEmpty());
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
