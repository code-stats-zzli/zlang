package z.engine;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import z.engine.api.LoadResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 源码直跑模式的一致性、目录加载与热重载测试。 */
class ZEngineTest {

    @TestFactory
    Stream<DynamicTest> sourceModeMatchesGolden() throws IOException {
        Path examples = Paths.get(required("examplesDir"));
        Path golden = Paths.get(required("goldenDir"));
        List<Path> sources;
        try (Stream<Path> stream = Files.list(examples)) {
            sources = stream.filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted().collect(Collectors.toList());
        }
        return sources.stream().map(source -> DynamicTest.dynamicTest(
                source.getFileName().toString(), () -> {
                    String name = source.getFileName().toString().replaceFirst("\\.z$", "");
                    Path expectedFile = golden.resolve(name + ".expected");
                    assertTrue(Files.exists(expectedFile), "缺少 golden: " + expectedFile);

                    List<String> lines = new ArrayList<>();
                    ZEngine engine = ZEngine.withOutput(lines::add);
                    LoadResult loaded = engine.loadFile(source);
                    assertEquals("source", loaded.mode);
                    engine.runMain();

                    String expected = new String(Files.readAllBytes(expectedFile), StandardCharsets.UTF_8)
                            .replace("\r\n", "\n").trim();
                    assertEquals(expected, String.join("\n", lines).trim(),
                            "源码直跑输出与 golden 不一致: " + name);
                }));
    }

    @Test
    void directoryLoadInvokeAndHotReload() throws Exception {
        Path work = Files.createTempDirectory("zengine-reload-");
        try {
            copyTree(Paths.get(required("demosDir")), work);
            List<String> lines = new ArrayList<>();
            ZEngine engine = ZEngine.withOutput(lines::add);

            LoadResult first = engine.loadDirectory(work);
            assertEquals(3, first.sourceFiles);
            assertEquals(2, first.classes);
            assertEquals(1, first.functions);
            assertTrue(engine.loadedSourceNames().contains("model.z"));
            assertTrue(engine.loadedSourceNames().contains("render.z"));
            assertTrue(engine.loadedClasses().contains("Counter"));
            assertTrue(engine.loadedClasses().contains("Renderer"));
            assertFalse(engine.loadedFunctions().contains("render"), "示例不应保留顶层函数级调用");
            engine.runMain();
            assertEquals(Arrays.asList("11"), lines);

            // 模拟编辑器保存：只改 render.z，再次加载整目录。
            Files.write(work.resolve("render.z"),
                    ("public class Renderer {\n"
                            + "    public int render(int model) { return model * 3 + 2; }\n"
                            + "}\n").getBytes(StandardCharsets.UTF_8));
            lines.clear();
            LoadResult second = engine.loadDirectory(work);
            assertEquals(1, second.reloadCount);
            engine.runMain();
            assertEquals(Arrays.asList("17"), lines);
        } finally {
            deleteRecursively(work);
        }
    }

    @Test
    void sourceModeUsesSharedHeapAndGc() throws Exception {
        Path source = Paths.get(required("examplesDir"), "gc_stress.z");
        List<String> lines = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(lines::add);
        engine.loadFile(source);
        engine.runMain();
        assertEquals(Arrays.asList("299"), lines);
        assertNotEquals(0, engine.gcCount(), "源码模式应触发共享堆上的 GC");
        assertTrue(engine.liveCount() > 0);
    }

    private static String required(String key) {
        String value = System.getProperty(key);
        assertNotNull(value, "缺少系统属性: " + key);
        return value;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> stream = Files.walk(from)) {
            for (Path path : stream.collect(Collectors.toList())) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 临时目录清理失败不影响断言
                }
            });
        }
    }
}
