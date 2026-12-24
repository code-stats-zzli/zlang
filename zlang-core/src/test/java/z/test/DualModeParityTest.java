package z.test;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import z.engine.ZEngine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 双模式一致性：同一份源码走编译执行（zc + zvm）与源码直跑（zengine）
 * 必须产生完全相同的输出。
 */
class DualModeParityTest {

    @TestFactory
    Stream<DynamicTest> compiledAndSourceAgree() throws IOException {
        Path examples = Paths.get(required("examplesDir"));
        List<Path> sources;
        try (Stream<Path> stream = Files.list(examples)) {
            sources = stream.filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted().collect(Collectors.toList());
        }
        return sources.stream().map(source ->
                DynamicTest.dynamicTest(source.getFileName().toString(),
                        () -> assertParity(source)));
    }

    private static void assertParity(Path source) throws Exception {
        Path tmp = Files.createTempDirectory("zlang-parity-");
        try {
            Path zbc = tmp.resolve("program.zbc");
            RunResult compile = run(javaBin(), "-cp", classpath(), "z.compiler.Main",
                    source.toAbsolutePath().toString(), "-o", zbc.toString());
            assertEquals(0, compile.code, "zc 编译失败:\n" + compile.output);
            RunResult compiled = run(javaBin(), "-cp", classpath(), "z.runtime.Main", zbc.toString());
            assertEquals(0, compiled.code, "zvm 运行失败:\n" + compiled.output);

            List<String> sourceLines = new ArrayList<>();
            ZEngine engine = ZEngine.withOutput(sourceLines::add);
            engine.loadFile(source);
            engine.runMain();

            assertEquals(normalize(compiled.output), normalize(String.join("\n", sourceLines)),
                    "编译执行与源码直跑输出不一致: " + source.getFileName());
        } finally {
            deleteRecursively(tmp);
        }
    }

    private static RunResult run(String... command) throws Exception {
        java.util.List<String> args = new java.util.ArrayList<>();
        args.add(command[0]);
        args.add("-Xmx128m");
        args.add("-Xshare:off");
        args.add("-XX:MaxMetaspaceSize=128m");
        for (int i = 1; i < command.length; i++) {
            args.add(command[i]);
        }
        Process process = new ProcessBuilder(args).redirectErrorStream(true).start();
        String output = new String(readAll(process.getInputStream()), StandardCharsets.UTF_8);
        return new RunResult(process.waitFor(), output);
    }

    private static String classpath() {
        return required("classesDir");
    }

    private static String javaBin() {
        Path java = Paths.get(System.getProperty("java.home"), "bin", "java");
        if (!Files.exists(java)) java = java.resolveSibling("java.exe");
        assertTrue(Files.exists(java), "找不到 java: " + java);
        return java.toString();
    }

    private static String required(String key) {
        String value = System.getProperty(key);
        assertNotNull(value, "缺少系统属性: " + key);
        return value;
    }

    private static String normalize(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // ignore
                }
            });
        }
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static final class RunResult {
        final int code;
        final String output;

        RunResult(int code, String output) {
            this.code = code;
            this.output = output;
        }
    }
}
