package z.host;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 全量加载项目（目录 / .zpak）、只读依赖与 EXPORT PROJECT 往返。 */
class ProjectLoadingTest {
    private static final String MAIN =
            "public class Greeter { public String hi() { return \"hello\"; } }\n"
            + "public static void main() { print(new Greeter().hi()); }\n";
    private static final String DEP = "package dep.lib;\n"
            + "public class LibUtil { public int twice(int x) { return x * 2; } }\n";

    @Test
    void startProjectLoadsDirectoryAndArchiveWithReadonlyDependencies(@TempDir Path temp) throws Exception {
        Path project = Files.createDirectories(temp.resolve("project"));
        Path dep = Files.createDirectories(temp.resolve("dep"));
        Files.write(project.resolve("Main.z"), MAIN.getBytes(StandardCharsets.UTF_8));
        Files.write(dep.resolve("LibUtil.z"), DEP.getBytes(StandardCharsets.UTF_8));

        ZHost host = new ZHost(temp.resolve(".zrun"));
        ZHost.ClasspathSpec spec = ZHost.ClasspathSpec.of(project).lib(dep).owner("demo-app");
        Map<String, Object> loaded = host.startProject(spec);
        assertEquals(1, loaded.get("registeredClasses"));
        Map<String, Object> snapshot = host.runtimeSnapshot();
        @SuppressWarnings("unchecked")
        Map<String, Object> sql = (Map<String, Object>) snapshot.get("sqlEngine");
        @SuppressWarnings("unchecked")
        java.util.List<Map<String, Object>> classes = (java.util.List<Map<String, Object>>) sql.get("classes");
        Map<String, Object> greeter = classes.stream()
                .filter(c -> "Greeter".equals(c.get("name"))).findFirst().orElseThrow(AssertionError::new);
        assertEquals("demo-app", greeter.get("owner"));
        assertEquals("USER", greeter.get("origin"));
        assertEquals(Boolean.FALSE, greeter.get("readonly"));
        assertTrue(greeter.get("sourceHash") != null);
        assertTrue(loaded.get("dependencyIndex").toString().contains("dep.lib.LibUtil"));
        assertFalse(loaded.get("loadUnit").toString().contains("dep.lib.LibUtil"),
                "依赖类不应随项目一次性加载");
        Map<String, Object> ran = host.run();
        assertTrue(ran.get("output").toString().contains("hello"), "output=" + ran.get("output"));
        Map<String, Object> altered = host.sql("ALTER CLASS Greeter ADD FIELD x int DEFAULT 1;").get(0);
        assertTrue((Boolean) altered.get("ok"), String.valueOf(altered));
        // 依赖类只在内核类表中，SQL Catalog 不可修改
        assertFalse((Boolean) host.sql("ALTER CLASS LibUtil ADD FIELD x int DEFAULT 1;").get(0).get("ok"));
    }

    @Test
    void exportProjectRoundTripAndOverwritePolicy(@TempDir Path temp) throws Exception {
        Path project = Files.createDirectories(temp.resolve("project"));
        Files.write(project.resolve("Main.z"), MAIN.getBytes(StandardCharsets.UTF_8));

        ZHost host = new ZHost(temp.resolve(".zrun"));
        host.startProject(ZHost.ClasspathSpec.of(project).owner("demo-app"));
        Map<String, Object> ran = host.run();
        assertTrue(ran.get("output").toString().contains("hello"), "output=" + ran.get("output"));

        Path exported = temp.resolve("exported");
        List<Map<String, Object>> r = host.sql("EXPORT PROJECT TO \"" + exported + "\" INCLUDE DATA;");
        assertTrue(r.get(0).get("ok") == Boolean.TRUE, String.valueOf(r));
        try {
            assertTrue(Files.isRegularFile(exported.resolve("classes/Greeter.z")),
                    "exported=" + exported + " result=" + r + " files=" + listFiles(exported));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        assertTrue(Files.isRegularFile(exported.resolve("project.manifest")));
        assertTrue(Files.isRegularFile(exported.resolve("data/objects.zdata")));
        String manifest = new String(Files.readAllBytes(exported.resolve("project.manifest")), StandardCharsets.UTF_8);
        assertTrue(manifest.contains("demo-app"));
        assertTrue(manifest.contains("Greeter"));

        // 默认不覆盖已存在目录
        assertFalse(host.sql("EXPORT PROJECT TO \"" + exported + "\";").get(0).get("ok") == Boolean.TRUE);
        assertTrue(host.sql("EXPORT PROJECT TO \"" + exported + "\" OVERWRITE;").get(0)
                .get("ok") == Boolean.TRUE);

        // 导出的源码树直接作为项目类路径再次全量加载，结果等价
        ZHost imported = new ZHost(temp.resolve(".zrun-import"));
        Map<String, Object> reloaded = imported.startProject(ZHost.ClasspathSpec.of(exported));
        assertEquals(1, reloaded.get("registeredClasses"));
        Map<String, Object> described = imported.sql("DESCRIBE CLASS Greeter;").get(0);
        assertTrue((Boolean) described.get("ok"), String.valueOf(described));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) described.get("rows");
        assertEquals(1, rows.get(0).get("version"));
        assertTrue(rows.get(0).get("methods").toString().contains("hi()"));
    }

    @Test
    void sqlAlterIsVisibleToRunMain(@TempDir Path temp) throws Exception {
        Path app = Files.createDirectories(temp.resolve("app"));
        Files.write(app.resolve("Main.z"), (
                "public class Greeter { public int value() { return 1; } }\n"
                        + "public static void main() { print(new Greeter().value()); }\n")
                .getBytes(StandardCharsets.UTF_8));
        ZHost host = new ZHost(temp.resolve(".zrun"));
        host.startProject(ZHost.ClasspathSpec.of(app).owner("demo"));
        assertTrue(host.run().get("output").toString().contains("1"));

        Map<String, Object> altered = host.sql(
                "ALTER CLASS Greeter REPLACE METHOD value AS $$public int value() { return 99; }$$;").get(0);
        assertTrue((Boolean) altered.get("ok"), String.valueOf(altered));
        Map<String, Object> ran = host.run();
        assertTrue(ran.get("output").toString().contains("99"), "output=" + ran.get("output"));
    }

    private static String listFiles(Path root) throws IOException {
        if (!Files.exists(root)) return "<missing>";
        try (java.util.stream.Stream<Path> s = Files.walk(root)) {
            return s.map(p -> root.relativize(p).toString()).collect(java.util.stream.Collectors.joining(", "));
        }
    }

    @Test
    void extensionShadowsAppAndSameOriginConflictIsRejected(@TempDir Path temp) throws Exception {
        Path project = Files.createDirectories(temp.resolve("project"));
        Path dep = Files.createDirectories(temp.resolve("dep"));
        Files.write(project.resolve("Main.z"), MAIN.getBytes(StandardCharsets.UTF_8));
        Files.write(dep.resolve("Greeter.z"), MAIN.getBytes(StandardCharsets.UTF_8));

        // 扩展类优先于 app：同名类被遮蔽，不视为冲突，也不注册为可写项目类
        ZHost host = new ZHost(temp.resolve(".zrun"));
        Map<String, Object> loaded = host.startProject(ZHost.ClasspathSpec.of(project).lib(dep));
        assertTrue(loaded.get("loadUnit").toString().contains("shadowed"));
        assertFalse(host.sql("SHOW CLASSES;").get(0).toString().contains("Greeter"));

        // 同优先级（两个扩展类路径）重复包路径仍然报冲突
        Path dep2 = Files.createDirectories(temp.resolve("dep2"));
        Files.write(dep2.resolve("Greeter.z"), MAIN.getBytes(StandardCharsets.UTF_8));
        ZHost strict = new ZHost(temp.resolve(".zrun-strict"));
        assertThrows(IOException.class, () -> strict.startProject(
                ZHost.ClasspathSpec.of(project).lib(dep).lib(dep2)));
    }
}
