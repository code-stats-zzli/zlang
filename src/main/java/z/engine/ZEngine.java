package z.engine;

import z.lang.ast.ClassDecl;
import z.lang.ast.FnDecl;
import z.lang.ast.Program;
import z.lang.lexer.Lexer;
import z.lang.parser.Parser;
import z.lang.sema.TypeChecker;
import z.engine.api.LoadResult;
import z.engine.interp.AstInterpreter;
import z.engine.rt.SourceRuntime;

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
 * 构建与字节码 VM 共享的运行时，然后暴露 runMain/invoke/reload 给宿主。
 * 典型使用场景是 zbox 浏览器侧的脚本宿主与动态渲染循环。</p>
 */
public final class ZEngine {
    private final Consumer<String> output;
    private SourceRuntime runtime;
    private AstInterpreter interpreter;
    private int reloadCount;

    private ZEngine(Consumer<String> output) {
        this.output = output;
    }

    public static ZEngine create() {
        return new ZEngine(System.out::println);
    }

    /** 宿主可接管输出，例如写入 DOM 或测试缓冲区。 */
    public static ZEngine withOutput(Consumer<String> sink) {
        return new ZEngine(sink);
    }

    public LoadResult loadSource(String source) {
        return install(single(source, "<memory>"));
    }

    public LoadResult loadSource(String source, String name) {
        return install(single(source, name));
    }

    public LoadResult loadFile(Path file) throws IOException {
        return install(single(new String(Files.readAllBytes(file), StandardCharsets.UTF_8),
                file.toString()));
    }

    /** 按目录加载：递归收集 *.z，按路径排序后合并为单个程序。 */
    public LoadResult loadDirectory(Path dir) throws IOException {
        List<SourceUnit> units;
        try (Stream<Path> stream = Files.walk(dir)) {
            units = stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted(Comparator.comparing(Path::toString))
                    .map(p -> {
                        try {
                            return new SourceUnit(p.toString(),
                                    new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    })
                    .collect(Collectors.toList());
        }
        if (units.isEmpty()) throw new IOException("目录中没有 .z 源文件: " + dir);
        return install(units);
    }

    public Object runMain() {
        requireLoaded();
        return interpreter.runMain();
    }

    /// 宿主调用顶层函数：与 JS 引擎的 invoke 类似，是动态渲染的主要入口。
    public Object invoke(String functionName, Object... args) {
        requireLoaded();
        return interpreter.callFunction(functionName, args);
    }

    public int gcCount() { return runtime == null ? 0 : runtime.gcCount(); }
    public int liveCount() { return runtime == null ? 0 : runtime.liveCount(); }
    public int maxCallDepth() { return interpreter == null ? 0 : interpreter.maxCallDepth(); }
    public int reloadCount() { return reloadCount; }

    private LoadResult install(List<SourceUnit> units) {
        List<ClassDecl> classes = new ArrayList<>();
        List<FnDecl> functions = new ArrayList<>();
        for (SourceUnit unit : units) {
            Program parsed = new Parser(new Lexer(unit.text).tokenize()).parseProgram();
            classes.addAll(parsed.classes);
            functions.addAll(parsed.functions);
        }
        Program merged = new Program(classes, functions, 1, 1);
        TypeChecker sema = new TypeChecker(merged);
        sema.check();

        SourceRuntime nextRuntime = new SourceRuntime(merged, sema);
        AstInterpreter nextInterpreter = new AstInterpreter(nextRuntime, output);
        if (runtime != null) reloadCount++;
        runtime = nextRuntime;
        interpreter = nextInterpreter;

        return new LoadResult("source", units.size(), classes.size(), functions.size(), reloadCount);
    }

    private void requireLoaded() {
        if (interpreter == null) throw new IllegalStateException("尚未加载源码，请先调用 load* 方法");
    }

    private static List<SourceUnit> single(String text, String name) {
        List<SourceUnit> units = new ArrayList<>();
        units.add(new SourceUnit(name, text));
        return units;
    }

    private static final class SourceUnit {
        final String name;
        final String text;

        SourceUnit(String name, String text) {
            this.name = name;
            this.text = text;
        }
    }
}
