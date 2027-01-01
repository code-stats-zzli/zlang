package z.web;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Web 统一 shell：同一会话内 Z 语句与 SQL 命令交替执行且共享对象表。 */
class ZDemoServiceShellTest {

    @SuppressWarnings("unchecked")
    @Test
    void shellMixesZAndSqlInOneSession() throws Exception {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            Map<String, Object> decl = service.shell(session, "int x = 2;");
            assertEquals("Z", decl.get("kind"));

            Map<String, Object> expr = service.shell(session, "x + 3;");
            assertEquals("Z", expr.get("kind"));
            assertTrue(((List<String>) expr.get("output")).contains("5"), String.valueOf(expr));

            Map<String, Object> create = service.shell(session, "CREATE CLASS Counter (value int DEFAULT 0);");
            assertEquals("SQL", create.get("kind"));
            Map<String, Object> insert = service.shell(session, "INSERT INTO Counter (value) VALUES (7) RETURN OID;");
            assertEquals("SQL", insert.get("kind"));
            assertTrue(allOk((List<Map<String, Object>>) insert.get("results")), String.valueOf(insert));

            Map<String, Object> zObject = service.shell(session, "Counter c = new Counter(x);");
            assertEquals("Z", zObject.get("kind"), String.valueOf(zObject));

            Map<String, Object> select = service.shell(session, "SELECT OID, value FROM Counter;");
            assertEquals("SQL", select.get("kind"));
            assertTrue(allOk((List<Map<String, Object>>) select.get("results")), String.valueOf(select));
            assertTrue(String.valueOf(select.get("results")).contains("7"), String.valueOf(select));
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void shellKeepsVariablesWithoutReplayingSideEffects() {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            Map<String, Object> created = service.shell(session, "CREATE CLASS Counter (value int DEFAULT 0);");
            assertTrue(allOk((List<Map<String, Object>>) created.get("results")));
            service.shell(session, "int x = 10;");
            service.shell(session, "Counter c = new Counter(x);");

            Map<String, Object> echo = service.shell(session, "x;");
            assertTrue(((List<String>) echo.get("output")).contains("10"), String.valueOf(echo));
            service.shell(session, "x = x + 5;");
            echo = service.shell(session, "x");
            assertTrue(((List<String>) echo.get("output")).contains("15"), String.valueOf(echo));

            Map<String, Object> oid = service.shell(session, "@1.value;");
            assertTrue(((List<String>) oid.get("output")).contains("10"), String.valueOf(oid));

            Map<String, Object> select = service.shell(session, "SELECT OID, value FROM Counter;");
            String rows = String.valueOf(select.get("results"));
            assertTrue(rows.contains("@1") && rows.contains("10"), rows);
            assertTrue(!rows.contains("@2"), rows);
        } finally {
            service.destroy();
        }
    }

    private static boolean allOk(List<Map<String, Object>> results) {
        return results != null && !results.isEmpty()
                && results.stream().allMatch(r -> Boolean.TRUE.equals(r.get("ok")));
    }
}
