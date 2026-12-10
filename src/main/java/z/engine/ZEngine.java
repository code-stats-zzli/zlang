package z.engine;

import z.engine.api.LoadResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Z 运行引擎（源码直跑模式）。
 *
 * <p>职责：把一份或多份 .z 源码解析为单个程序，跑静态类型检查，
 * 构建运行时，然后暴露 runMain/invoke/reload 给宿主。
 * 典型使用场景是 zbox 浏览器侧的脚本宿主与动态渲染循环。</p>
 *
 * <p>语言前端与解释器统一由 Z2 内核提供；引擎层只负责多源合并与热重载装配。</p>
 */
public final class ZEngine {
    private final Consumer<String> output;
    private final EngineKernel kernel;
    private int reloadCount;
    private int lastClasses;
    private int lastFunctions;
    private int lastSources;

    private ZEngine(Consumer<String> output) {
        this.output = output;
        this.kernel = new EngineKernel(output);
    }

    public static ZEngine create() {
        return new ZEngine(System.out::println);
    }

    /** 宿主可接管输出，例如写入 DOM 或测试缓冲区。 */
    public static ZEngine withOutput(Consumer<String> sink) {
        return new ZEngine(sink);
    }

    public LoadResult loadSource(String source) {
        return install(single(source));
    }

    public LoadResult loadSource(String source, String name) {
        return install(single(source));
    }

    public LoadResult loadFile(Path file) throws IOException {
        return install(single(new String(Files.readAllBytes(file), StandardCharsets.UTF_8)));
    }

    /** 按目录加载：递归收集 *.z，按路径排序后合并为单个程序。 */
    public LoadResult loadDirectory(Path dir) throws IOException {
        List<String> sources;
        try (Stream<Path> stream = Files.walk(dir)) {
            sources = stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted(Comparator.comparing(Path::toString))
                    .map(p -> {
                        try {
                            return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    })
                    .collect(Collectors.toList());
        }
        if (sources.isEmpty()) throw new IOException("目录中没有 .z 源文件: " + dir);
        return install(sources);
    }

    public Object runMain() {
        return kernel.runMain();
    }

    /** 宿主调用顶层函数：与 JS 引擎的 invoke 类似，是动态渲染的主要入口。 */
    public Object invoke(String functionName, Object... args) {
        return kernel.invoke(functionName, args);
    }

    public int gcCount() { return kernel.gcCount(); }
    public int liveCount() { return kernel.liveCount(); }
    public int maxCallDepth() { return kernel.maxCallDepth(); }
    public int reloadCount() { return reloadCount; }

    private LoadResult install(List<String> sources) {
        boolean hadProgram = lastSources > 0;
        // 先让内核解析+校验+装配（失败则抛异常，旧版本保持不变）
        kernel.install(sources);
        z.lang.ast.Ast.Program p = kernel.program();
        if (hadProgram) reloadCount++;
        lastSources = sources.size();
        lastClasses = p.classes.size();
        lastFunctions = p.functions.size();
        return new LoadResult("source", lastSources, lastClasses, lastFunctions, reloadCount);
    }

    private static List<String> single(String text) {
        List<String> units = new ArrayList<>();
        units.add(text);
        return units;
    }
}
