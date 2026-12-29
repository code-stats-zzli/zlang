package z.embed;

import z.db.data.engine.SchemaSource;
import z.db.data.engine.SqlEngine;
import z.db.data.engine.SqlResult;
import z.db.data.sql.SqlStatements;
import z.db.data.store.ClassDef;
import z.engine.ZEngine;
import z.lang.AstHoldingTree;
import z.lang.Parser;
import z.lang.ast.Ast;
import z.runtime.ZObject;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Z 语言嵌入式门面：纯 Java 宿主（含 Web 服务）直接加载、调用、修改 Z 函数/类/对象。
 *
 * <p>两种模式共享同一套 API 与语义：</p>
 * <ul>
 *   <li>{@link #inMemory()}：类、对象、WAL 全部在 JVM 内存，不写任何文件，进程结束即消失；</li>
 *   <li>{@link #persistent(Path)}：类定义、对象、WAL 与快照持久化到指定目录，重启可恢复。</li>
 * </ul>
 *
 * <p>宿主持有的 {@link ZObject} 是真实对象句柄；类被 {@link #redefine} 或 {@link #sql} 动态替换后，
 * 同一句柄继续生效并按最新类定义分派方法。</p>
 */
public final class ZEmbed implements AutoCloseable {
    private static final Pattern DEFINITION_CHANGE = Pattern.compile(
            "(?is)^\\s*(?:(?:CREATE|ALTER|DROP)\\s+(?:OR\\s+REPLACE\\s+)?CLASS\\b|(?:COMMIT|ROLLBACK)\\b)");

    private final SqlEngine sql;
    private final ZEngine engine;
    private final Path runtimeDir;
    private final List<String> sources = new ArrayList<>();
    private final List<Ast.ClassDecl> jarClasses = new ArrayList<>();
    private final List<String> jarSources = new ArrayList<>();

    private ZEmbed(SqlEngine sql, Path runtimeDir, Consumer<String> out) {
        this.sql = sql;
        this.runtimeDir = runtimeDir;
        this.engine = ZEngine.withStore(out, sql::store);
        installEngine();
    }

    /** 纯内存模式：不创建文件，适合单元测试、临时会话与无状态 Web 请求。 */
    public static ZEmbed inMemory() throws IOException {
        return inMemory(line -> {});
    }

    public static ZEmbed inMemory(Consumer<String> out) throws IOException {
        return new ZEmbed(SqlEngine.openInMemory(out), null, out);
    }

    /** 指定路径持久化模式：类与对象写入该目录，重启后按快照 + WAL 恢复。 */
    public static ZEmbed persistent(Path runtimeDir) throws IOException {
        return persistent(runtimeDir, line -> {});
    }

    public static ZEmbed persistent(Path runtimeDir, Consumer<String> out) throws IOException {
        if (runtimeDir == null) throw new IllegalArgumentException("runtimeDir 不能为空");
        return new ZEmbed(SqlEngine.open(runtimeDir, out),
                runtimeDir.toAbsolutePath().normalize(), out);
    }

    public boolean persistent() { return runtimeDir != null; }
    public Path runtimeDir() { return runtimeDir; }
    public SqlEngine sqlEngine() { return sql; }
    public ZEngine zEngine() { return engine; }

    /** 加载 Z 源码（顶层函数与类）；与 SQL Catalog 中的类共享同一对象表。 */
    public synchronized void load(String source) {
        if (source == null || source.trim().isEmpty()) throw new IllegalArgumentException("源码为空");
        sources.add(source);
        installEngine();
    }

    /** 导入 Java 8 jar：字节码 → Z AST → 同一运行时与对象表，随后可运行、实时改类与事务回滚。 */
    public synchronized void loadJar(Path jar) throws IOException {
        installJarResult(z.interop.j8.Java8ToZAst.fromJar(jar));
    }

    /** 从内存字节导入 Java 8 jar（供 Web 上传，重复导入自动替换上一批导入类）。 */
    public synchronized void loadJarBytes(byte[] jarBytes) throws IOException {
        installJarResult(z.interop.j8.Java8ToZAst.fromJarBytes(jarBytes));
    }

    /** 安装已反编译的 Java 8 jar 结果（避免重复解码字节，供 Web 导入与统计共用）。 */
    public synchronized void installJarResult(z.interop.j8.Java8ToZAst.Result result) throws IOException {
        result.requireCompatible();
        engine.loadStandardLibrary();
        sources.removeAll(jarSources);
        jarSources.clear();
        jarClasses.clear();
        jarClasses.addAll(result.program.classes);
        // 导入类作为只读外部签名注入 SQL 校验器：SQL 新增/修改类可静态引用导入类，
        // 同名类被 SQL CREATE OR REPLACE 覆盖时由 SqlEngine 优先使用 Catalog 定义。
        sql.setExternalSignatures(result.program.classes);
        for (Ast.MethodDecl f : result.program.functions) {
            String src = z.interop.j8.JavaSourceEmitter.emitZFunction(f);
            jarSources.add(src);
            sources.add(src);
        }
        installEngine();
    }

    /** 当前导入 jar 对应的 Z AST 类声明（供源码渲染与清单展示）。 */
    public synchronized List<Ast.ClassDecl> jarClasses() {
        return Collections.unmodifiableList(new ArrayList<>(jarClasses));
    }

    public synchronized Ast.ClassDecl jarClass(String name) {
        for (Ast.ClassDecl c : jarClasses) {
            if (c.name.equals(name) || c.qualifiedName().equals(name)) return c;
        }
        return null;
    }

    /** 调用顶层 Z 函数。 */
    public Object invoke(String function, Object... args) {
        return engine.invoke(function, args);
    }

    /** 创建 Z 对象并把真实句柄交还宿主长期持有。 */
    public ZObject newObject(String className, Object... args) {
        return engine.newObject(className, args);
    }

    /** 对宿主持有的对象调用实例方法；类动态替换后按最新定义分派。 */
    public Object call(ZObject object, String method, Object... args) {
        return engine.callMethod(object, method, args);
    }

    public Object callStatic(String className, String method, Object... args) {
        return engine.callStatic(className, method, args);
    }

    public Object get(ZObject object, String field) {
        return engine.getField(object, field);
    }

    public void set(ZObject object, String field, Object value) {
        engine.setField(object, field, value);
    }

    /** 把宿主持有的对象或普通值绑定到 Z 会话全局变量，随后可用 eval 执行语句。 */
    public void bind(String name, Object value) {
        engine.repl().bind(name, value);
    }

    /** 在持久会话中执行 Z 语句，返回最后一条表达式的值。 */
    public Object eval(String statement) {
        return engine.repl().eval(statement);
    }

    /** 动态替换单个类定义：先经数据平面校验（持久化模式落盘），再原子更新解释器，已持有对象不重建。 */
    public synchronized void redefine(String className, String classSource) {
        String ddl = "CREATE OR REPLACE CLASS " + className + " FROM SOURCE $$" + classSource + "$$;";
        SqlResult result = sql.sql(ddl);
        if (!result.ok()) throw new IllegalArgumentException("改类失败: " + result.error);
        ClassDef def = sql.catalog().get(className);
        if (def == null) throw new IllegalStateException("改类后未找到定义: " + className);
        engine.repl().syncClasses(Parser.parse(SchemaSource.renderClass(def)).classes);
    }

    /** 执行数据平面 SQL（两模式语义一致）：CREATE/ALTER/DROP CLASS、INSERT/UPDATE/DELETE、CALL/RUN、事务。 */
    public synchronized List<SqlResult> sql(String command) {
        List<SqlResult> results = new ArrayList<>();
        boolean ddlChanged = false;
        for (String statement : SqlStatements.split(command)) {
            if (statement.trim().isEmpty()) continue;
            SqlResult r = sql.sql(statement);
            results.add(r);
            if (r.ok() && DEFINITION_CHANGE.matcher(statement).find()) ddlChanged = true;
        }
        if (ddlChanged) syncCatalogClasses();
        return results;
    }

    /** 依据内核已装入的 AST 获取指定类的完整持有树（字段持有为主，可选展开方法实现）。 */
    public Map<String, Object> holdingTree(String className, int maxDepth, boolean includeMethods) {
        AstHoldingTree.Options opt = new AstHoldingTree.Options();
        opt.maxDepth = maxDepth;
        opt.includeMethods = includeMethods;
        return AstHoldingTree.build(className, engine.loadedClassDeclarations(), opt);
    }

    /** 按 OID 从当前对象表找回对象（事务提交后可用它刷新旧句柄）。 */
    public ZObject get(long oid) {
        return sql.store().get(oid);
    }

    public long oid(ZObject object) {
        return object.oid;
    }

    /** 触发一次对象 GC；常驻会话根与对象表根不会被回收。 */
    public void collect() {
        engine.collect();
    }

    /** 持久化模式下写整状态快照；纯内存模式为空操作。 */
    @Override
    public synchronized void close() throws IOException {
        if (runtimeDir != null) sql.checkpoint();
    }

    private void installEngine() {
        List<String> units = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (ClassDef def : sql.catalog().all()) {
            if (def.origin == ClassDef.Origin.USER && !def.readonly) {
                units.add(SchemaSource.renderClass(def));
                names.add("<catalog:" + def.name + ">");
            }
        }
        units.addAll(sources);
        for (int i = 0; i < sources.size(); i++) names.add("<embed-" + i + ">");
        for (Ast.ClassDecl c : jarClasses) {
            units.add(z.interop.j8.JavaSourceEmitter.zClassSource(c));
            names.add("<jar:" + c.name + ">");
        }
        boolean hasMain = false;
        for (String s : sources) if (s.contains("public static void main()")) hasMain = true;
        if (!hasMain) {
            units.add("public static void main() {}");
            names.add("<embed-main>");
        }
        engine.loadSources(units, names);
    }

    private void syncCatalogClasses() {
        java.util.Set<String> catalogNames = new java.util.HashSet<>();
        List<Ast.ClassDecl> defs = new ArrayList<>();
        for (ClassDef def : sql.catalog().all()) {
            if (def.origin == ClassDef.Origin.USER && !def.readonly) {
                catalogNames.add(def.name);
                defs.addAll(Parser.parse(SchemaSource.renderClass(def)).classes);
            }
        }
        // 已导入 jar 中未被 SQL 覆盖的类一并交给 REPL 校验器，
        // 使 SQL 新增/修改类可静态引用导入类，且 SQL 改类后仍按最新定义分派。
        for (Ast.ClassDecl c : jarClasses) {
            if (!catalogNames.contains(c.name)) defs.add(c);
        }
        if (!defs.isEmpty()) engine.repl().syncClasses(defs);
    }
}
