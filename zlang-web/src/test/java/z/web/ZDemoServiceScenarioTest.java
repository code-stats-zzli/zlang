package z.web;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Web 控制台 6 组多步交互剧本的真实会话回归（与 sql-doc-tab.js 的 SHELL_SCENARIOS 对齐）。 */
class ZDemoServiceScenarioTest {

    @Test
    void zVariablesAndExpressions() {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            List<Map<String, Object>> steps = run(service, session, new String[] {
                    "int x = 10;", "x", "x = x + 5;", "x;", "x * 2;"
            });
            assertTrue(output(steps.get(1)).contains("10"), String.valueOf(steps.get(1)));
            assertTrue(output(steps.get(3)).contains("15"), String.valueOf(steps.get(3)));
            assertTrue(output(steps.get(4)).contains("30"), String.valueOf(steps.get(4)));
        } finally {
            service.destroy();
        }
    }

    @Test
    void sqlClassAndZObject() {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            List<Map<String, Object>> steps = run(service, session, new String[] {
                    "CREATE OR REPLACE CLASS ScCounter (value int DEFAULT 0);",
                    "int x = 15;",
                    "ScCounter c = new ScCounter(x);",
                    "c.value;",
                    "SELECT OID, value FROM ScCounter;"
            });
            assertTrue(output(steps.get(3)).contains("15"), String.valueOf(steps.get(3)));
            assertSingleRow(steps.get(4), "@1", "15");
        } finally {
            service.destroy();
        }
    }

    @Test
    void alterAddMethodAndCallFromZ() {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            List<Map<String, Object>> steps = run(service, session, new String[] {
                    "CREATE OR REPLACE CLASS ScCounter (value int DEFAULT 0);",
                    "ALTER CLASS ScCounter ADD METHOD inc AS $$public int inc() { this.value = this.value + 1; return this.value; }$$;",
                    "ScCounter c = new ScCounter(10);",
                    "c.inc();",
                    "SELECT OID, value FROM ScCounter;"
            });
            assertTrue(output(steps.get(3)).contains("11"), String.valueOf(steps.get(3)));
            assertSingleRow(steps.get(4), "@1", "11");
        } finally {
            service.destroy();
        }
    }

    @Test
    void oidBindCallsSqlObjectMethod() {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            List<Map<String, Object>> steps = run(service, session, new String[] {
                    "CREATE OR REPLACE CLASS ScCounter (value int DEFAULT 0);",
                    "ALTER CLASS ScCounter ADD METHOD inc AS $$public int inc() { this.value = this.value + 1; return this.value; }$$;",
                    "INSERT INTO ScCounter (value) VALUES (20) RETURN OID;",
                    "@LAST.inc();",
                    "@LAST.value;",
                    "SELECT OID, value FROM ScCounter;"
            });
            assertTrue(output(steps.get(3)).contains("21"), String.valueOf(steps.get(3)));
            assertTrue(output(steps.get(4)).contains("21"), String.valueOf(steps.get(4)));
            assertSingleRow(steps.get(5), "@1", "21");
        } finally {
            service.destroy();
        }
    }

    @Test
    void transactionAndRollback() {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            List<Map<String, Object>> steps = run(service, session, new String[] {
                    "CREATE OR REPLACE CLASS ScTick (tick int DEFAULT 0);",
                    "INSERT INTO ScTick (tick) VALUES (1);",
                    "BEGIN;",
                    "INSERT INTO ScTick (tick) VALUES (99);",
                    "ROLLBACK;",
                    "SELECT OID, tick FROM ScTick;"
            });
            String rows = String.valueOf(steps.get(5));
            assertTrue(rows.contains("1"), rows);
            assertFalse(rows.contains("99"), rows);
        } finally {
            service.destroy();
        }
    }

    @Test
    void fromSourceAndCall() {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            List<Map<String, Object>> steps = run(service, session, new String[] {
                    "CREATE OR REPLACE CLASS ScTick FROM SOURCE $$public class ScTick { private int tick = 0; public ScTick(int tick) { this.tick = tick; } public int step() { this.tick = this.tick + 1; return this.tick; } }$$;",
                    "INSERT INTO ScTick (tick) VALUES (5) RETURN OID;",
                    "CALL @LAST.step();",
                    "SELECT OID, tick FROM ScTick;"
            });
            assertTrue(String.valueOf(steps.get(2)).contains("6"), String.valueOf(steps.get(2)));
            assertSingleRow(steps.get(3), "@1", "6");
        } finally {
            service.destroy();
        }
    }

    /** 按前端 runScenario 的规则逐条执行并把 @LAST 替换为最近一次 RETURN OID 的值。 */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> run(ZDemoService service, String session, String[] steps) {
        List<Map<String, Object>> results = new ArrayList<>();
        String lastOid = null;
        for (String raw : steps) {
            assertFalse(raw.contains("@LAST") && lastOid == null, "缺少前置 OID: " + raw);
            String command = raw.replace("@LAST", lastOid == null ? "@LAST" : lastOid);
            Map<String, Object> step = service.shell(session, command);
            assertNotNull(step, command);
            if (step.containsKey("results")) {
                List<Map<String, Object>> sql = (List<Map<String, Object>>) step.get("results");
                assertFalse(sql.isEmpty(), command);
                for (Map<String, Object> r : sql) {
                    assertTrue(Boolean.TRUE.equals(r.get("ok")), command + " => " + r);
                }
                String oid = extractOid(sql);
                if (oid != null) lastOid = oid;
            } else {
                List<String> output = output(step);
                assertFalse(output.stream().anyMatch(s -> s.startsWith("错误:")), command + " => " + output);
            }
            results.add(step);
        }
        return results;
    }

    @SuppressWarnings("unchecked")
    private static String extractOid(List<Map<String, Object>> sql) {
        Pattern oid = Pattern.compile("@?(\\d+)");
        Pattern at = Pattern.compile("@(\\d+)");
        for (Map<String, Object> r : sql) {
            Object rows = r.get("rows");
            if (rows instanceof List) {
                for (Object row : (List<?>) rows) {
                    if (!(row instanceof Map)) continue;
                    for (Map.Entry<?, ?> e : ((Map<?, ?>) row).entrySet()) {
                        if (String.valueOf(e.getKey()).equalsIgnoreCase("OID")) {
                            Matcher m = oid.matcher(String.valueOf(e.getValue()));
                            if (m.find()) return "@" + m.group(1);
                        }
                    }
                }
            }
            String text = String.valueOf(r.get("message") == null ? r.get("status") : r.get("message"));
            Matcher m = at.matcher(text);
            if (m.find()) return "@" + m.group(1);
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static List<String> output(Map<String, Object> step) {
        return (List<String>) step.getOrDefault("output", new ArrayList<String>());
    }

    @SuppressWarnings("unchecked")
    private static void assertSingleRow(Map<String, Object> step, String oid, String value) {
        List<Map<String, Object>> sql = (List<Map<String, Object>>) step.get("results");
        List<Map<String, Object>> rows = (List<Map<String, Object>>) sql.get(sql.size() - 1).get("rows");
        assertNotNull(rows);
        assertEquals(1, rows.size(), String.valueOf(rows));
        String text = String.valueOf(rows.get(0));
        assertTrue(text.contains(oid) && text.contains(value), text);
    }
}
