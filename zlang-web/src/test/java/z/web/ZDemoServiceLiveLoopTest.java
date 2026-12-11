package z.web;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
