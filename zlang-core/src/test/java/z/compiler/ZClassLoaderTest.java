package z.compiler;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.runtime.NativeRegistry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ZClassLoader：有序类路径、目录与压缩包统一加载、来源只读与冲突检测。 */
class ZClassLoaderTest {
    private static final String SOURCE = "public class Alpha { private int v = 1; }\n";
    private static final String LIB_SOURCE = "package dep.lib;\n"
            + "class Helper { public int twice(int x) { return x * 2; } }\n";

    @Test
    void loadsDirectoryArchiveAndStdlibWithOriginMetadata(@TempDir Path temp) throws IOException {
        Path project = Files.createDirectories(temp.resolve("project"));
        Path dep = Files.createDirectories(temp.resolve("dep"));
        Files.write(project.resolve("Alpha.z"), SOURCE.getBytes(StandardCharsets.UTF_8));
        Files.write(project.resolve("project.manifest"),
                "{\"name\":\"myapp\",\"owner\":\"myapp\",\"classes\":[\"Alpha\"]}"
                        .getBytes(StandardCharsets.UTF_8));
        Files.write(dep.resolve("Helper.zbc"),
                Compiler.compileClassSource(LIB_SOURCE, null, NativeRegistry.standard()));

        ClasspathEntry projectEntry = ClasspathEntry.project(project);
        ClasspathEntry depEntry = ClasspathEntry.dependency(dep);
        assertFalse(projectEntry.readonly);
        assertTrue(depEntry.readonly);
        assertEquals(ClasspathEntry.Origin.EXTENSION, depEntry.origin);

        Classpath cp = Classpath.of(projectEntry, depEntry, ClasspathEntry.embeddedStandard());
        LoadUnit unit = new ZClassLoader().loadAll(cp);
        assertNotNull(unit.get("Alpha"));
        assertEquals(ClasspathEntry.Origin.APP, unit.get("Alpha").origin);
        assertFalse(unit.get("Alpha").readonly);
        assertNotNull(unit.get("Alpha").source);
        assertEquals(ZClassLoader.sha256(SOURCE.getBytes(StandardCharsets.UTF_8)),
                unit.get("Alpha").sourceHash);
        assertEquals(ClasspathEntry.Origin.EXTENSION, unit.get("dep.lib.Helper").origin);
        assertTrue(unit.get("dep.lib.Helper").readonly);
        assertTrue(unit.get("dep.lib.Helper").hasCode());
        assertEquals(ClasspathEntry.Origin.STDLIB, unit.get("std.lang.StringBuilder").origin,
                "内嵌标准库应来自 STDLIB 条目");
        assertTrue(unit.get("std.lang.StringBuilder").readonly);
        assertEquals("myapp", unit.projectManifest().get("owner"));
        assertTrue(unit.library().contains("dep.lib.Helper"));
        assertEquals(1, unit.sourceTexts().size());

        // 压缩包直接作为类路径条目，与目录加载等价。
        Path archive = temp.resolve("project.zpak");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(archive))) {
            out.putNextEntry(new ZipEntry("Alpha.z"));
            out.write(SOURCE.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        LoadUnit fromZip = new ZClassLoader().loadAll(
                Classpath.of(ClasspathEntry.project(archive), depEntry, ClasspathEntry.embeddedStandard()));
        assertEquals(unit.get("Alpha").sourceHash, fromZip.get("Alpha").sourceHash);
        assertEquals(unit.get("dep.lib.Helper").sourceHash, fromZip.get("dep.lib.Helper").sourceHash);
        assertEquals("Alpha", new ZClassLoader().resolve(cp, "Alpha").fullName);
        assertNull(new ZClassLoader().resolve(cp, "NoSuchClass"));
    }

    @Test
    void rejectsDuplicateClassAndPathTraversal(@TempDir Path temp) throws IOException {
        Path a = Files.createDirectories(temp.resolve("a"));
        Path b = Files.createDirectories(temp.resolve("b"));
        Files.write(a.resolve("Alpha.z"), SOURCE.getBytes(StandardCharsets.UTF_8));
        Files.write(b.resolve("Alpha.z"), SOURCE.getBytes(StandardCharsets.UTF_8));
        ZClassLoader loader = new ZClassLoader();
        assertThrows(IOException.class, () -> loader.loadAll(
                Classpath.of(ClasspathEntry.project(a), ClasspathEntry.project(b))));
        LoadUnit withOverride = loader.loadAll(
                Classpath.of(ClasspathEntry.project(a), ClasspathEntry.project(b))
                        .failOnDuplicate(false));
        assertEquals(b.toAbsolutePath().normalize().toString(),
                withOverride.get("Alpha").from.location);
        assertEquals(1, withOverride.overrides().size());

        Path evil = temp.resolve("evil.zpak");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(evil))) {
            out.putNextEntry(new ZipEntry("../escape.z"));
            out.write(SOURCE.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        assertThrows(IOException.class, () -> loader.loadAll(
                Classpath.of(ClasspathEntry.project(evil))));
    }

    @Test
    void priorityStdlibThenExtensionThenAppWithLazyIndex(@TempDir Path temp) throws IOException {
        Path app = Files.createDirectories(temp.resolve("app"));
        Path ext = Files.createDirectories(temp.resolve("ext"));
        String appAlpha = "public class Alpha { public int v() { return 1; } }\n";
        String extAlpha = "public class Alpha { public int v() { return 2; } }\n";
        Files.write(app.resolve("Alpha.z"), appAlpha.getBytes(StandardCharsets.UTF_8));
        Files.write(ext.resolve("Alpha.z"), extAlpha.getBytes(StandardCharsets.UTF_8));
        Files.write(ext.resolve("Helper.zbc"),
                Compiler.compileClassSource(LIB_SOURCE, null, NativeRegistry.standard()));

        ClasspathEntry appEntry = ClasspathEntry.project(app);
        ClasspathEntry extEntry = ClasspathEntry.extension(ext);
        Classpath cp = Classpath.of(appEntry, extEntry, ClasspathEntry.embeddedStandard());
        ZClassLoader loader = new ZClassLoader();

        // 同优先级内先占位；EXTENSION 优先于 APP，APP 被遮蔽
        LoadUnit unit = loader.loadAll(cp);
        assertEquals(ClasspathEntry.Origin.EXTENSION, unit.get("Alpha").origin);
        assertEquals(extAlpha, unit.get("Alpha").source);
        assertEquals(ClasspathEntry.Origin.STDLIB, unit.get("std.lang.StringBuilder").origin);

        // 项目源码单独一次性全量加载，不含扩展与标准库
        LoadUnit project = loader.loadProject(appEntry);
        assertEquals(1, project.sources().size());
        assertEquals(appAlpha, project.get("Alpha").source);
        assertEquals(ClasspathEntry.Origin.APP, project.get("Alpha").origin);
        assertFalse(project.get("Alpha").readonly);

        // 索引只保留定位元数据，按优先级裁决；resolve 按需解析单个类
        ClassIndex index = loader.index(cp);
        assertEquals(ClasspathEntry.Origin.EXTENSION, index.get("Alpha").from.origin);
        assertNotNull(index.get("dep.lib.Helper"));
        assertNotNull(index.get("std.lang.StringBuilder"));
        assertTrue(index.shadowed().stream().anyMatch(s -> s.contains("Alpha") && s.contains("APP")));
        assertEquals(extAlpha, loader.resolve(index, "Alpha").source);
        assertTrue(loader.resolve(index, "dep.lib.Helper").hasCode());
        assertTrue(loader.resolve(index, "std.lang.StringBuilder").readonly);
        assertNull(loader.resolve(index, "NoSuchClass"));
    }

    @Test
    void verifiesDependencyHash(@TempDir Path temp) throws IOException {
        Path dep = Files.createDirectories(temp.resolve("dep"));
        Files.write(dep.resolve("Helper.zbc"),
                Compiler.compileClassSource(LIB_SOURCE, null, NativeRegistry.standard()));
        String hash = ClasspathEntry.hashOf(dep);
        ClasspathEntry good = ClasspathEntry.dependency(dep, "1.0", hash);
        assertTrue(good.readonly);
        assertThrows(IOException.class, () -> ClasspathEntry.dependency(dep, "1.0", "bad-hash"));
    }
}
