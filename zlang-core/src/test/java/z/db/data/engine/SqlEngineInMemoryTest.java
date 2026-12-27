package z.db.data.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.db.data.store.Catalog;
import z.db.data.store.ObjectStore;
import z.db.data.store.RuntimeDirectory;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** SQL 数据平面纯内存模式：语义与持久化模式一致，且不写任何文件。 */
class SqlEngineInMemoryTest {

    @Test
    void inMemorySupportsDdlDmlCallAndTransaction() throws Exception {
        SqlEngine engine = SqlEngine.openInMemory(line -> {});
        assertTrue(engine.sql("CREATE CLASS Counter (value int DEFAULT 0);").ok());
        assertTrue(engine.sql("INSERT INTO Counter (value) VALUES (10) RETURN OID;").ok());
        assertTrue(engine.sql("ALTER CLASS Counter ADD METHOD bump AS $$public int bump(int x) { this.value = this.value + x; return this.value; }$$;").ok());
        SqlResult call = engine.sql("CALL @1.bump(5);");
        assertTrue(call.ok(), call.error);
        assertTrue(call.render().contains("15"), call.render());
        assertTrue(engine.logSeq() > 0);

        assertTrue(engine.sql("BEGIN;").ok());
        assertTrue(engine.sql("ALTER CLASS Counter ADD FIELD tag int DEFAULT 7;").ok());
        assertTrue(engine.sql("ROLLBACK;").ok());
        assertNull(engine.catalog().get("Counter").field("tag"));
        assertEquals(1, engine.store().all().size());
    }

    @Test
    void inMemoryRuntimeDirectoryNeverTouchesDisk(@TempDir Path dir) throws Exception {
        RuntimeDirectory rt = new RuntimeDirectory(dir, false);
        rt.initialize();
        long seq = rt.log.append("CREATE CLASS Demo (v int DEFAULT 0)", 1);
        rt.persist(new Catalog(), new ObjectStore(), seq);
        rt.checkpoint(new Catalog(), new ObjectStore(), seq);
        assertEquals(1, seq);
        assertEquals(1, rt.log.lastSeq());
        assertNull(rt.snapshot.read());
        try (java.util.stream.Stream<Path> files = Files.list(dir)) {
            assertEquals(0, files.count(), "纯内存模式不应创建任何文件");
        }
    }

    @Test
    void inMemoryAndPersistentProduceSameRenderedResults(@TempDir Path dir) throws Exception {
        SqlEngine mem = SqlEngine.openInMemory(line -> {});
        SqlEngine disk = SqlEngine.open(dir, line -> {});
        String[] commands = {
                "CREATE CLASS Acc (total int DEFAULT 0);",
                "INSERT INTO Acc (total) VALUES (3);",
                "ALTER CLASS Acc ADD METHOD add AS $$public int add(int x) { this.total = this.total + x; return this.total; }$$;",
                "CALL @1.add(4);",
                "SELECT total FROM Acc;"
        };
        for (String cmd : commands) {
            SqlResult a = mem.sql(cmd);
            SqlResult b = disk.sql(cmd);
            assertTrue(a.ok(), cmd + " -> " + a.error);
            assertEquals(a.ok(), b.ok(), cmd);
            assertEquals(a.render().replace("\r", ""), b.render().replace("\r", ""), cmd);
        }
        assertTrue(Files.isRegularFile(dir.resolve("commands.log")));
    }
}
