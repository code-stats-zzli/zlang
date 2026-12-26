package z.db.data.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.db.data.store.Catalog;
import z.db.data.store.ClassDef;
import z.db.data.store.Json;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 来源元数据投影、只读依赖保护与项目全量安装。 */
class WritePermissionTest {

    @Test
    void readonlyDependencyRejectsAllDdlWithoutWritingWal(@TempDir Path temp) throws Exception {
        SqlEngine engine = SqlEngine.open(temp);
        assertTrue(engine.sql("CREATE CLASS UserItem (v int DEFAULT 1);").ok());
        ClassDef dep = SqlEngine.fromSource("DepItem", "public class DepItem { private int v = 1; }");
        dep.origin = ClassDef.Origin.DEPENDENCY;
        dep.sourceHash = "abc123";
        engine.catalog().putDependency(dep);
        engine.directory().persist(engine.catalog(), engine.store(), engine.logSeq());
        long seqBefore = engine.logSeq();

        assertFalse(engine.sql("ALTER CLASS DepItem ADD FIELD x int DEFAULT 2;").ok());
        assertFalse(engine.sql("DROP CLASS DepItem;").ok());
        assertFalse(engine.sql("CREATE OR REPLACE CLASS DepItem (x int DEFAULT 1);").ok());
        assertFalse(engine.sql("CREATE CLASS z.std.Fake (v int DEFAULT 1);").ok());
        assertEquals(seqBefore, engine.logSeq(), "被拒绝的 DDL 不能写 WAL");
        assertTrue(engine.sql("DESCRIBE CLASS DepItem;").ok(), "只读类仍可查询");
        assertTrue(engine.sql("SELECT v FROM DepItem;").ok());

        engine.sql("BEGIN;");
        assertFalse(engine.sql("ALTER CLASS DepItem ADD FIELD x int DEFAULT 2;").ok());
        assertTrue(engine.sql("ALTER CLASS UserItem ADD FIELD ok int DEFAULT 3;").ok());
        assertTrue(engine.sql("COMMIT;").ok());
        assertTrue(engine.sql("DESCRIBE CLASS UserItem;").render().contains("| 2 |"));
        assertTrue(engine.sql("DESCRIBE CLASS DepItem;").render().contains("| 1 |"));
    }

    @Test
    void metadataSurvivesJsonRoundTripAndOldZclassDefaults(@TempDir Path temp) throws Exception {
        SqlEngine engine = SqlEngine.open(temp);
        assertTrue(engine.sql("CREATE CLASS Demo (v int DEFAULT 1);").ok());
        ClassDef def = engine.catalog().get("Demo");
        def.owner = "myapp";
        def.module = "myapp.domain";
        def.sourceHash = "deadbeef";
        engine.directory().persist(engine.catalog(), engine.store(), engine.logSeq());

        Map<String, Object> json = Json.asObject(Json.parse(
                new String(Files.readAllBytes(temp.resolve("catalog/Demo.zclass")), "UTF-8")));
        assertEquals("myapp", Json.str(json, "owner"));
        assertEquals("myapp.domain", Json.str(json, "module"));
        assertEquals("USER", Json.str(json, "origin"));
        assertEquals(Boolean.FALSE, json.get("readonly"));
        assertEquals("deadbeef", Json.str(json, "sourceHash"));

        Map<String, Object> legacy = new java.util.LinkedHashMap<>(
                Json.asObject(Json.parse(Json.stringify(def.toJson()))));
        legacy.remove("owner");
        legacy.remove("module");
        legacy.remove("origin");
        legacy.remove("readonly");
        legacy.remove("sourceHash");
        ClassDef loaded = ClassDef.fromJson(legacy);
        assertEquals("", loaded.owner);
        assertEquals("", loaded.module);
        assertEquals(ClassDef.Origin.USER, loaded.origin);
        assertFalse(loaded.readonly);
        assertEquals(null, loaded.sourceHash);

        // 事务深拷贝必须保留元数据
        engine.sql("BEGIN;");
        assertEquals("myapp", engine.catalog().get("Demo").owner);
        assertEquals("deadbeef", engine.catalog().get("Demo").sourceHash);
        engine.sql("ROLLBACK;");
    }

    @Test
    void installProjectClassesIsAtomicOnFailure(@TempDir Path temp) throws Exception {
        SqlEngine engine = SqlEngine.open(temp);
        ClassDef good = SqlEngine.fromSource("ProjectA",
                "public class ProjectA { private int v = 1; }");
        good.sourceHash = "hash-a";
        engine.installProjectClasses(Collections.singletonList(good), "myapp");
        assertEquals("myapp", engine.catalog().get("ProjectA").owner);
        assertEquals("hash-a", engine.catalog().get("ProjectA").sourceHash);
        assertFalse(engine.catalog().get("ProjectA").readonly);
        long seq = engine.logSeq();

        // 坏源码：全量校验失败，已有 Catalog 与 .zrun 不变
        ClassDef bad = SqlEngine.fromSource("ProjectB",
                "public class ProjectB { public int broken() { return \"not-an-int\"; } }");
        assertThrows(IllegalArgumentException.class,
                () -> engine.installProjectClasses(Collections.singletonList(bad), "myapp"));
        assertFalse(engine.catalog().has("ProjectB"));
        assertEquals(seq, engine.logSeq());
        assertTrue(Files.exists(temp.resolve("catalog/ProjectA.zclass")));
        assertFalse(Files.exists(temp.resolve("catalog/ProjectB.zclass")));
    }
}
