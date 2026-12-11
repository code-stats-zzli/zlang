package z;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.Interpreter;
import z.vm.Vm;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内核统一的里程碑测试：Z2 内核必须能完整解析、校验、解释并执行全部 v1 示例，
 * 且输出与 golden 逐字节一致，同时编译执行（VM）与源码直跑（Interpreter）一致。
 */
class V1CompatibilityTest {

    @TestFactory
    Stream<DynamicTest> z2KernelRunsAllV1Examples() throws Exception {
        Path examples = Paths.get("examples");
        Path golden = Paths.get("tests/golden");
        List<Path> sources;
        try (Stream<Path> s = Files.list(examples)) {
            sources = s.filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted().collect(Collectors.toList());
        }
        assertTrue(sources.size() >= 7, "应能发现至少 7 个 v1 示例");
        return sources.stream().map(source -> DynamicTest.dynamicTest(
                source.getFileName().toString(), () -> {
                    String name = source.getFileName().toString().replaceFirst("\\.z$", "");
                    Path expectedFile = golden.resolve(name + ".expected");
                    assertTrue(Files.exists(expectedFile), "缺少 golden: " + expectedFile);
                    String expected = new String(Files.readAllBytes(expectedFile), StandardCharsets.UTF_8)
                            .replace("\r\n", "\n").trim();

                    String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
                    Ast.Program program = Parser.parse(text);
                    Sema.check(program);

                    List<String> interpreted = new ArrayList<>();
                    new Interpreter(program, interpreted::add).runMain(new ArrayList<>());
                    assertEquals(expected, String.join("\n", interpreted).trim(),
                            "源码直跑与 golden 不一致: " + name);

                    Bytecode.ProgramCode code = Compiler.compile(program);
                    Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(code));
                    List<String> compiled = new ArrayList<>();
                    new Vm(restored, compiled::add).runMain(new ArrayList<>());
                    assertEquals(interpreted, compiled, "编译执行与源码直跑不一致: " + name);
                }));
    }
}
