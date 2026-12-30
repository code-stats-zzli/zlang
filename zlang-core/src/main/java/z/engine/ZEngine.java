package z.engine;

import z.compiler.ClassIndex;
import z.compiler.ZbcLibrary;
import z.compiler.ZClassLoader;
import z.engine.api.LoadResult;
import z.lang.ast.Ast;
import z.runtime.ObjectTable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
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
    private final EngineKernel kernel;
    private int reloadCount;
    private int lastClasses;
    private int lastFunctions;
    private int lastSources;
    private List<String> loadedSourceNames = new ArrayList<>();
    private List<String> installedSources = new ArrayList<>();
    private ZbcLibrary library = ZbcLibrary.empty();
    private DependencyCache dependencies;

    private ZEngine(Consumer<String> output) {
        this(output, null, null, null, null);
    }

    private ZEngine(Consumer<String> output, ToIntFunction<String> instanceCount) {
        this(output, instanceCount, null, null, null);
    }

    private ZEngine(Consumer<String> output, ToIntFunction<String> instanceCount,
                    Supplier<ObjectTable> storeSupplier) {
        this(output, instanceCount, storeSupplier, null, null);
    }

    private ZEngine(Consumer<String> output, ToIntFunction<String> instanceCount,
                    Supplier<ObjectTable> storeSupplier, Path fsRoot, String[] cliArgs) {
        this(output, instanceCount, storeSupplier, fsRoot, cliArgs, false);
    }

    private ZEngine(Consumer<String> output, ToIntFunction<String> instanceCount,
                    Supplier<ObjectTable> storeSupplier, Path fsRoot, String[] cliArgs, boolean allowNetwork) {
        this(output, instanceCount, storeSupplier, fsRoot, cliArgs, allowNetwork, false);
    }

    private ZEngine(Consumer<String> output, ToIntFunction<String> instanceCount,
                    Supplier<ObjectTable> storeSupplier, Path fsRoot, String[] cliArgs,
                    boolean allowNetwork, boolean allowProcess) {
        this.kernel = new EngineKernel(output, instanceCount, storeSupplier, fsRoot, cliArgs,
                allowNetwork, allowProcess);
    }

    public static ZEngine create() {
        return new ZEngine(System.out::println);
    }

    /** 宿主可接管输出，例如写入 DOM 或测试缓冲区。 */
    public static ZEngine withOutput(Consumer<String> sink) {
        return new ZEngine(sink);
    }

    /**
     * 同时接管输出与类实例计数源。内置 count(ClassName) 会调用计数源查询数据平面中
     * 该类的存活实例数，让源码可以据此决定是否继续 new 对象。
     */
    public static ZEngine withOutputAndInstanceCount(Consumer<String> sink,
                                                     ToIntFunction<String> instanceCount) {
        return new ZEngine(sink, instanceCount);
    }

    /**
     * 注入统一对象表：对象堆直接建在该表上，count(ClassName) 与字符串驻留也以它为唯一事实源。
     */
    public static ZEngine withStore(Consumer<String> sink, Supplier<ObjectTable> storeSupplier) {
        return new ZEngine(sink, null, storeSupplier);
    }

    /** 创建引擎并授权受根目录约束的文件与流能力。 */
    public static ZEngine withFileSystem(Consumer<String> sink, Path root) {
        return withCapabilities(sink, root, null);
    }

    public static ZEngine withFileSystem(Path root) {
        return withFileSystem(System.out::println, root);
    }

    /** 同时授权文件系统、命令行参数与输出接管。 */
    public static ZEngine withCapabilities(Consumer<String> sink, Path fsRoot, String[] cliArgs) {
        return new ZEngine(sink, null, null, fsRoot, cliArgs);
    }

    /** 完整能力装配：输出、文件系统根目录、命令行参数与网络授权。 */
    public static ZEngine withCapabilities(Consumer<String> sink, Path fsRoot,
                                           String[] cliArgs, boolean allowNetwork) {
        return new ZEngine(sink, null, null, fsRoot, cliArgs, allowNetwork);
    }

    /** 完整能力装配：输出、文件系统、CLI 参数、网络与外部进程授权。 */
    public static ZEngine withCapabilities(Consumer<String> sink, Path fsRoot,
                                           String[] cliArgs, boolean allowNetwork, boolean allowProcess) {
        return new ZEngine(sink, null, null, fsRoot, cliArgs, allowNetwork, allowProcess);
    }

    /** 授权外部进程执行（工作目录仍受 fsRoot 约束）。 */
    public static ZEngine withProcess(Consumer<String> sink, Path fsRoot, boolean allowNetwork) {
        return withCapabilities(sink, fsRoot, null, allowNetwork, true);
    }

    /** 授权网络（含 HTTP 下载与 Socket），下载路径仍受 fsRoot 约束。 */
    public static ZEngine withNetwork(Consumer<String> sink, Path fsRoot, boolean allowNetwork) {
        return withCapabilities(sink, fsRoot, null, allowNetwork);
    }

    /** 创建引擎并挂载已编译 .zbc 类库（单文件或目录）。 */
    public static ZEngine withLibrary(Consumer<String> sink, Path zbcPath) throws IOException {
        ZEngine engine = new ZEngine(sink);
        engine.loadLibrary(zbcPath);
        return engine;
    }

    /** 创建引擎并自动挂载 jar 内嵌的标准类库，无需外部 --lib 目录。 */
    public static ZEngine withStandardLibrary(Consumer<String> sink) throws IOException {
        ZEngine engine = new ZEngine(sink);
        engine.loadStandardLibrary();
        return engine;
    }

    /** 同时挂载内嵌标准库并授权文件系统、命令行参数与网络。 */
    public static ZEngine withStandardLibrary(Consumer<String> sink, Path fsRoot,
                                              String[] cliArgs, boolean allowNetwork) throws IOException {
        return withStandardLibrary(sink, fsRoot, cliArgs, allowNetwork, false);
    }

    /** 同时挂载内嵌标准库并授权文件系统、命令行参数、网络与外部进程。 */
    public static ZEngine withStandardLibrary(Consumer<String> sink, Path fsRoot,
                                              String[] cliArgs, boolean allowNetwork,
                                              boolean allowProcess) throws IOException {
        ZEngine engine = new ZEngine(sink, null, null, fsRoot, cliArgs, allowNetwork, allowProcess);
        engine.loadStandardLibrary();
        return engine;
    }

    /** 挂载/替换 jar 内嵌的标准类库；若已有源码则立即按新符号表重新校验安装。 */
    public LoadResult loadStandardLibrary() throws IOException {
        return loadLibrary(ZbcLibrary.standard());
    }

    /** 挂载/替换 .zbc 类库；若已有源码则立即按新符号表重新校验安装。 */
    public LoadResult loadLibrary(Path zbcPath) throws IOException {
        library = ZbcLibrary.loadPath(zbcPath);
        if (installedSources.isEmpty()) return null;
        return install(installedSources, loadedSourceNames);
    }

    /** 直接挂载已加载的 ZbcLibrary（供测试 runner 复用）。 */
    public LoadResult loadLibrary(ZbcLibrary loaded) throws IOException {
        library = loaded == null ? ZbcLibrary.empty() : loaded;
        if (installedSources.isEmpty()) return null;
        return install(installedSources, loadedSourceNames);
    }

    public ZbcLibrary library() { return library; }

    /** 挂载包路径索引：标准类与 app 常驻，其余依赖在运行时按需解析并允许卸载。 */
    public void withDependencyIndex(ClassIndex index) {
        dependencies = new DependencyCache(index, new ZClassLoader());
        kernel.setDependencies(dependencies);
    }

    /** 卸载无存活对象引用的动态依赖类，返回卸载数量。 */
    public int unloadUnusedDependencies(Set<String> liveClassNames) {
        return dependencies == null ? 0 : dependencies.unloadUnused(liveClassNames);
    }

    /** 当前已按需装载的依赖类。 */
    public Set<String> loadedDependencyClasses() {
        return dependencies == null ? Collections.emptySet() : dependencies.loadedDynamic();
    }

    /** 启动时按 app 源码引用按需解析出的只读依赖签名，供 SQL 层全量校验。 */
    public List<Ast.ClassDecl> externalSignatures() {
        return dependencies == null ? Collections.emptyList() : dependencies.signatures();
    }

    /** 依赖索引与缓存摘要。 */
    public Map<String, Object> dependencySummary() {
        return dependencies == null ? Collections.emptyMap() : dependencies.summary();
    }

    public LoadResult loadSource(String source) {
        return loadSource(source, "<source>.z");
    }

    public LoadResult loadSource(String source, String name) {
        return install(single(source), Collections.singletonList(name));
    }

    /** 全量加载一组源码单元（供 ZClassLoader 的统一 LoadUnit 入口使用）。 */
    public LoadResult loadSources(List<String> sources, List<String> names) {
        if (sources == null || sources.isEmpty()) throw new IllegalArgumentException("源码单元为空");
        return install(sources, names == null || names.size() != sources.size()
                ? Collections.nCopies(sources.size(), "<unit>.z") : names);
    }

    public LoadResult loadFile(Path file) throws IOException {
        String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        return install(single(text), Collections.singletonList(file.getFileName().toString()));
    }

    /** 按目录加载：递归收集 *.z，按路径排序后合并为单个程序。 */
    /** 直接安装已归一化的 Z AST 程序（TSL-J8 单一 IR 入口）。 */
    public LoadResult loadProgram(z.lang.ast.Ast.Program program) {
        boolean hadProgram = lastSources > 0;
        kernel.installProgram(program, library);
        z.lang.ast.Ast.Program p = kernel.program();
        if (hadProgram) reloadCount++;
        lastSources = 1;
        lastClasses = p.classes.size();
        lastFunctions = p.functions.size();
        installedSources = new ArrayList<>();
        loadedSourceNames = new ArrayList<>();
        return new LoadResult("ir", lastSources, lastClasses, lastFunctions, reloadCount);
    }

    /** 导入 Java 8 jar：字节码 → Z AST → Sema → Catalog，随后可 runMain / 实时改类。 */
    public z.interop.j8.Java8ToZAst.Result loadJar(Path jar) throws IOException {
        if (library == null || library.classes().isEmpty()) loadStandardLibrary();
        z.interop.j8.Java8ToZAst.Result result = z.interop.j8.Java8ToZAst.fromJar(jar);
        result.requireCompatible();
        loadProgram(result.program);
        return result;
    }

    public LoadResult loadDirectory(Path dir) throws IOException {
        List<Path> files;
        try (Stream<Path> stream = Files.walk(dir)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted(Comparator.comparing(Path::toString))
                    .collect(Collectors.toList());
        }
        if (files.isEmpty()) throw new IOException("目录中没有 .z 源文件: " + dir);

        List<String> sources = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Path file : files) {
            sources.add(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
            names.add(dir.relativize(file).toString().replace('\\', '/'));
        }
        return install(sources, names);
    }

    public Object runMain() {
        return kernel.runMain();
    }

    /** 开启持久化交互会话：与引擎共享对象表、类库与静态存储，变量跨输入保留。 */
    public ReplSession repl() {
        return new ReplSession();
    }

    /** 增量 REPL 会话句柄；每次 eval 只执行当前输入，不重放历史。 */
    public final class ReplSession {
        public void declare(String source) { kernel.replDeclare(source); }
        public Object eval(String source) { return kernel.replEval(source); }
        public void bind(String name, Object value) { kernel.replBind(name, value); }
        public void syncClasses(List<Ast.ClassDecl> classes) { kernel.replSyncClasses(classes); }
    }

    /** main / invoke 之后仍存活的真实对象；宿主可据此同步到 SQL 对象库与关系图。 */
    public List<z.runtime.ZObject> liveObjects() {
        return kernel.liveObjects();
    }

    /** 当前 REPL 会话全局变量（类型 = 值），供宿主展示运行态环境。 */
    public Map<String, String> replVariables() {
        return kernel.replVariables();
    }

    /** 原子替换当前引擎中的单个类定义，返回旧类源码；新类返回空串。 */
    public String replaceClass(String className, String source) {
        return kernel.replaceSingleClass(className, source);
    }

    /** 删除当前引擎中的单个动态类。 */
    public void dropClass(String className) {
        kernel.dropSingleClass(className);
    }

    /** 原子提交多类变更集，返回各类旧源码（新增类为空串）。 */
    public java.util.List<String> commitClasses(java.util.List<String> classNames,
                                                java.util.List<String> sources) {
        return kernel.commitClasses(classNames, sources);
    }

    /** 批量删除动态类。 */
    public void dropClasses(java.util.List<String> classNames) {
        kernel.dropClasses(classNames);
    }

    /** 当前引擎运行期注解元数据视图。 */
    public z.runtime.AnnotationStore annotations() {
        return kernel.annotations();
    }

    /** 宿主调用顶层函数：与 JS 引擎的 invoke 类似，是动态渲染的主要入口。 */
    public Object invoke(String functionName, Object... args) {
        return kernel.invoke(functionName, args);
    }

    /** 宿主按类名创建 Z 对象并长期持有，供 Web 会话跨请求复用。 */
    public z.runtime.ZObject newObject(String className, Object... args) {
        return kernel.newObject(className, args);
    }

    /** 宿主对持有的 Z 对象直接调用实例方法（类动态替换后按最新定义分派）。 */
    public Object callMethod(z.runtime.ZObject object, String method, Object... args) {
        return kernel.callMethod(object, method, args);
    }

    /** 宿主调用 Z 静态方法。 */
    public Object callStatic(String className, String method, Object... args) {
        return kernel.callStatic(className, method, args);
    }

    /** 宿主读取已持有 Z 对象的字段。 */
    public Object getField(z.runtime.ZObject object, String field) {
        return kernel.getField(object, field);
    }

    /** 宿主写入已持有 Z 对象的字段。 */
    public void setField(z.runtime.ZObject object, String field, Object value) {
        kernel.setField(object, field, value);
    }

    /** 宿主执行门：宿主可用 atSafepoint 等待所有 Z 执行结束后做维护操作。 */
    public z.runtime.ExecutionGate gate() { return kernel.gate(); }

    /** 触发一次对象 GC，供宿主在卸载依赖类前回收无根对象。 */
    public void collect() { kernel.collect(); }

    public int gcCount() { return kernel.gcCount(); }
    public int liveCount() { return kernel.liveCount(); }
    public int maxCallDepth() { return kernel.maxCallDepth(); }
    public int reloadCount() { return reloadCount; }

    /** 当前程序实际加载的源码文件名（目录加载时为相对路径）。 */
    public List<String> loadedSourceNames() {
        return new ArrayList<>(loadedSourceNames);
    }

    /** 当前程序里的类名，供宿主展示运行态。 */
    public List<String> loadedClasses() {
        z.lang.ast.Ast.Program p = kernel.program();
        if (p == null) return new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (z.lang.ast.Ast.ClassDecl c : p.classes) names.add(c.name);
        for (z.lang.ast.Ast.ClassDecl c : library.signatures()) names.add(c.qualifiedName());
        return names;
    }

    /** 当前程序已装入的 AST 类声明（Catalog 与源码类 + 类库签名），供持有树等静态结构分析。 */
    public List<z.lang.ast.Ast.ClassDecl> loadedClassDeclarations() {
        z.lang.ast.Ast.Program p = kernel.program();
        List<z.lang.ast.Ast.ClassDecl> out = new ArrayList<>();
        if (p != null) out.addAll(p.classes);
        out.addAll(library.signatures());
        return out;
    }

    /** 当前程序里的顶层函数名，供宿主展示运行态。 */
    public List<String> loadedFunctions() {
        z.lang.ast.Ast.Program p = kernel.program();
        if (p == null) return new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (z.lang.ast.Ast.MethodDecl f : p.functions) names.add(f.name);
        return names;
    }

    private LoadResult install(List<String> sources, List<String> names) {
        boolean hadProgram = lastSources > 0;
        if (dependencies != null) {
            dependencies.setBaseLibrary(library);
            for (String source : sources) {
                try {
                    dependencies.ensureSignatures(source);
                } catch (IOException e) {
                    throw new IllegalStateException("依赖签名解析失败: " + e.getMessage(), e);
                }
            }
        }
        // 先让内核解析+校验+装配（失败则抛异常，旧版本保持不变）
        kernel.install(sources, library);
        z.lang.ast.Ast.Program p = kernel.program();
        if (hadProgram) reloadCount++;
        lastSources = sources.size();
        lastClasses = p.classes.size();
        lastFunctions = p.functions.size();
        installedSources = new ArrayList<>(sources);
        loadedSourceNames = new ArrayList<>(names);
        return new LoadResult("source", lastSources, lastClasses, lastFunctions, reloadCount);
    }

    private static List<String> single(String text) {
        List<String> units = new ArrayList<>();
        units.add(text);
        return units;
    }
}
