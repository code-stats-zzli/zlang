package z.embed;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.db.data.engine.SqlResult;
import z.runtime.ZObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 嵌入式双模式一致性：纯内存与指定路径持久化共享同一套 API 与对象句柄语义。 */
class ZEmbedTest {

    private static final String COUNTER_V1 =
            "public class Counter {\n"
            + "  public int value;\n"
            + "  public Counter(int v) { this.value = v; }\n"
            + "  public int bump() { this.value = this.value + 1; return this.value; }\n"
            + "}";

    private static final String COUNTER_V2 =
            "public class Counter {\n"
            + "  public int value;\n"
            + "  public Counter(int v) { this.value = v; }\n"
            + "  public int bump() { this.value = this.value + 1; return this.value; }\n"
            + "  public int times(int k) { return this.value * k; }\n"
            + "}";

    @Test
    void inMemoryAndPersistentShareSameBehavior(@TempDir Path dir) throws Exception {
        runScenario(ZEmbed.inMemory());
        runScenario(ZEmbed.persistent(dir));
        assertTrue(Files.isRegularFile(dir.resolve("commands.log")));
    }

    @Test
    void persistentReopensCatalogAndObjects(@TempDir Path dir) throws Exception {
        try (ZEmbed embed = ZEmbed.persistent(dir)) {
            embed.redefine("Counter", COUNTER_V1);
            ZObject obj = embed.newObject("Counter", 10);
            assertEquals(11, embed.call(obj, "bump"));
            long oid = embed.oid(obj);
            embed.close();
            assertTrue(Files.isRegularFile(dir.resolve("snapshot.zsnap")));
            try (ZEmbed reopened = ZEmbed.persistent(dir)) {
                assertTrue(reopened.sqlEngine().catalog().has("Counter"));
                ZObject same = reopened.get(oid);
                assertNotNull(same);
                assertEquals(11, reopened.get(same, "value"));
                assertEquals(12, reopened.call(same, "bump"));
                assertEquals(13, reopened.call(same, "bump"));
            }
        }
    }

    @Test
    void inMemoryCreatesNoFiles() throws Exception {
        ZEmbed embed = ZEmbed.inMemory();
        embed.redefine("Counter", COUNTER_V1);
        ZObject obj = embed.newObject("Counter", 5);
        assertEquals(6, embed.call(obj, "bump"));
        assertNull(embed.runtimeDir());
        assertFalse(embed.persistent());
        assertFalse(Files.exists(Path.of("catalog", "Counter.zclass")));
        assertFalse(Files.exists(Path.of("commands.log")));
    }

    @Test
    void holdingTreeReflectsAstAndLiveChanges() throws Exception {
        try (ZEmbed embed = ZEmbed.inMemory()) {
            embed.sql("CREATE OR REPLACE CLASS Part (code int DEFAULT 0);"
                    + "CREATE OR REPLACE CLASS Box (part Part, label String);");
            Map<String, Object> tree = embed.holdingTree("Box", 6, false);
            assertEquals("Box", tree.get("class"));
            Map<?, ?> partEdge = ((List<?>) tree.get("children")).stream()
                    .map(o -> (Map<?, ?>) o)
                    .filter(e -> "Part".equals(e.get("type")))
                    .findFirst().orElse(null);
            assertNotNull(partEdge, "字段持有应产生 Part 边");
            assertEquals("field", partEdge.get("via"));
            assertEquals("part", partEdge.get("label"));

            embed.sql("ALTER CLASS Box ADD FIELD spare Part;");
            Map<String, Object> next = embed.holdingTree("Box", 6, false);
            long edges = ((List<?>) next.get("children")).stream()
                    .filter(o -> "Part".equals(((Map<?, ?>) o).get("type"))).count();
            assertEquals(2, edges, "SQL 改类后持有树应反映新增字段");
        }
    }

    private static void runScenario(ZEmbed embed) {
        embed.load("public static int twice(int x) { return x * 2; }");
        assertEquals(42, embed.invoke("twice", 21));

        embed.redefine("Counter", COUNTER_V1);
        ZObject counter = embed.newObject("Counter", 10);
        long oid = embed.oid(counter);
        assertEquals(10, embed.get(counter, "value"));

        // 改类：同一对象句柄立即获得新方法，无需重建
        embed.redefine("Counter", COUNTER_V2);
        assertSame(counter, embed.get(oid));
        assertEquals(11, embed.call(counter, "bump"));
        assertEquals(33, embed.call(counter, "times", 3));

        // 绑定到 Z 会话，用 Z 语句直接操作宿主持有的对象
        embed.bind("held", counter);
        assertEquals(12, embed.eval("held.bump()"));

        // SQL 事务回滚不影响已持有对象
        List<SqlResult> tx = embed.sql("BEGIN; ALTER CLASS Counter ADD FIELD tag int DEFAULT 9; ROLLBACK;");
        assertTrue(tx.stream().allMatch(SqlResult::ok));
        assertNull(embed.sqlEngine().catalog().get("Counter").field("tag"));
        assertEquals(12, embed.get(counter, "value"));
    }
}
