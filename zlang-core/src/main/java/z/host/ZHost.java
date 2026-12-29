package z.host;

import z.compiler.ClassIndex;
import z.compiler.ClassSource;
import z.compiler.Classpath;
import z.compiler.ClasspathEntry;
import z.compiler.LoadUnit;
import z.compiler.ZbcLibrary;
import z.compiler.ZClassLoader;
import z.db.data.engine.SchemaSource;
import z.db.data.engine.SqlEngine;
import z.db.data.engine.SqlResult;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.ast.Ast;
import z.engine.api.LoadResult;
import z.runtime.Values;
import z.runtime.ZObject;
import z.shell.ZShell;
import z.db.data.sql.SqlStatements;
import z.db.data.store.Catalog;
import z.db.data.store.ClassDef;
import z.db.data.store.ObjectStore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Z 宿主门面（框架无关）。
 *
 * <p>把 omni-dev 中 Web 面板背后的 ZlangService 收敛成一个纯 Java 门面：
 * 同时持有源码引擎与 SQL 数据平面，输出按调用收集，并把 SQL Catalog 中的类
 * 渲染成 Z 源码拼到用户程序前面——于是源码里可以直接 {@code new Acc(0)}。</p>
 *
 * <p>不依赖 Spring、Jackson 或任何 Web 容器；宿主（CLI / Web / IDE 插件）自行负责传输。</p>
 */
public final class ZHost {
    private static final String DEFAULT_RUNTIME_DIR = ".zrun";
    private static final String DEFAULT_SOURCE =
            "public static int add(int x, int y) {\n"
            + "    return x + y;\n"
            + "}\n"
            + "\n"
            + "public static void main() {\n"
            + "    int a = 3;\n"
            + "    int b = 4;\n"
            + "    print(a + b * 2);   // 11\n"
            + "}\n";

    private static final Pattern CREATE_CLASS =
            Pattern.compile("(?is)^\\s*CREATE\\s+(?:OR\\s+REPLACE\\s+)?CLASS\\s+([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern REF_FIELD =
            Pattern.compile("\\b(?:private|public|protected)\\s+([A-Z][\\w$]*)\\s+[A-Za-z_$][\\w$]*\\s*;");
    private static final int SNAPSHOT_INSTANCE_CAP = 50;
    private static final int SNAPSHOT_LOG_CAP = 40;
    private static final int RUNTIME_LOG_CAP = 200;

    private final Object lock = new Object();
    private final List<String> output = new ArrayList<>();
    private final List<Map<String, Object>> history = new ArrayList<>();
    private final List<Map<String, Object>> executions = new ArrayList<>();
    private final List<Map<String, Object>> logs = new ArrayList<>();
    /** 单独的 SQL 执行日志：每条 SQL 语句含状态与结果摘要，供运行态底部 SQL 执行页签展示。 */
    private final List<Map<String, Object>> sqlLogs = new ArrayList<>();
    private final AtomicInteger classLimit = new AtomicInteger(0);
    private final Path runtimeDir;

    private volatile ZEngine zEngine;
    private volatile SqlEngine sqlEngine;
    private volatile ZShell shell;
    private volatile List<String> loadedSourceNames = new ArrayList<>();
    private volatile List<String> projectSources = new ArrayList<>();
    private volatile ClassIndex dependencyIndex;
    private volatile String loadedSource;
    private volatile LoadResult loadResult;
    private volatile String lastRunResult;
    private volatile String lastError;

    /** 默认运行目录：系统属性 zlang.runtime.dir，否则当前工作目录下的 .zrun。 */
    public ZHost() {
        this(Paths.get(System.getProperty("user.dir"),
                System.getProperty("zlang.runtime.dir", DEFAULT_RUNTIME_DIR)).toAbsolutePath().normalize());
    }

    public ZHost(Path runtimeDir) {
        if (runtimeDir == null) throw new IllegalArgumentException("runtimeDir 不能为空");
        this.runtimeDir = runtimeDir.toAbsolutePath().normalize();
    }

    public Map<String, Object> overview() {
        Map<String, Object> result = new LinkedHashMap<>();
        synchronized (lock) {
            result.put("sourceEngine", sourceEngineStatus());
            result.put("sqlEngine", sqlEngineStatus());
            result.put("runtimeDir", runtimeDir.toString());
            result.put("examples", examples());
        }
        return result;
    }

    public List<Map<String, Object>> examples() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(example("source-basic", "源码 · 算术与函数", "source", DEFAULT_SOURCE));
        list.add(example("source-loop", "源码 · 循环求和", "source",
                "public static void main() {\n"
                + "    int sum = 0;\n"
                + "    for (int i = 1; i <= 5; i++) {\n"
                + "        sum = sum + i;\n"
                + "    }\n"
                + "    print(sum);   // 15\n"
                + "}\n"));
        list.add(example("sql-class", "SQL · 建类/增删改查", "sql",
                "CREATE CLASS Counter (value int DEFAULT 0);\n"
                + "INSERT INTO Counter (value) VALUES (10);\n"
                + "SELECT OID, value FROM Counter;\n"
                + "UPDATE Counter SET value = 20 WHERE OID = @1;\n"
                + "SELECT OID, value FROM Counter;"));
        list.add(example("sql-run", "SQL · 批量运行与源码运行", "sql",
                "CREATE OR REPLACE CLASS Acc (total int DEFAULT 0);\n"
                + "INSERT INTO Acc (total) VALUES (0);\n"
                + "ALTER CLASS Acc ADD METHOD bump AS $$public int bump(int x) {\n"
                + "  this.total = this.total + x;\n"
                + "  return this.total;\n"
                + "}$$;\n"
                + "RUN CLASS Acc CALL bump(2);\n"
                + "RUN SOURCE $$public static void main() { print(42); }$$;"));
        list.add(example("sql-self-evolve", "SQL · 程序自迭代与事务回滚", "sql",
                "CREATE OR REPLACE CLASS Evolver (generation int DEFAULT 0);\n"
                + "INSERT INTO Evolver (generation) VALUES (0) RETURN OID;\n"
                + "ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) { return x + 1; }$$;\n"
                + "RUN CLASS Evolver CALL policy(10);\n"
                + "BEGIN;\n"
                + "ALTER CLASS Evolver DROP METHOD policy;\n"
                + "ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) { return x * 3; }$$;\n"
                + "RUN CLASS Evolver CALL policy(10);\n"
                + "ROLLBACK;\n"
                + "BEGIN;\n"
                + "ALTER CLASS Evolver DROP METHOD policy;\n"
                + "ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) { return x * 3; }$$;\n"
                + "UPDATE Evolver SET generation = 1 WHERE OID = @1;\n"
                + "RUN CLASS Evolver CALL policy(10);\n"
                + "COMMIT;\n"
                + "DESCRIBE CLASS Evolver;"));
        return list;
    }

    private static Map<String, Object> example(String id, String title, String kind, String content) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("title", title);
        m.put("kind", kind);
        m.put("content", content);
        return m;
    }

    // ==================== 源码引擎 ====================

    public Map<String, Object> load(String source) {
        synchronized (lock) {
            if (source == null || source.trim().isEmpty()) throw new IllegalArgumentException("源码为空");
            try {
                ZEngine engine = ZEngine.withStore(this::recordOutput, () -> ensureSqlEngine().store());
            engine.loadStandardLibrary();
                engine.loadStandardLibrary();
                String prefixed = catalogSourcePrefix(source);
                LoadResult result = engine.loadSource(prefixed, "<host>");
                zEngine = engine;
                projectSources = new ArrayList<>(Collections.singletonList(prefixed));
                dependencyIndex = null;
                loadedSource = source;
                loadedSourceNames = new ArrayList<>(engine.loadedSourceNames());
                loadResult = result;
                lastError = null;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("loaded", true);
                m.put("functions", result.functions);
                m.put("classes", result.classes);
                m.put("reloadCount", result.reloadCount);
                m.put("output", new ArrayList<>(output));
                return m;
            } catch (IOException e) {
                lastError = describe(e);
                throw new IllegalStateException(e);
            } catch (Exception e) {
                lastError = describe(e);
                throw e;
            }
        }
    }

    /** 挂载已编译 .zbc 类库（单文件或目录），并重新加载当前源码使其获得新符号表。 */
    public Map<String, Object> loadLibrary(Path path) throws IOException {
        synchronized (lock) {
            if (path == null) throw new IllegalArgumentException("类库路径为空");
            ZEngine engine = ZEngine.withStore(this::recordOutput, () -> ensureSqlEngine().store());
            engine.loadStandardLibrary();
            engine.loadLibrary(path);
            // 目录加载时 loadedSource 只是描述文本（含 Windows 路径），不能当作 Z 源码重新解析；
            // 统一以实际源码列表 projectSources 重建引擎会话。
            if (projectSources != null) {
                List<String> prefixed = new ArrayList<>(projectSources.size() + 1);
                List<String> names = new ArrayList<>(projectSources.size() + 1);
                // 数据平面建出的类只注入一次，避免每个目录文件重复声明导致「内置类不可重定义」。
                String catalog = catalogSourcePrefix("");
                if (!catalog.trim().isEmpty()) {
                    prefixed.add(catalog);
                    names.add("<host-catalog>");
                }
                for (int i = 0; i < projectSources.size(); i++) {
                    prefixed.add(projectSources.get(i));
                    names.add("<host-" + i + ">");
                }
                engine.loadSources(prefixed, names);
            } else if (loadedSource != null && !loadedSource.trim().isEmpty()) {
                engine.loadSource(catalogSourcePrefix(loadedSource), "<host>");
            }
            zEngine = engine;
            ZbcLibrary library = engine.library();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("loaded", true);
            m.put("path", path.toAbsolutePath().normalize().toString());
            m.put("name", library.manifest().name);
            m.put("version", library.manifest().version);
            m.put("classes", new ArrayList<>(library.classes().keySet()));
            m.put("output", new ArrayList<>(output));
            return m;
        }
    }

    public Map<String, Object> run() {
        synchronized (lock) {
            ensureEngine();
            output.clear();
            try {
                Object ret = zEngine.runMain();
                lastError = null;
                lastRunResult = "OK";
                addExecution("source", "runMain()", true, ret);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("output", new ArrayList<>(output));
                m.put("return", ret == null ? null : String.valueOf(ret));
                return m;
            } catch (Exception e) {
                lastError = describe(e);
                lastRunResult = "ERROR";
                addExecution("source", "runMain()", false, lastError);
                throw e;
            }
        }
    }

    public Map<String, Object> execute(String source) {
        synchronized (lock) {
            load(source);
            return run();
        }
    }

    /**
     * 把源码引擎当前存活对象并入统一数据平面：源类未注册时按完整类源码建类，
     * 已注册则复用现有定义；对象按真实 oid 写入 ObjectStore。
     * 这样 main 中 new 出的对象会出现在 SQL 查询、类实例面板与关系图中。
     */
    public Map<String, Object> publishSourceObjects() {
        synchronized (lock) {
            ensureEngine();
            SqlEngine engine = ensureSqlEngine();
            Map<String, Object> summary = new LinkedHashMap<>();
            int registered = 0;
            int objects = 0;
            int existing = 0;
            if (loadedSource != null) {
                Map<String, String> remaining = new LinkedHashMap<>(SourceClasses.extract(loadedSource));
                // 类之间可能有引用依赖：多轮注册，先成功无依赖的类，直到没有进展。
                boolean progress = true;
                while (progress && !remaining.isEmpty()) {
                    progress = false;
                    for (Map.Entry<String, String> e : new LinkedHashMap<>(remaining).entrySet()) {
                        if (engine.catalog().has(e.getKey())) {
                            remaining.remove(e.getKey());
                            progress = true;
                            continue;
                        }
                        if (hasUnresolvedRef(e.getValue(), remaining, engine)) continue;
                        String ddl = "CREATE OR REPLACE CLASS " + e.getKey() + " FROM SOURCE $$"
                                + e.getValue() + "$$;";
                        List<Map<String, Object>> results = sql(ddl);
                        boolean ok = !results.isEmpty();
                        for (Map<String, Object> r : results) {
                            if (!Boolean.TRUE.equals(r.get("ok"))) ok = false;
                        }
                        if (ok) {
                            remaining.remove(e.getKey());
                            registered++;
                            progress = true;
                        }
                    }
                }
            }
            // 统一对象表后，运行时分配的对象已直接写入 ObjectStore，这里只做类注册与核对。
            for (ZObject obj : zEngine.liveObjects()) {
                if (!engine.catalog().has(obj.className)) continue;
                if (engine.store().contains(obj.oid)) existing++;
                else objects++;
            }
            summary.put("registeredClasses", registered);
            summary.put("objectsAdded", objects);
            summary.put("objectsExisting", existing);
            summary.put("objectCount", engine.store().all().size());
            return summary;
        }
    }

    /** 类字段里引用了尚未注册的类时先跳过，避免产生无谓的 DDL 错误日志。 */
    private static boolean hasUnresolvedRef(String source, Map<String, String> remaining,
                                            SqlEngine engine) {
        Matcher m = REF_FIELD.matcher(source == null ? "" : source);
        while (m.find()) {
            String ref = m.group(1);
            if (!engine.catalog().has(ref) && remaining.containsKey(ref)) return true;
        }
        return false;
    }

    public Map<String, Object> invoke(String name, List<Object> args) {
        synchronized (lock) {
            ensureEngine();
            output.clear();
            Object[] argv = args == null ? new Object[0] : args.toArray();
            Object ret = zEngine.invoke(name, argv);
            addExecution("invoke", name + "(" + (args == null ? "" : args) + ")", true, ret);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("output", new ArrayList<>(output));
            m.put("return", ret == null ? null : String.valueOf(ret));
            return m;
        }
    }

    public Map<String, Object> resetSource() {
        return execute(DEFAULT_SOURCE);
    }

    public String source() {
        synchronized (lock) {
            return loadedSource == null ? DEFAULT_SOURCE : loadedSource;
        }
    }

    /** 加载真实目录中的全部 .z 文件，并记录每个相对路径，供运行态目录树展示。 */
    public Map<String, Object> loadDirectory(Path dir) throws IOException {
        synchronized (lock) {
            if (dir == null || !Files.isDirectory(dir)) {
                throw new IllegalArgumentException("源码目录不存在: " + dir);
            }
            try {
                ZEngine engine = ZEngine.withStore(this::recordOutput, () -> ensureSqlEngine().store());
            engine.loadStandardLibrary();
                engine.loadStandardLibrary();
                LoadResult result = engine.loadDirectory(dir);
                zEngine = engine;
                loadedSource = "目录加载: " + dir.toAbsolutePath().normalize();
                List<String> sources = new ArrayList<>();
                try (Stream<Path> walk = Files.walk(dir)) {
                    for (Path p : (Iterable<Path>) walk.filter(Files::isRegularFile)
                            .filter(p -> p.getFileName().toString().endsWith(".z"))
                            .sorted()::iterator) {
                        sources.add(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                    }
                }
                projectSources = sources;
                loadedSourceNames = new ArrayList<>(engine.loadedSourceNames());
                loadResult = result;
                lastError = null;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("loaded", true);
                m.put("directory", dir.toAbsolutePath().normalize().toString());
                m.put("files", new ArrayList<>(loadedSourceNames));
                m.put("functions", result.functions);
                m.put("classes", result.classes);
                m.put("reloadCount", result.reloadCount);
                return m;
            } catch (Exception e) {
                lastError = describe(e);
                throw e;
            }
        }
    }

    /** 加载目录并立即运行 main，返回加载摘要与执行结果。 */
    public Map<String, Object> executeDirectory(Path dir) throws IOException {
        Map<String, Object> loaded = loadDirectory(dir);
        Map<String, Object> executed = run();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("loaded", loaded);
        result.put("result", executed);
        return result;
    }

    /** 项目类路径规格：PROJECT（目录或 .zpak/.zip）+ DEPENDENCY（只读）+ 内嵌 STDLIB。 */
    public static final class ClasspathSpec {
        public final Path project;
        public final List<Path> libraries = new ArrayList<>();
        public String owner = "";
        public boolean failOnDuplicate = true;

        public ClasspathSpec(Path project) {
            if (project == null) throw new IllegalArgumentException("项目路径不能为空");
            this.project = project;
        }

        public static ClasspathSpec of(Path project) { return new ClasspathSpec(project); }
        public ClasspathSpec lib(Path path) { libraries.add(path); return this; }
        public ClasspathSpec owner(String owner) { this.owner = owner == null ? "" : owner; return this; }
        public ClasspathSpec failOnDuplicate(boolean value) { this.failOnDuplicate = value; return this; }
    }

    /**
     * 按有序类路径全量加载项目（目录或 .zpak/.zip）与只读依赖，再全量校验并注册项目自有类。
     * 任一环节失败（冲突、哈希不符、路径穿越、Parser + Sema 校验失败）拒绝启动，不改现有状态。
     */
    public Map<String, Object> startProject(ClasspathSpec spec) throws IOException {
        synchronized (lock) {
            if (spec == null) throw new IllegalArgumentException("项目规格不能为空");
            Classpath cp = new Classpath().failOnDuplicate(spec.failOnDuplicate);
            cp.add(ClasspathEntry.project(spec.project));
            for (Path lib : spec.libraries) cp.add(ClasspathEntry.dependency(lib));
            cp.add(ClasspathEntry.embeddedStandard());
            ZClassLoader loader = new ZClassLoader();
            ClassIndex index = loader.index(cp);
            LoadUnit unit = loader.loadProject(ClasspathEntry.project(spec.project), index);

            ZEngine engine = ZEngine.withStore(this::recordOutput, () -> ensureSqlEngine().store());
            engine.loadStandardLibrary();
            engine.withDependencyIndex(index);
            engine.loadLibrary(unit.library());
            List<String> sources = new ArrayList<>(unit.sourceTexts());
            List<String> names = new ArrayList<>(unit.sourceNames());
            if (!hasMain(sources)) {
                sources.add("public static void main() {}\n");
                names.add("<no-main>");
            }
            LoadResult result = engine.loadSources(sources, names);

            List<ClassDef> defs = new ArrayList<>();
            for (ClassSource src : unit.ofOrigin(ClasspathEntry.Origin.APP)) {
                if (!src.hasSource()) continue;
                for (Map.Entry<String, String> e : SourceClasses.extract(src.source).entrySet()) {
                    ClassDef def = SqlEngine.fromSource(e.getKey(), e.getValue());
                    def.sourceHash = src.sourceHash;
                    defs.add(def);
                }
            }
            ensureSqlEngine().installProjectClasses(defs, spec.owner, engine.externalSignatures());

            zEngine = engine;
            projectSources = new ArrayList<>(sources);
            dependencyIndex = index;
            loadedSource = "项目全量加载: " + spec.project.toAbsolutePath().normalize();
            loadedSourceNames = new ArrayList<>(unit.sourceNames());
            loadResult = result;
            lastError = null;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("loaded", true);
            m.put("project", spec.project.toAbsolutePath().normalize().toString());
            m.put("owner", spec.owner);
            m.put("classpath", cp.byPriority().stream().map(Object::toString).collect(Collectors.toList()));
            m.put("loadUnit", unit.summary());
            m.put("dependencyIndex", index.summary());
            m.put("registeredClasses", defs.size());
            m.put("functions", result.functions);
            m.put("classes", result.classes);
            return m;
        }
    }

    private static boolean hasMain(List<String> sources) {
        for (String text : sources) {
            for (Ast.MethodDecl m : Parser.parse(text).functions) {
                if ("main".equals(m.name)) return true;
            }
        }
        return false;
    }

    /**
     * 卸载无存活对象引用的运行时依赖类。
     * 依据统一对象表中的存活实例判定，项目源码类始终常驻不受影响。
     */
    public Map<String, Object> unloadUnusedDependencies() {
        synchronized (lock) {
            ZEngine engine = zEngine;
            if (engine == null) return java.util.Collections.emptyMap();
            engine.collect();
            Set<String> live = new java.util.LinkedHashSet<>();
            for (z.runtime.ZObject obj : ensureSqlEngine().store().all()) live.add(obj.className);
            int removed = engine.unloadUnusedDependencies(live);
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("unloaded", removed);
            m.put("dependencyCache", engine.dependencySummary());
            return m;
        }
    }

    /** 当前依赖索引与按需装载缓存摘要。 */
    public Map<String, Object> dependencyCache() {
        ZEngine engine = zEngine;
        return engine == null ? java.util.Collections.emptyMap() : engine.dependencySummary();
    }

    /** 从 Catalog 单向导出项目自有类源码树（默认不含依赖与标准库）。 */
    public Map<String, Object> exportProject(Path dest, boolean includeData, boolean overwrite) throws IOException {
        synchronized (lock) {
            SqlEngine engine = ensureSqlEngine();
            Path out = engine.exportProject(dest, includeData, overwrite);
            List<String> own = new ArrayList<>();
            for (ClassDef def : engine.catalog().all()) {
                if (def.origin == ClassDef.Origin.USER && !def.readonly) own.add(def.name);
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("exported", true);
            m.put("destination", out.toString());
            m.put("classes", own);
            return m;
        }
    }

    private void ensureEngine() {
        if (zEngine == null) {
            ZEngine engine = ZEngine.withStore(this::recordOutput, () -> ensureSqlEngine().store());
            try { engine.loadStandardLibrary(); } catch (IOException e) { throw new IllegalStateException(e); }
            LoadResult result = engine.loadSource(catalogSourcePrefix(DEFAULT_SOURCE), "<default>");
            zEngine = engine;
            loadedSource = DEFAULT_SOURCE;
            loadedSourceNames = new ArrayList<>(engine.loadedSourceNames());
            loadResult = result;
        }
    }

    /** SQL 建的类对源码可见：渲染成 Z 源码拼在用户程序前面；同名类以用户源码为准。 */
    private String catalogSourcePrefix(String userSource) {
        Catalog catalog = ensureSqlEngine().catalog();
        if (catalog == null || catalog.size() == 0) return userSource;
        StringBuilder sb = new StringBuilder();
        for (ClassDef def : catalog.all()) {
            if (declaresClass(userSource, def.name)) continue;
            sb.append(SchemaSource.renderClass(def)).append('\n');
        }
        return sb.length() == 0 ? userSource : sb.append(userSource).toString();
    }

    private static boolean declaresClass(String source, String name) {
        return Pattern.compile("\\bclass\\s+" + Pattern.quote(name) + "\\b")
                .matcher(source).find();
    }

    // ==================== SQL 数据平面 ====================

    /** 在统一 shell 会话中执行 Z 输入；会话缓冲与 SQL 数据平面共享同一 ObjectStore。 */
    public Map<String, Object> shell(String input) {
        synchronized (lock) {
            SqlEngine engine = ensureSqlEngine();
            if (shell == null) shell = new ZShell(engine, this::recordOutput);
            output.clear();
            boolean active = shell.execute(input == null ? "" : input);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("output", new ArrayList<>(output));
            m.put("active", active);
            return m;
        }
    }

    /** 当前会话 REPL 全局变量快照，供宿主展示全局环境。 */
    public Map<String, String> shellVariables() {
        synchronized (lock) {
            return shell == null ? Collections.emptyMap() : shell.variables();
        }
    }

    public List<Map<String, Object>> sql(String command) {
        synchronized (lock) {
            if (command == null || command.trim().isEmpty()) throw new IllegalArgumentException("SQL 为空");
            SqlEngine engine = ensureSqlEngine();
            List<Map<String, Object>> result = new ArrayList<>();
            boolean ddlChanged = false;
            for (String statement : SqlStatements.split(command)) {
                String stmt = statement.trim();
                if (stmt.isEmpty()) continue;
                if (stmt.equalsIgnoreCase("EXIT")) {
                    result.add(exitResult(stmt));
                    continue;
                }
                Matcher creating = CREATE_CLASS.matcher(stmt);
                if (creating.find() && classLimit.get() > 0
                        && !engine.catalog().has(creating.group(1))
                        && engine.catalog().size() >= classLimit.get()) {
                    result.add(limitResult(stmt));
                    continue;
                }
                SqlResult r = engine.sql(stmt);
                result.add(toMap(stmt, r));
                addHistory(stmt, r);
                addExecution("sql", stmt, r.ok(), r.ok() ? r.message : r.error);
                addSqlLog(stmt, r);
                if (r.ok() && isDefinitionChange(stmt)) ddlChanged = true;
            }
            if (ddlChanged) syncEngineView();
            return result;
        }
    }

    private static boolean isDefinitionChange(String stmt) {
        return Pattern.compile("(?is)^\\s*(?:CREATE|ALTER|DROP)\\s+(?:OR\\s+REPLACE\\s+)?CLASS\\b")
                .matcher(stmt).find();
    }

    /** SQL 改类后重建源码执行视图，使 runMain 立即看到最新项目类（共享同一 ObjectStore）。 */
    private void syncEngineView() {
        ZEngine previous = zEngine;
        if (previous == null) return;
        try {
            List<String> merged = mergeProjectSources(projectSources, ensureSqlEngine().catalog());
            ZEngine engine = ZEngine.withStore(this::recordOutput, () -> ensureSqlEngine().store());
            engine.loadStandardLibrary();
            if (dependencyIndex != null) engine.withDependencyIndex(dependencyIndex);
            engine.loadLibrary(previous.library());
            engine.loadSources(merged, merged.stream().map(s -> "<catalog>").collect(Collectors.toList()));
            zEngine = engine;
            loadResult = null;
        } catch (Exception e) {
            lastError = describe(e);
            lastRunResult = "ERROR";
        }
    }

    /** 用 Catalog 中当前 USER 类替换项目源码里的同名类声明，并追加新增类。 */
    private static List<String> mergeProjectSources(List<String> base, Catalog catalog) {
        Map<String, String> rendered = new LinkedHashMap<>();
        for (ClassDef def : catalog.all()) {
            if (def.origin == ClassDef.Origin.USER && !def.readonly) {
                rendered.put(def.name, SchemaSource.renderClass(def));
            }
        }
        List<String> merged = new ArrayList<>();
        if (base != null) {
            for (String src : base) {
                String stripped = ZClassLoader.stripClasses(src, rendered::containsKey);
                if (stripped != null && !stripped.trim().isEmpty()) merged.add(stripped);
            }
        }
        for (String src : rendered.values()) merged.add(src);
        boolean hasMain = false;
        for (String src : merged) {
            for (Ast.MethodDecl m : Parser.parse(src).functions) if ("main".equals(m.name)) hasMain = true;
        }
        if (!hasMain) merged.add("public static void main() {}\n");
        return merged;
    }

    private static Map<String, Object> exitResult(String stmt) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("command", stmt);
        m.put("status", "OK");
        m.put("message", "EXIT（宿主会话忽略）");
        m.put("error", null);
        m.put("rows", new ArrayList<>());
        return m;
    }

    private Map<String, Object> limitResult(String stmt) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("command", stmt);
        m.put("status", "LIMIT");
        m.put("message", null);
        m.put("error", "类数量已达上限 " + classLimit.get() + "（0 表示不限）");
        m.put("rows", new ArrayList<>());
        return m;
    }

    private static Map<String, Object> toMap(String stmt, SqlResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", r.ok());
        m.put("command", stmt);
        m.put("status", r.status.name());
        m.put("message", r.message);
        m.put("error", r.error);
        m.put("rows", r.rows);
        return m;
    }

    private void addHistory(String stmt, SqlResult r) {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("sql", stmt);
        h.put("ok", r.ok());
        h.put("status", r.status.name());
        h.put("message", r.message);
        h.put("error", r.error);
        if (r.rows != null && !r.rows.isEmpty()) {
            List<Map<String, Object>> brief = new ArrayList<>();
            for (int i = 0; i < r.rows.size() && i < 8; i++) brief.add(r.rows.get(i));
            h.put("rows", brief);
        }
        h.put("at", System.currentTimeMillis());
        history.add(h);
        while (history.size() > 50) history.remove(0);
    }

    private void addExecution(String kind, String command, boolean ok, Object detail) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("at", System.currentTimeMillis());
        e.put("kind", kind);
        e.put("command", command);
        e.put("ok", ok);
        e.put("detail", detail == null ? null : String.valueOf(detail));
        executions.add(e);
        while (executions.size() > 50) executions.remove(0);
        addLogLocked(ok ? "exec" : "error",
                kind + " " + command + " -> " + (ok ? "OK" : "ERR")
                        + (detail == null ? "" : " " + detail));
    }

    /** 记录一条 SQL 执行日志（成功也记录，含返回行摘要），与通用运行日志分开存放。 */
    private void addSqlLog(String stmt, SqlResult r) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("at", System.currentTimeMillis());
        entry.put("command", stmt);
        entry.put("ok", r.ok());
        entry.put("status", r.status.name());
        entry.put("detail", r.ok() ? (r.message == null ? "" : r.message) : r.error);
        int rows = r.rows == null ? 0 : r.rows.size();
        entry.put("rows", rows);
        entry.put("result", briefRows(r.rows));
        sqlLogs.add(entry);
        while (sqlLogs.size() > RUNTIME_LOG_CAP) sqlLogs.remove(0);
    }

    /** 把返回行压成日志文本（最多 8 行），避免大结果集撑爆运行态快照。 */
    private static String briefRows(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.size() && i < 8; i++) {
            if (i > 0) sb.append('\n');
            sb.append(rows.get(i));
        }
        if (rows.size() > 8) sb.append("\n... 共 ").append(rows.size()).append(" 行");
        return sb.toString();
    }

    /** 宿主/Web 写入一条 SQL 执行日志（如代码页目录加载/建类摘要），统一进底部 SQL 日志页签。 */
    public void logSql(String command, boolean ok, String detail) {
        synchronized (lock) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("at", System.currentTimeMillis());
            entry.put("command", command);
            entry.put("ok", ok);
            entry.put("status", ok ? "OK" : "ERR");
            entry.put("detail", detail);
            entry.put("rows", 0);
            entry.put("result", "");
            sqlLogs.add(entry);
            while (sqlLogs.size() > RUNTIME_LOG_CAP) sqlLogs.remove(0);
        }
    }

    /** 宿主或 Web 层写入一条运行日志（不是源码输出）。 */
    public void log(String kind, String message) {
        synchronized (lock) {
            addLogLocked(kind, message);
        }
    }

    private void recordOutput(String line) {
        synchronized (lock) {
            output.add(line);
            addLogLocked("source", line);
        }
    }

    private void recordSqlOutput(String line) {
        log("sql", line);
    }

    private void addLogLocked(String kind, String message) {
        if (message == null || message.trim().isEmpty()) return;
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("at", System.currentTimeMillis());
        entry.put("kind", kind == null ? "info" : kind);
        entry.put("message", message);
        logs.add(entry);
        while (logs.size() > RUNTIME_LOG_CAP) logs.remove(0);
    }

    public List<Map<String, Object>> history() {
        synchronized (lock) {
            return new ArrayList<>(history);
        }
    }

    public Map<String, Object> setClassLimit(int limit) {
        synchronized (lock) {
            int value = limit < 0 ? 0 : limit;
            classLimit.set(value);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("classLimit", value);
            m.put("classCount", sqlEngine == null ? 0 : sqlEngine.catalog().size());
            return m;
        }
    }

    public Map<String, Object> checkpoint() {
        synchronized (lock) {
            SqlResult r = ensureSqlEngine().sql("CHECKPOINT;");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", r.ok());
            m.put("message", r.message);
            m.put("error", r.error);
            return m;
        }
    }

    private SqlEngine ensureSqlEngine() {
        if (sqlEngine == null) {
            try {
                Files.createDirectories(runtimeDir);
                sqlEngine = SqlEngine.open(runtimeDir, this::recordSqlOutput);
            } catch (IOException e) {
                throw new IllegalStateException("打开 Z SQL 运行目录失败: " + runtimeDir, e);
            }
        }
        return sqlEngine;
    }

    /**
     * 供源码内置 count(ClassName) 调用：返回统一数据平面中该类的实例数。
     * 计数源是实时查询，因此循环运行每轮都能拿到上一轮已发布的对象总量。
     */
    private int instanceCount(String className) {
        synchronized (lock) {
            return ensureSqlEngine().store().count(className);
        }
    }

    // ==================== 运行态快照 ====================

    public Map<String, Object> runtimeSnapshot() {
        synchronized (lock) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("at", System.currentTimeMillis());
            m.put("sourceEngine", sourceRuntime());
            m.put("sqlEngine", sqlRuntime());
            m.put("directories", directories());
            m.put("executions", tailMaps(executions, 20));
            m.put("sqlLogs", tailMaps(sqlLogs, SNAPSHOT_LOG_CAP));
            m.put("logs", tailMaps(logs, SNAPSHOT_LOG_CAP));
            return m;
        }
    }

    /**
     * 完整堆关系图快照：类节点 + 全部对象节点 + 类型引用边 + 实例归属边 + 对象引用边。
     * 与 runtimeSnapshot 不同，这里不对实例/日志做截断，供「关系图」一次性渲染真相图。
     */
    public Map<String, Object> graphSnapshot() {
        synchronized (lock) {
            Map<String, Object> m = new LinkedHashMap<>();
            List<Map<String, Object>> nodes = new ArrayList<>();
            List<Map<String, Object>> edges = new ArrayList<>();
            if (sqlEngine == null) {
                m.put("at", System.currentTimeMillis());
                m.put("nodes", nodes);
                m.put("edges", edges);
                m.put("classCount", 0);
                m.put("objectCount", 0);
                return m;
            }
            Catalog catalog = sqlEngine.catalog();
            ObjectStore store = sqlEngine.store();

            for (String name : catalog.names()) {
                ClassDef def = catalog.get(name);
                List<String> fields = new ArrayList<>();
                for (ClassDef.FieldDef f : def.fields) fields.add(f.name + " : " + displayType(f.type));
                List<String> methods = new ArrayList<>();
                for (ClassDef.MethodDef d : def.methods) methods.add(d.name + d.descriptor);

                Map<String, Object> n = new LinkedHashMap<>();
                n.put("id", "class:" + name);
                n.put("kind", "class");
                n.put("label", name);
                n.put("name", name);
                n.put("version", def.version);
                n.put("fields", fields);
                n.put("methods", methods);
                n.put("instances", store.ofClass(name).size());
                n.put("ddl", SchemaSource.renderClassDdl(def));
                nodes.add(n);

                for (ClassDef.FieldDef f : def.fields) {
                    if (f.type.isReference() && f.type.className != null) {
                        Map<String, Object> e = new LinkedHashMap<>();
                        e.put("id", "type:" + name + ":" + f.name);
                        e.put("kind", "type");
                        e.put("from", "class:" + name);
                        e.put("to", "class:" + f.type.className);
                        e.put("label", f.name);
                        edges.add(e);
                    }
                }
            }

            // 内置 String 类：只要对象表中存在字符串实例就展示，标注 builtin 供前端折叠。
            int stringCount = store.count("String");
            if (stringCount > 0) {
                Map<String, Object> n = new LinkedHashMap<>();
                n.put("id", "class:String");
                n.put("kind", "class");
                n.put("label", "String");
                n.put("name", "String");
                n.put("builtin", true);
                n.put("version", 1);
                n.put("fields", new ArrayList<String>());
                n.put("methods", new ArrayList<>(Arrays.asList("length()", "charAt(int)",
                        "substring(int,int)", "equals(String)", "isEmpty()",
                        "indexOf(String)", "concat(String)", "parseInt()", "toString()")));
                n.put("instances", stringCount);
                n.put("ddl", "");
                nodes.add(n);
            }

            int objectCount = 0;
            List<String> objectClasses = new ArrayList<>(catalog.names());
            if (stringCount > 0) objectClasses.add("String");
            for (String name : objectClasses) {
                for (ZObject obj : store.ofClass(name)) {
                    objectCount++;
                    String oid = "@" + obj.oid;
                    Map<String, String> values = new LinkedHashMap<>();
                    for (Map.Entry<String, Object> entry : obj.fields.entrySet()) {
                        Object value = entry.getValue();
                        if (value instanceof ZObject) {
                            ZObject ref = (ZObject) value;
                            values.put(entry.getKey(), "@" + ref.oid);
                            Map<String, Object> e = new LinkedHashMap<>();
                            e.put("id", "ref:" + oid + ":" + entry.getKey());
                            e.put("kind", "heap");
                            e.put("from", "oid:" + oid);
                            e.put("to", "oid:@" + ref.oid);
                            e.put("label", entry.getKey());
                            e.put("targetClass", ref.className);
                            edges.add(e);
                        } else {
                            values.put(entry.getKey(), Values.print(value));
                        }
                    }
                    Map<String, Object> on = new LinkedHashMap<>();
                    on.put("id", "oid:" + oid);
                    on.put("kind", "object");
                    on.put("label", oid);
                    on.put("oid", oid);
                    on.put("className", name);
                    if (obj instanceof z.runtime.ZString) {
                        on.put("builtin", true);
                        on.put("label", oid + " " + ((z.runtime.ZString) obj).value());
                        values.put("value", ((z.runtime.ZString) obj).value());
                    }
                    on.put("values", values);
                    nodes.add(on);

                    Map<String, Object> own = new LinkedHashMap<>();
                    own.put("id", "own:" + oid);
                    own.put("kind", "own");
                    own.put("from", "class:" + name);
                    own.put("to", "oid:" + oid);
                    own.put("label", "实例");
                    edges.add(own);
                }
            }

            m.put("at", System.currentTimeMillis());
            m.put("nodes", nodes);
            m.put("edges", edges);
            m.put("classCount", catalog.size());
            m.put("objectCount", objectCount);
            return m;
        }
    }

    private Map<String, Object> sourceEngineStatus() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("loaded", zEngine != null);
        m.put("sourceLength", loadedSource == null ? 0 : loadedSource.length());
        m.put("functions", loadResult == null ? 0 : loadResult.functions);
        m.put("classes", loadResult == null ? 0 : loadResult.classes);
        m.put("reloadCount", loadResult == null ? 0 : loadResult.reloadCount);
        m.put("lastRun", lastRunResult);
        m.put("lastError", lastError);
        return m;
    }

    private Map<String, Object> sqlEngineStatus() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("open", sqlEngine != null);
        m.put("runtimeDir", runtimeDir.toString());
        m.put("classCount", sqlEngine == null ? 0 : sqlEngine.catalog().size());
        m.put("objectCount", sqlEngine == null ? 0 : sqlEngine.store().all().size());
        m.put("classLimit", classLimit.get());
        m.put("history", new ArrayList<>(history));
        return m;
    }

    private Map<String, Object> sourceRuntime() {
        Map<String, Object> m = new LinkedHashMap<>();
        boolean loaded = zEngine != null;
        m.put("loaded", loaded);
        m.put("sourceLength", loadedSource == null ? 0 : loadedSource.length());
        m.put("sourceFiles", new ArrayList<>(loadedSourceNames));
        m.put("classNames", loaded ? zEngine.loadedClasses() : new ArrayList<>());
        m.put("functionNames", loaded ? zEngine.loadedFunctions() : new ArrayList<>());
        m.put("classes", loadResult == null ? 0 : loadResult.classes);
        m.put("functions", loadResult == null ? 0 : loadResult.functions);
        m.put("reloadCount", loadResult == null ? 0 : loadResult.reloadCount);
        m.put("liveObjects", loaded ? zEngine.liveCount() : 0);
        m.put("gcCount", loaded ? zEngine.gcCount() : 0);
        m.put("maxCallDepth", loaded ? zEngine.maxCallDepth() : 0);
        m.put("lastRun", lastRunResult);
        m.put("lastError", lastError);
        m.put("output", tail(output, SNAPSHOT_LOG_CAP));
        return m;
    }

    private Map<String, Object> sqlRuntime() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("open", sqlEngine != null);
        m.put("runtimeDir", runtimeDir.toString());
        m.put("classLimit", classLimit.get());
        if (sqlEngine == null) {
            m.put("classCount", 0);
            m.put("objectCount", 0);
            m.put("classes", new ArrayList<>());
            return m;
        }
        Catalog catalog = sqlEngine.catalog();
        ObjectStore store = sqlEngine.store();
        List<Map<String, Object>> classes = new ArrayList<>();
        int total = 0;
        for (String name : catalog.names()) {
            ClassDef def = catalog.get(name);
            total += store.ofClass(name).size();
            classes.add(classDetail(def, catalog, store));
        }
        int stringCount = store.count("String");
        if (stringCount > 0) {
            total += stringCount;
            Map<String, Object> builtin = new LinkedHashMap<>();
            builtin.put("name", "String");
            builtin.put("builtin", true);
            builtin.put("version", 1);
            builtin.put("fieldCount", 0);
            builtin.put("methodCount", 9);
            builtin.put("instances", stringCount);
            builtin.put("ddl", "");
            builtin.put("source", "");
            builtin.put("fields", new ArrayList<>());
            builtin.put("methods", new ArrayList<>());
            builtin.put("objects", new ArrayList<>());
            builtin.put("references", new LinkedHashMap<>());
            classes.add(builtin);
        }
        m.put("classCount", catalog.size());
        m.put("objectCount", total);
        m.put("classes", classes);
        m.put("logSeq", sqlEngine.logSeq());
        m.put("history", tailMaps(history, 10));
        return m;
    }

    /** 类详情：字段、方法、实例、DDL 与引用关系，供中间面板和弹窗编辑使用。 */
    private Map<String, Object> classDetail(ClassDef def, Catalog catalog, ObjectStore store) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("name", def.name);
        c.put("version", def.version);
        c.put("owner", def.owner);
        c.put("module", def.module);
        c.put("origin", def.origin.name());
        c.put("readonly", def.readonly);
        c.put("sourceHash", def.sourceHash);
        c.put("fieldCount", def.fields.size());
        c.put("methodCount", def.methods.size());
        c.put("ddl", SchemaSource.renderClassDdl(def));
        c.put("source", SchemaSource.renderClass(def));

        List<Map<String, Object>> fields = new ArrayList<>();
        for (ClassDef.FieldDef f : def.fields) {
            Map<String, Object> fm = new LinkedHashMap<>();
            fm.put("name", f.name);
            fm.put("type", displayType(f.type));
            fm.put("default", Values.print(f.defaultValue));
            fm.put("slot", f.slot);
            fm.put("reference", f.type.isReference() && f.type.className != null ? f.type.className : null);
            fields.add(fm);
        }
        c.put("fields", fields);

        List<Map<String, Object>> methods = new ArrayList<>();
        for (ClassDef.MethodDef m : def.methods) {
            Map<String, Object> mm = new LinkedHashMap<>();
            mm.put("name", m.name);
            mm.put("descriptor", m.descriptor);
            mm.put("source", m.source);
            methods.add(mm);
        }
        c.put("methods", methods);

        List<ZObject> objects = store.ofClass(def.name);
        List<Map<String, Object>> instances = new ArrayList<>();
        List<Map<String, Object>> objectRefs = new ArrayList<>();
        for (int i = 0; i < objects.size() && i < SNAPSHOT_INSTANCE_CAP; i++) {
            ZObject obj = objects.get(i);
            Map<String, Object> om = new LinkedHashMap<>();
            om.put("oid", "@" + obj.oid);
            Map<String, String> values = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : obj.fields.entrySet()) {
                Object value = e.getValue();
                if (value instanceof ZObject) {
                    ZObject ref = (ZObject) value;
                    values.put(e.getKey(), "@" + ref.oid);
                    Map<String, Object> rm = new LinkedHashMap<>();
                    rm.put("oid", "@" + obj.oid);
                    rm.put("field", e.getKey());
                    rm.put("target", "@" + ref.oid);
                    rm.put("targetClass", ref.className);
                    objectRefs.add(rm);
                } else {
                    values.put(e.getKey(), Values.print(value));
                }
            }
            om.put("values", values);
            instances.add(om);
        }
        c.put("objects", instances);
        c.put("instances", objects.size());
        c.put("truncated", objects.size() > SNAPSHOT_INSTANCE_CAP);

        List<Map<String, Object>> outgoing = new ArrayList<>();
        for (ClassDef.FieldDef f : def.fields) {
            if (f.type.isReference() && f.type.className != null) {
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("field", f.name);
                ref.put("target", f.type.className);
                outgoing.add(ref);
            }
        }
        List<Map<String, Object>> incoming = new ArrayList<>();
        for (String otherName : catalog.names()) {
            if (otherName.equals(def.name)) continue;
            ClassDef other = catalog.get(otherName);
            for (ClassDef.FieldDef f : other.fields) {
                if (f.type.isReference() && def.name.equals(f.type.className)) {
                    Map<String, Object> ref = new LinkedHashMap<>();
                    ref.put("class", otherName);
                    ref.put("field", f.name);
                    incoming.add(ref);
                }
            }
        }
        Map<String, Object> references = new LinkedHashMap<>();
        references.put("typeOut", outgoing);
        references.put("typeIn", incoming);
        references.put("objectRefs", objectRefs);
        c.put("references", references);
        return c;
    }

    private static String displayType(z.lang.ZType type) {
        return type.isReference() && type.className != null ? type.className : type.toString();
    }

    /** 运行态目录树：已加载源码 + 实际持久化运行目录。 */
    private Map<String, Object> directories() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", sourceDirectory());
        m.put("runtime", directoryTree(runtimeDir, runtimeDir.getFileName() == null
                ? "runtime" : runtimeDir.getFileName().toString()));
        return m;
    }

    private Map<String, Object> sourceDirectory() {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("name", "<loaded-sources>");
        node.put("type", "dir");
        node.put("path", "<host>");
        List<Map<String, Object>> children = new ArrayList<>();
        for (String name : loadedSourceNames) {
            Map<String, Object> child = new LinkedHashMap<>();
            child.put("name", name);
            child.put("type", "source");
            child.put("path", name);
            child.put("size", 0);
            children.add(child);
        }
        node.put("children", children);
        node.put("truncated", false);
        return node;
    }

    private Map<String, Object> directoryTree(Path root, String label) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("name", label);
        node.put("type", "dir");
        node.put("path", root.toString());
        List<Map<String, Object>> children = new ArrayList<>();
        node.put("children", children);
        if (!Files.isDirectory(root)) {
            node.put("error", "目录不存在");
            node.put("truncated", false);
            return node;
        }
        List<Path> paths;
        try (Stream<Path> stream = Files.walk(root)) {
            paths = stream.filter(p -> !p.equals(root))
                    .sorted(Comparator.comparing(Path::toString))
                    .collect(Collectors.toList());
        } catch (IOException e) {
            node.put("error", e.getMessage());
            node.put("truncated", false);
            return node;
        }
        int cap = 150;
        for (int i = 0; i < Math.min(paths.size(), cap); i++) {
            Path path = paths.get(i);
            Map<String, Object> child = new LinkedHashMap<>();
            child.put("name", root.relativize(path).toString().replace('\\', '/'));
            child.put("type", Files.isDirectory(path) ? "dir" : "file");
            child.put("path", path.toString());
            long size = 0;
            if (Files.isRegularFile(path)) {
                try {
                    size = Files.size(path);
                } catch (IOException ignored) {
                    size = 0;
                }
            }
            child.put("size", size);
            children.add(child);
        }
        node.put("truncated", paths.size() > cap);
        return node;
    }

    private static <T> List<T> tail(List<T> src, int n) {
        int from = Math.max(0, src.size() - n);
        return new ArrayList<>(src.subList(from, src.size()));
    }

    private static List<Map<String, Object>> tailMaps(List<Map<String, Object>> src, int n) {
        return tail(src, n);
    }

    private static String describe(Throwable e) {
        StringBuilder sb = new StringBuilder();
        sb.append(e.getClass().getSimpleName());
        if (e.getMessage() != null) sb.append(": ").append(e.getMessage());
        Throwable cause = e.getCause();
        if (cause != null && cause != e && cause.getMessage() != null) {
            sb.append(" <- ").append(cause.getClass().getSimpleName()).append(": ").append(cause.getMessage());
        }
        return sb.toString();
    }
}
