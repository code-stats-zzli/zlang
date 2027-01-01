package z.web;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 「代码」页签：目录/文件浏览、底层创建类、SQL 执行日志。 */
class ZDemoServiceSourceBrowserTest {

    @SuppressWarnings("unchecked")
    @Test
    void browserListsFilesAndSingleFileCreatesClass() throws Exception {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            List<Map<String, Object>> browser = service.sourceBrowser();
            assertFalse(browser.isEmpty(), "应返回白名单目录");
            Map<String, Object> dir = browser.stream()
                    .filter(d -> "v2-directory".equals(d.get("id")))
                    .findFirst().orElseThrow(() -> new AssertionError("期望元素不存在"));
            List<Map<String, Object>> files = (List<Map<String, Object>>) dir.get("files");
            assertTrue(files.stream().anyMatch(f -> "model.z".equals(f.get("name"))), String.valueOf(files));
            assertTrue(files.stream().anyMatch(f -> String.valueOf(f.get("content")).contains("class ScoreBoard")),
                    "文件内容应随目录清单返回");

            Map<String, Object> result = service.createClassesFromSource(session, "v2-directory", "model.z");
            List<Map<String, Object>> created = (List<Map<String, Object>>) result.get("created");
            assertEquals(1, created.size(), String.valueOf(created));
            assertEquals("ScoreBoard", created.get(0).get("class"));
            Map<String, Object> loaded = (Map<String, Object>) result.get("loaded");
            assertEquals("class-only", loaded.get("mode"), "只按类加载，不执行入口");

            Map<String, Object> status = service.status(session);
            Map<String, Object> source = (Map<String, Object>) status.get("sourceEngine");
            assertNull(source.get("lastRun"), "代码页加载不应运行 main");
            Map<String, Object> sql = (Map<String, Object>) status.get("sqlEngine");
            List<Map<String, Object>> classes = (List<Map<String, Object>>) sql.get("classes");
            Map<String, Object> cls = classes.stream()
                    .filter(c -> "ScoreBoard".equals(c.get("name")))
                    .findFirst().orElseThrow(() -> new AssertionError("期望元素不存在"));
            assertTrue(String.valueOf(cls.get("ddl")).contains("CREATE OR REPLACE CLASS"),
                    String.valueOf(cls.get("ddl")));
            assertTrue(((List<Map<String, Object>>) cls.get("fields")).stream()
                    .anyMatch(f -> "score".equals(f.get("name"))), String.valueOf(cls.get("fields")));
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void functionOnlyFileIsNotRegisteredOrRun() throws Exception {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            // render.z 只有顶层函数，按类方式加载应拒绝注册，也不做函数级调用。
            Map<String, Object> result = service.createClassesFromSource(session, "v2-directory", "render.z");
            List<Map<String, Object>> created = (List<Map<String, Object>>) result.get("created");
            assertTrue(created.isEmpty(), String.valueOf(created));
            Map<String, Object> status = service.status(session);
            assertNull(((Map<String, Object>) status.get("sourceEngine")).get("lastRun"));
            List<Map<String, Object>> logs = (List<Map<String, Object>>) status.get("sqlLogs");
            assertTrue(logs.stream().anyMatch(l -> !Boolean.TRUE.equals(l.get("ok"))
                    && String.valueOf(l.get("command")).contains("[代码页] 完整类加载")),
                    String.valueOf(logs));
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void graphSnapshotContainsAllClassesAndHeapObjects() {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            service.sql(session, "CREATE OR REPLACE CLASS Node (id int DEFAULT 0);"
                    + "CREATE OR REPLACE CLASS Edge (toNode Node, weight int DEFAULT 1);"
                    + "INSERT INTO Node (id) VALUES (1);"
                    + "INSERT INTO Node (id) VALUES (2);"
                    + "INSERT INTO Edge (toNode, weight) VALUES (@1, 7);");
            Map<String, Object> graph = service.graph(session);
            assertEquals(2, graph.get("classCount"));
            assertEquals(3, graph.get("objectCount"), "必须返回全部堆对象，不做快照截断");
            List<Map<String, Object>> nodes = (List<Map<String, Object>>) graph.get("nodes");
            List<Map<String, Object>> edges = (List<Map<String, Object>>) graph.get("edges");
            assertEquals(5, nodes.size());
            assertEquals(2, nodes.stream().filter(n -> "class".equals(n.get("kind"))).count());
            assertEquals(3, nodes.stream().filter(n -> "object".equals(n.get("kind"))).count());
            assertTrue(edges.stream().anyMatch(e -> "type".equals(e.get("kind"))
                    && "class:Edge".equals(e.get("from")) && "class:Node".equals(e.get("to"))),
                    String.valueOf(edges));
            Map<String, Object> edgeObj = nodes.stream()
                    .filter(n -> "Edge".equals(n.get("className"))).findFirst().orElseThrow(() -> new AssertionError("期望元素不存在"));
            Set<String> nodeIds = nodes.stream()
                    .filter(n -> "Node".equals(n.get("className")))
                    .map(n -> "oid:" + n.get("oid")).collect(Collectors.toSet());
            assertTrue(edges.stream().anyMatch(e -> "heap".equals(e.get("kind"))
                    && ("oid:" + edgeObj.get("oid")).equals(e.get("from"))
                    && nodeIds.contains(String.valueOf(e.get("to")))), String.valueOf(edges));
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void workspaceTreeAndFileSupportDirectoryOrSingleFile() throws Exception {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            Map<String, Object> tree = service.workspaceTree();
            List<Map<String, Object>> dirs = (List<Map<String, Object>>) tree.get("directories");
            List<Map<String, Object>> files = (List<Map<String, Object>>) tree.get("files");
            assertTrue(dirs.stream().anyMatch(d -> "examples/v2/directory-demo".equals(d.get("path"))),
                    String.valueOf(dirs));
            assertTrue(files.stream().anyMatch(f -> "examples/v2/directory-demo/model.z".equals(f.get("path"))
                    && String.valueOf(f.get("content")).contains("class ScoreBoard")), String.valueOf(files));
            assertTrue(files.stream().anyMatch(f -> "examples/v2/directory-demo/model.z".equals(f.get("path"))
                    && "ScoreBoard".equals(f.get("className"))), "文件应带类名供选择器显示: " + files);

            Map<String, Object> single = service.workspaceFile("examples/v2/directory-demo/model.z");
            assertTrue(String.valueOf(single.get("content")).contains("class ScoreBoard"));

            Map<String, Object> byFile = service.createClassesFromWorkspace(
                    session, "examples/v2/directory-demo/model.z", null);
            List<Map<String, Object>> byFileCreated = (List<Map<String, Object>>) byFile.get("created");
            assertEquals(1, byFileCreated.size(), String.valueOf(byFileCreated));
            assertEquals("ScoreBoard", byFileCreated.get(0).get("class"));

            // 目录路径 + 目录内单文件，两种选法都能走同一底层建类逻辑
            Map<String, Object> byDirFile = service.createClassesFromWorkspace(
                    session, "examples/v2/directory-demo", "model.z");
            List<Map<String, Object>> byDirCreated = (List<Map<String, Object>>) byDirFile.get("created");
            assertEquals(1, byDirCreated.size(), String.valueOf(byDirCreated));
            assertEquals("ScoreBoard", byDirCreated.get(0).get("class"));
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void workspaceRunTargetsCoverEverySourceAndPreferRunnableDemo() {
        ZDemoService service = new ZDemoService();
        try {
            Map<String, Object> tree = service.workspaceTree();
            List<Map<String, Object>> files = (List<Map<String, Object>>) tree.get("files");
            List<Map<String, Object>> targets = service.workspaceRunTargets();
            assertEquals(files.size(), targets.size(), "工作目录每个 .z 都应作为运行主类候选");

            Map<String, Object> first = targets.get(0);
            assertEquals("demos/live-graph/main.z", first.get("path"));
            assertEquals(Boolean.TRUE, first.get("hasMain"));
            assertEquals("Sensor", first.get("mainClass"));
            assertEquals("Sensor", first.get("label"), "选择器应显示类名而非路径");
            assertEquals("demos/live-graph/main.z", first.get("path"), "完整路径仍随数据返回供悬浮显示");

            Map<String, Object> model = targets.stream()
                    .filter(t -> "examples/v2/directory-demo/model.z".equals(t.get("path")))
                    .findFirst().orElseThrow(() -> new AssertionError("期望元素不存在"));
            assertEquals(Boolean.FALSE, model.get("hasMain"), "模型文件本身不应伪造 main");
            assertEquals(Boolean.TRUE, model.get("runnable"), "模型文件应指向同目录真实入口");
            assertEquals("examples/v2/directory-demo/main.z", model.get("entry"));
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void workspacePathRejectsTraversal() {
        ZDemoService service = new ZDemoService();
        assertThrows(IllegalArgumentException.class, () -> service.workspaceFile("../pom.xml"));
        assertThrows(IllegalArgumentException.class, () -> service.workspaceFile("target/classes/z/web/ZDemoService.class"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void deleteInstanceAndSyntaxErrorAreLogged() {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            List<Map<String, Object>> created = service.sql(session,
                    "CREATE OR REPLACE CLASS TrashBin (n int DEFAULT 0);"
                            + "INSERT INTO TrashBin (n) VALUES (1);"
                            + "INSERT INTO TrashBin (n) VALUES (2);");
            assertTrue(created.stream().allMatch(r -> Boolean.TRUE.equals(r.get("ok"))), String.valueOf(created));
            List<Map<String, Object>> all = service.sql(session, "SELECT OID, n FROM TrashBin;");
            assertEquals(2, ((List<?>) all.get(0).get("rows")).size());

            List<Map<String, Object>> deleted = service.sql(session, "DELETE FROM TrashBin WHERE OID = @1;");
            assertTrue(Boolean.TRUE.equals(deleted.get(0).get("ok")), String.valueOf(deleted));
            List<Map<String, Object>> after = service.sql(session, "SELECT OID, n FROM TrashBin;");
            assertEquals(1, ((List<?>) after.get(0).get("rows")).size());

            List<Map<String, Object>> syntaxError = service.sql(session, "SELECT FROM ;");
            assertFalse(Boolean.TRUE.equals(syntaxError.get(0).get("ok")), String.valueOf(syntaxError));
            List<Map<String, Object>> logs = (List<Map<String, Object>>) service.status(session).get("sqlLogs");
            assertTrue(logs.stream().anyMatch(l -> !Boolean.TRUE.equals(l.get("ok"))
                    && String.valueOf(l.get("command")).contains("SELECT FROM")), String.valueOf(logs));
            assertTrue(logs.stream().anyMatch(l -> String.valueOf(l.get("command"))
                    .contains("DELETE FROM TrashBin")), String.valueOf(logs));
        } finally {
            service.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void wholeDirectoryCreatesClassesAndLogsSql() throws Exception {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        try {
            Map<String, Object> result = service.createClassesFromSource(session, "v2-directory", null);
            List<Map<String, Object>> created = (List<Map<String, Object>>) result.get("created");
            assertTrue(created.stream().anyMatch(c -> "ScoreBoard".equals(c.get("class"))), String.valueOf(created));

            List<Map<String, Object>> statusSqlLogs =
                    (List<Map<String, Object>>) service.status(session).get("sqlLogs");
            assertNotNull(statusSqlLogs);
            assertTrue(statusSqlLogs.stream().anyMatch(l -> String.valueOf(l.get("command"))
                    .contains("CREATE OR REPLACE CLASS ScoreBoard")), String.valueOf(statusSqlLogs));
            assertTrue(statusSqlLogs.stream().allMatch(l -> l.containsKey("ok") && l.containsKey("status")));
        } finally {
            service.destroy();
        }
    }
}
