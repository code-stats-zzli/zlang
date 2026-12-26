package z.host;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.compiler.Compiler;
import z.runtime.NativeRegistry;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 依赖类按包路径索引、运行时按需装载与无存活对象时卸载。 */
class DependencyLifecycleTest {
    private static final String HELPER = "package dep.lib;\n"
            + "public class Helper { private int n = 7; public int twice(int x) { return x * 2; } }\n";
    private static final String MAIN = "import dep.lib.Helper;\n"
            + "public class App { public int trigger() { Helper h = new Helper(); return h.twice(21); } }\n"
            + "public static void main() { print(new App().trigger()); }\n";

    @Test
    void dependencyLoadedOnDemandAndUnloadedAfterObjectGc(@TempDir Path temp) throws Exception {
        Path app = Files.createDirectories(temp.resolve("app"));
        Path dep = Files.createDirectories(temp.resolve("dep"));
        Files.write(dep.resolve("Helper.zbc"),
                Compiler.compileClassSource(HELPER, null, NativeRegistry.standard()));
        Files.write(app.resolve("Main.z"), MAIN.getBytes(StandardCharsets.UTF_8));

        ZHost host = new ZHost(temp.resolve(".zrun"));
        Map<String, Object> loaded = host.startProject(ZHost.ClasspathSpec.of(app).lib(dep));
        assertEquals(1, loaded.get("registeredClasses"));
        assertTrue(host.dependencyCache().get("indexedNames").toString().contains("dep.lib.Helper"));
        assertTrue(((List<?>) host.dependencyCache().get("dynamic")).isEmpty(),
                "启动时依赖类只建索引，不装载字节码");

        Map<String, Object> ran = host.run();
        assertTrue(ran.get("output").toString().contains("42"), "output=" + ran.get("output"));
        assertTrue(host.dependencyCache().get("dynamic").toString().contains("dep.lib.Helper"),
                "运行时引用依赖类才按需装载");

        Map<String, Object> unloaded = host.unloadUnusedDependencies();
        assertEquals(1, unloaded.get("unloaded"), String.valueOf(unloaded));
        assertFalse(host.dependencyCache().get("dynamic").toString().contains("dep.lib.Helper"));

        // 项目类常驻不受影响，再次运行会重新按需装载依赖
        Map<String, Object> again = host.run();
        assertTrue(again.get("output").toString().contains("42"), "output=" + again.get("output"));
        assertTrue(host.dependencyCache().get("dynamic").toString().contains("dep.lib.Helper"));
    }
}
