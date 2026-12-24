package z.test;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 端到端 golden 测试：examples/*.z -> zc -> .zbc -> zvm -> 输出，
 * 与 tests/golden/<name>.expected 逐字节（归一化换行后）比对。
 *
 * <p>通过真实子进程调用编译器与运行时，覆盖 Main 入口、退出码、
 * .zbc 文件读写以及跨模块契约，而不是只调用内部方法。</p>
 */
class GoldenTest {

    @TestFactory
    Stream<DynamicTest> allExamples() throws IOException {
        Path examples = Paths.get(required("examplesDir"));
        Path golden = Paths.get(required("goldenDir"));
        List<Path> sources;
        try (Stream<Path> stream = Files.list(examples)) {
            sources = stream.filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted()
                    .collect(Collectors.toList());
        }
        assertTrue(!sources.isEmpty(), "examples 目录中没有 .z 源文件");

        return sources.stream().map(source ->
                DynamicTest.dynamicTest(source.getFileName().toString(),
                        () -> verifyGolden(source, golden)));
    }

    /** 负向用例：类型错误必须被语义分析拦截，并返回非零退出码。 */
    @Test
    void typeErrorIsRejected() throws Exception {
        Path tmp = Files.createTempDirectory("zlang-negative-");
        try {
            Path source = tmp.resolve("bad.z");
            Files.write(source, "fn main() { var x: int = true; }\n".getBytes(StandardCharsets.UTF_8));
            RunResult result = run(javaBin(), "-cp", classpath(), "z.compiler.Main",
                    source.toString(), "-o", tmp.resolve("bad.zbc").toString());
            assertNotEquals(0, result.code, "类型错误应当编译失败");
            // 错误信息含中文，跨平台子进程编码各异；这里只校验稳定的类型名片段。
            assertTrue(result.output.contains("int") && result.output.contains("bool"),
                    "应给出 int/bool 类型不匹配提示，实际输出:\n" + result.output);
        } finally {
            deleteRecursively(tmp);
        }
    }

    private static void verifyGolden(Path source, Path golden) throws Exception {
        String name = source.getFileName().toString().replaceFirst("\\.z$", "");
        Path expectedFile = golden.resolve(name + ".expected");
        assertTrue(Files.exists(expectedFile), "缺少 golden 文件: " + expectedFile);

        Path tmp = Files.createTempDirectory("zlang-golden-");
        try {
            Path zbc = tmp.resolve(name + ".zbc");

            RunResult compile = run(javaBin(), "-cp", classpath(), "z.compiler.Main",
                    source.toAbsolutePath().toString(), "-o", zbc.toString());
            assertEquals(0, compile.code, "zc 编译失败:\n" + compile.output);
            assertTrue(Files.exists(zbc), "未生成 .zbc: " + zbc);

            RunResult executed = run(javaBin(), "-cp", classpath(), "z.runtime.Main", zbc.toString());
            assertEquals(0, executed.code, "zvm 运行失败:\n" + executed.output);

            String expected = normalize(new String(Files.readAllBytes(expectedFile), StandardCharsets.UTF_8));
            String actual = normalize(executed.output);
            assertEquals(expected, actual, "[" + name + "] 输出与 golden 不一致");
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
        Process process = new ProcessBuilder(args)
                .redirectErrorStream(true)
                .start();
        String output = new String(readAll(process.getInputStream()), StandardCharsets.UTF_8);
        int code = process.waitFor();
        return new RunResult(code, output);
    }

    private static String classpath() {
        return required("classesDir");
    }

    private static String javaBin() {
        Path java = Paths.get(System.getProperty("java.home"), "bin", "java");
        if (!Files.exists(java)) {
            java = java.resolveSibling("java.exe");
        }
        assertTrue(Files.exists(java), "找不到 java 可执行文件: " + java);
        return java.toString();
    }

    private static String required(String key) {
        String value = System.getProperty(key);
        assertNotNull(value, "缺少 Maven 系统属性: " + key);
        return value;
    }

    private static String normalize(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 临时目录清理失败不影响测试结果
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
