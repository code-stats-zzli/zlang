package z.db.data.engine;

import z.lang.Parser;
import z.lang.ast.Ast;
import z.runtime.Interpreter;
import z.runtime.Values;
import z.runtime.ZObject;
import z.db.data.sql.SqlAst;
import z.db.data.sql.SqlParser;
import z.db.data.store.Catalog;
import z.db.data.store.CommandLog;
import z.db.data.store.ClassDef;
import z.db.data.store.ObjectStore;
import z.db.data.store.RuntimeDirectory;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.function.Consumer;

/**
 * SQL 数据平面门面。
 *
 * <p>设计要点：</p>
 * <ul>
 *   <li>类与对象像数据一样 CRUD；类定义以结构化 ClassDef 为事实源。</li>
 *   <li>每次 DDL 后把全部类渲染成 Z2 源码，交给 Parser + Sema 校验，失败则回滚。</li>
 *   <li>命令在事务副本上执行，成功后写 WAL 再原子安装，失败命令不入日志。</li>
 *   <li>CALL 复用 Z2 Interpreter 执行实例方法，直接修改对象字段。</li>
 *   <li>RUN 是执行入口：单实例 CALL 之外的「批量跑类」与「跑一段程序」。</li>
 * </ul>
 */
public final class SqlEngine {
    public static final String RESERVED_PREFIX = "z.std.";
    private final RuntimeDirectory dir;
    private Catalog catalog;
    private ObjectStore store;
    private long logSeq;
    private boolean inTransaction;
    private Catalog txCatalog;
    private ObjectStore txStore;
    private final List<String> txCommands = new ArrayList<>();
    private final Consumer<String> out;
    /** 只读外部依赖签名（按包路径按需解析），供项目类与 SQL DDL 全量校验。 */
    private List<Ast.ClassDecl> externalSignatures = Collections.emptyList();

    private SqlEngine(RuntimeDirectory dir, Consumer<String> out) {
        this.dir = dir;
        this.out = out == null ? line -> {} : out;
    }

    /** 打开运行目录并从快照 + 日志恢复。 */
    public static SqlEngine open(Path directory, Consumer<String> out) throws IOException {
        SqlEngine engine = new SqlEngine(new RuntimeDirectory(directory), out);
        RuntimeDirectory.Restored restored = engine.dir.open();
        engine.catalog = restored.catalog;
        engine.store = restored.store;
        engine.logSeq = restored.lastSeq;
        // 重放快照之后的命令（不写日志），恢复事件溯源的最终状态。
        // 事务控制命令不参与重放：事务内的变更已逐条写入日志，逐条 apply 即可，
        // 这样也兼容早期版本的 COMMIT 记录。
        for (String normalized : restored.replay) {
            if (isControlCommand(normalized)) continue;
            engine.exec(normalized, false);
        }
        return engine;
    }

    private static boolean isControlCommand(String normalized) {
        String s = normalized.trim().toUpperCase(java.util.Locale.ROOT);
        return s.equals("BEGIN") || s.equals("COMMIT") || s.equals("ROLLBACK")
                || s.equals("CHECKPOINT");
    }

    public static SqlEngine open(Path directory) throws IOException {
        return open(directory, null);
    }

    /** 纯内存打开：类定义、对象、WAL 与快照全部保存在 JVM 内存，不创建任何文件。 */
    public static SqlEngine openInMemory(Consumer<String> out) throws IOException {
        SqlEngine engine = new SqlEngine(new RuntimeDirectory(Paths.get("."), false), out);
        engine.catalog = new Catalog();
        engine.store = new ObjectStore();
        engine.logSeq = 0;
        return engine;
    }

    public static SqlEngine openInMemory() throws IOException {
        return openInMemory(null);
    }

    public Catalog catalog() { return activeCatalog(); }
    public ObjectStore store() { return activeStore(); }
    public long logSeq() { return logSeq; }
    public RuntimeDirectory directory() { return dir; }

    /** 注册只读外部依赖签名（例如导入的 Java 8 jar 类），供 SQL DDL 全量校验与引用。 */
    public synchronized void setExternalSignatures(List<Ast.ClassDecl> signatures) {
        this.externalSignatures = signatures == null
                ? Collections.emptyList() : new ArrayList<>(signatures);
    }

    public synchronized List<Ast.ClassDecl> externalSignatures() {
        return Collections.unmodifiableList(externalSignatures);
    }

    /** 显式写整状态快照（供嵌入式门面关闭时落盘）。 */
    public synchronized void checkpoint() throws IOException {
        dir.checkpoint(catalog, store, logSeq);
    }

    /**
     * 全量加载项目自有类：先在副本上装配并做全量 Parser + Sema 校验，
     * 全部通过才原子安装并落盘；任一失败不改变现有 Catalog 与 .zrun。
     */
    public synchronized void installProjectClasses(List<ClassDef> defs, String owner) throws IOException {
        installProjectClasses(defs, owner, Collections.emptyList());
    }

    /** 全量加载项目自有类，并注入按包路径按需解析的依赖签名供全量校验。 */
    public synchronized void installProjectClasses(List<ClassDef> defs, String owner,
                                                   List<Ast.ClassDecl> externalSignatures) throws IOException {
        if (inTransaction) throw new IllegalStateException("事务中不能全量加载项目");
        this.externalSignatures = externalSignatures == null
                ? Collections.emptyList() : new ArrayList<>(externalSignatures);
        if (defs == null || defs.isEmpty()) return;
        Catalog next = catalog.copy();
        for (ClassDef src : defs) {
            ClassDef copy = src.copy();
            copy.owner = owner == null ? "" : owner;
            copy.module = "";
            copy.origin = ClassDef.Origin.USER;
            copy.readonly = false;
            copy.version = next.has(copy.name) ? next.get(copy.name).version + 1 : Math.max(1, copy.version);
            next.putUser(copy);
        }
        validateAll(next, null);
        catalog = next;
        dir.persist(catalog, store, logSeq);
    }

    /** 从 Z 类源码解析结构化 ClassDef（供项目全量加载复用）。 */
    public static ClassDef fromSource(String expectedName, String source) {
        return buildFromSource(expectedName, source);
    }

    /** 单向导出项目自有类源码树（不写 WAL、不改 Catalog）。 */
    public synchronized Path exportProject(Path dest, boolean includeData, boolean overwrite) throws IOException {
        return ProjectExporter.export(activeCatalog(), activeStore(), dest, includeData, overwrite);
    }

    private Catalog activeCatalog() { return inTransaction ? txCatalog : catalog; }
    private ObjectStore activeStore() { return inTransaction ? txStore : store; }

    /** 执行一条 SQL，返回结构化结果。成功命令写 WAL，失败命令不写。 */
    public synchronized SqlResult sql(String command) {
        try {
            return exec(command, true);
        } catch (RuntimeException e) {
            return SqlResult.error(command, e.getMessage());
        }
    }

    private SqlResult exec(String command, boolean writeLog) {
        SqlAst.Command cmd = SqlParser.parseOne(command);
        String normalized = cmd.normalized;

        // 权限检查在任何变更（含事务副本）之前；失败不写 WAL、不污染活动事务。
        checkWritable(cmd, activeCatalog());

        // 事务控制命令特殊处理
        if (cmd instanceof SqlAst.Begin) return begin(normalized);
        if (cmd instanceof SqlAst.Commit) return commit(normalized, writeLog);
        if (cmd instanceof SqlAst.Rollback) return rollback(normalized);
        if (cmd instanceof SqlAst.Checkpoint) return checkpoint(normalized, writeLog);
        if (cmd instanceof SqlAst.Exit) return SqlResult.ok(normalized, "EXIT");

        SqlResult result;
        try {
            result = dispatch(cmd, activeCatalog(), activeStore(), normalized);
        } catch (RuntimeException e) {
            if (inTransaction) discardTransaction();
            throw e;
        }

        // 只有变更命令才进 WAL；只读命令不写日志。
        if (writeLog && isMutating(cmd)) {
            if (inTransaction) {
                // 事务内先暂存，COMMIT 成功才一起落盘
                txCommands.add(normalized);
            } else {
                appendLog(normalized);
            }
        }
        return result;
    }

    /** 类定义写入权限：保留命名空间与非 USER 只读类一律拒绝，CREATE OR REPLACE 不可绕过。 */
    private static void checkWritable(SqlAst.Command cmd, Catalog cat) {
        String target = null;
        if (cmd instanceof SqlAst.CreateClass) target = ((SqlAst.CreateClass) cmd).name;
        else if (cmd instanceof SqlAst.DropClass) target = ((SqlAst.DropClass) cmd).name;
        else if (cmd instanceof SqlAst.AlterClass) target = ((SqlAst.AlterClass) cmd).className;
        if (target == null) return;
        if (target.startsWith(RESERVED_PREFIX)) {
            throw new IllegalArgumentException("保留命名空间 " + RESERVED_PREFIX + " 不可用于用户类: " + target);
        }
        ClassDef def = cat.get(target);
        if (def != null && def.readonly) {
            throw new IllegalArgumentException("类 " + target + " 为只读（origin=" + def.origin + "）");
        }
    }

    /** 只读命令不入日志；CALL 会改对象字段，属于变更命令。 */
    private static boolean isMutating(SqlAst.Command cmd) {
        return cmd instanceof SqlAst.CreateClass || cmd instanceof SqlAst.DropClass
                || cmd instanceof SqlAst.AlterClass || cmd instanceof SqlAst.Insert
                || cmd instanceof SqlAst.Update || cmd instanceof SqlAst.Delete
                || cmd instanceof SqlAst.Call;
    }

    private void appendLog(String normalized) {
        try {
            logSeq = dir.log.append(normalized, maxVersion());
        } catch (IOException e) {
            throw new IllegalStateException("写命令日志失败: " + e.getMessage(), e);
        }
    }

    private SqlResult dispatch(SqlAst.Command cmd, Catalog cat, ObjectStore st, String normalized) {
        if (cmd instanceof SqlAst.CreateClass) return createClass((SqlAst.CreateClass) cmd, cat);
        if (cmd instanceof SqlAst.DropClass) return dropClass((SqlAst.DropClass) cmd, cat, st);
        if (cmd instanceof SqlAst.DescribeClass) return describe((SqlAst.DescribeClass) cmd, cat, st);
        if (cmd instanceof SqlAst.ShowClasses) return showClasses(cat);
        if (cmd instanceof SqlAst.ShowCommands) return showCommands();
        if (cmd instanceof SqlAst.ShowStatus) return showStatus(cat, st);
        if (cmd instanceof SqlAst.AlterClass) return alterClass((SqlAst.AlterClass) cmd, cat, st);
        if (cmd instanceof SqlAst.Insert) return insert((SqlAst.Insert) cmd, cat, st);
        if (cmd instanceof SqlAst.Select) return select((SqlAst.Select) cmd, cat, st);
        if (cmd instanceof SqlAst.Update) return update((SqlAst.Update) cmd, cat, st);
        if (cmd instanceof SqlAst.Delete) return delete((SqlAst.Delete) cmd, cat, st);
        if (cmd instanceof SqlAst.Call) return call((SqlAst.Call) cmd, cat, st);
        if (cmd instanceof SqlAst.Run) return run((SqlAst.Run) cmd, cat, st);
        if (cmd instanceof SqlAst.ExportProject) return exportProject((SqlAst.ExportProject) cmd, cat, st);
        throw new IllegalArgumentException("不支持的命令: " + cmd.getClass().getSimpleName());
    }

    // ---------- DDL ----------

    private SqlResult createClass(SqlAst.CreateClass cmd, Catalog cat) {
        if (cat.has(cmd.name) && !cmd.replace) {
            throw new IllegalArgumentException("类已存在: " + cmd.name + "（如需覆盖请使用 CREATE OR REPLACE）");
        }
        ClassDef def;
        if (cmd.source != null) {
            // FROM SOURCE：用 Z2 Parser 解析类定义，提取字段/方法
            def = buildFromSource(cmd.name, cmd.source);
        } else {
            def = new ClassDef(cmd.name, cmd.replace && cat.has(cmd.name) ? cat.get(cmd.name).version + 1 : 1, null);
            int slot = 0;
            for (SqlAst.FieldSpec fs : cmd.fields) {
                Object dv = SchemaSource.coerce("字段 " + fs.name + " 默认值", fs.type, fs.defaultValue);
                def.fields.add(new ClassDef.FieldDef(fs.name, fs.type, dv, slot++));
            }
        }
        def.version = cmd.replace && cat.has(cmd.name) ? cat.get(cmd.name).version + 1 : Math.max(1, def.version);
        // OR REPLACE 时必须告诉校验器「旧定义会被替换」，否则同名两个类一起渲染会报重复定义。
        validateAll(cat, def, cmd.replace && cat.has(cmd.name) ? cat.get(cmd.name) : null);
        cat.put(def);
        return SqlResult.ok(cmd.normalized, "CREATED " + def.name + " version=" + def.version);
    }

    /** 解析 FROM SOURCE 的类，抽取字段/方法/构造器参数。 */
    private static ClassDef buildFromSource(String expectedName, String source) {
        String wrapped = source.trim();
        if (!wrapped.endsWith("}")) wrapped += "\n}";
        Ast.Program program = Parser.parse(wrapped + "\npublic static void main() {}");
        if (program.classes.isEmpty()) throw new IllegalArgumentException("源码中没有类定义");
        Ast.ClassDecl cls = program.classes.get(0);
        ClassDef def = new ClassDef(cls.name, 1, source);
        int slot = 0;
        for (Ast.FieldDecl f : cls.fields) {
            if (f.isStatic) continue;
            Object dv = f.initializer == null ? f.type.zeroValue() : evalConst(f.initializer);
            def.fields.add(new ClassDef.FieldDef(f.name, f.type, dv, slot++));
        }
        for (Ast.MethodDecl m : cls.methods) {
            if ("<clinit>".equals(m.name)) continue;
            StringBuilder sb = new StringBuilder();
            sb.append(m.isPrivate ? "private " : "public ");
            if (m.isStatic) sb.append("static ");
            sb.append(m.returnType).append(' ').append(m.name).append('(');
            for (int i = 0; i < m.params.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(m.params.get(i).type).append(' ').append(m.params.get(i).name);
            }
            sb.append(") ").append(sourceOfMethod(source, m));
            def.methods.add(new ClassDef.MethodDef(m.name, descriptorOf(m), sb.toString()));
        }
        return def;
    }

    /** 从源码文本中切出方法体（按方法名定位），失败时退化为 return 默认值的占位实现。 */
    private static String sourceOfMethod(String classSource, Ast.MethodDecl method) {
        if (method.returnType.isVoid()) return "{ }";
        int idx = classSource.indexOf(method.name + "(");
        if (idx < 0) return "{ return " + SchemaSource.literal(method.returnType, method.returnType.zeroValue()) + "; }";
        int brace = classSource.indexOf('{', idx);
        if (brace < 0) return "{ return " + SchemaSource.literal(method.returnType, method.returnType.zeroValue()) + "; }";
        int depth = 0;
        for (int i = brace; i < classSource.length(); i++) {
            char c = classSource.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return classSource.substring(brace, i + 1);
            }
        }
        return "{ return " + SchemaSource.literal(method.returnType, method.returnType.zeroValue()) + "; }";
    }

    private static String descriptorOf(Ast.MethodDecl m) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < m.params.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(m.params.get(i).type);
        }
        return sb.append(')').append(m.returnType).toString();
    }

    private static Object evalConst(Ast.Expr expr) {
        if (expr instanceof Ast.Literal) return ((Ast.Literal) expr).value;
        if (expr instanceof Ast.Cast) {
            Ast.Cast c = (Ast.Cast) expr;
            return Values.convert(evalConst(c.value), c.type);
        }
        throw new IllegalArgumentException("字段默认值必须是常量");
    }

    private SqlResult alterClass(SqlAst.AlterClass cmd, Catalog cat, ObjectStore st) {
        ClassDef def = cat.get(cmd.className);
        if (def == null) throw new IllegalArgumentException("类不存在: " + cmd.className);
        ClassDef next = cloneDef(def);
        next.version = def.version + 1;
        switch (cmd.action) {
            case ADD_FIELD: {
                if (next.field(cmd.name) != null) throw new IllegalArgumentException("字段已存在: " + cmd.name);
                Object dv = SchemaSource.coerce("字段默认值", cmd.newType, cmd.defaultValue);
                next.fields.add(new ClassDef.FieldDef(cmd.name, cmd.newType, dv, next.fields.size()));
                for (ZObject obj : st.ofClass(def.name)) obj.fields.put(cmd.name, dv);
                break;
            }
            case DROP_FIELD: {
                if (next.field(cmd.name) == null) throw new IllegalArgumentException("字段不存在: " + cmd.name);
                next.fields.removeIf(f -> f.name.equals(cmd.name));
                next.reindexSlots();
                for (ZObject obj : st.ofClass(def.name)) obj.fields.remove(cmd.name);
                break;
            }
            case MODIFY_FIELD: {
                ClassDef.FieldDef field = next.field(cmd.name);
                if (field == null) throw new IllegalArgumentException("字段不存在: " + cmd.name);
                ClassDef.FieldDef converted = new ClassDef.FieldDef(cmd.name, cmd.newType,
                        SchemaSource.coerce("默认值", cmd.newType, field.defaultValue), field.slot);
                next.fields.set(next.fields.indexOf(field), converted);
                for (ZObject obj : st.ofClass(def.name)) {
                    obj.fields.put(cmd.name, SchemaSource.coerce("迁移字段 " + cmd.name,
                            cmd.newType, obj.fields.get(cmd.name)));
                }
                break;
            }
            case ADD_METHOD: {
                // 探针必须带上已有字段与已有方法：新方法体里几乎必然用 this.<字段> 或调旧方法，
                // 只拿一个空壳类去校验会误报「没有字段」。
                StringBuilder probeSrc = new StringBuilder();
                probeSrc.append("public class ").append(def.name).append(" {\n");
                for (ClassDef.FieldDef f : def.fields) {
                    probeSrc.append("  private ").append(f.type).append(' ').append(f.name);
                    if (f.defaultValue != null) {
                        probeSrc.append(" = ").append(SchemaSource.literal(f.type, f.defaultValue));
                    }
                    probeSrc.append(";\n");
                }
                for (ClassDef.MethodDef exist : def.methods) {
                    probeSrc.append("  ").append(exist.source).append('\n');
                }
                probeSrc.append("  ").append(cmd.methodSource).append("\n}\n");
                Ast.Program probe = Parser.parse(probeSrc + "public static void main() {}");
                SemaCheck.check(probe, probeExternalClasses(def.name));
                ClassDef rebuilt = buildFromSource(def.name, probeSrc.toString());
                ClassDef.MethodDef md = rebuilt.methods.get(rebuilt.methods.size() - 1);
                for (ClassDef.MethodDef exist : next.methods) {
                    if (exist.name.equals(md.name) && exist.descriptor.equals(md.descriptor)) {
                        throw new IllegalArgumentException("方法已存在: " + md.name + md.descriptor);
                    }
                }
                next.methods.add(md);
                break;
            }
            case DROP_METHOD: {
                if (next.method(cmd.name) == null) throw new IllegalArgumentException("方法不存在: " + cmd.name);
                next.methods.removeIf(m -> m.name.equals(cmd.name));
                break;
            }
            case REPLACE_METHOD: {
                int index = -1;
                for (int i = 0; i < next.methods.size(); i++) {
                    if (next.methods.get(i).name.equals(cmd.name)) { index = i; break; }
                }
                if (index < 0) throw new IllegalArgumentException("方法不存在: " + cmd.name);
                ClassDef.MethodDef old = next.methods.get(index);
                StringBuilder probeSrc = new StringBuilder();
                probeSrc.append("public class ").append(def.name).append(" {\n");
                for (ClassDef.FieldDef f : def.fields) {
                    probeSrc.append("  private ").append(f.type).append(' ').append(f.name);
                    if (f.defaultValue != null) {
                        probeSrc.append(" = ").append(SchemaSource.literal(f.type, f.defaultValue));
                    }
                    probeSrc.append(";\n");
                }
                for (ClassDef.MethodDef exist : def.methods) {
                    if (exist.name.equals(cmd.name)) continue;
                    probeSrc.append("  ").append(exist.source).append('\n');
                }
                probeSrc.append("  ").append(cmd.methodSource).append("\n}\n");
                Ast.Program probe = Parser.parse(probeSrc + "public static void main() {}");
                SemaCheck.check(probe, probeExternalClasses(def.name));
                ClassDef rebuilt = buildFromSource(def.name, probeSrc.toString());
                ClassDef.MethodDef md = null;
                for (ClassDef.MethodDef candidate : rebuilt.methods) {
                    if (candidate.name.equals(cmd.name)) { md = candidate; break; }
                }
                if (md == null || !md.descriptor.equals(old.descriptor)) {
                    throw new IllegalArgumentException("替换方法签名与原方法不一致: " + cmd.name);
                }
                next.methods.set(index, md);
                break;
            }
            default: throw new IllegalArgumentException("未知 ALTER 动作");
        }
        validateAll(cat, next, def);
        cat.put(next);
        return SqlResult.ok(cmd.normalized, "ALTERED " + def.name + " version=" + next.version);
    }

    private SqlResult exportProject(SqlAst.ExportProject cmd, Catalog cat, ObjectStore st) {
        try {
            Path dest = ProjectExporter.export(cat, st, Paths.get(cmd.target),
                    cmd.includeData, cmd.overwrite);
            return SqlResult.ok(cmd.normalized, "EXPORTED " + dest);
        } catch (IOException e) {
            throw new IllegalStateException("导出失败: " + e.getMessage(), e);
        }
    }

    private SqlResult dropClass(SqlAst.DropClass cmd, Catalog cat, ObjectStore st) {
        if (!cat.has(cmd.name)) throw new IllegalArgumentException("类不存在: " + cmd.name);
        List<ZObject> refs = new ArrayList<>();
        for (ZObject obj : st.all()) {
            if (obj.className.equals(cmd.name)) continue;
            for (Object v : obj.fields.values()) if (v instanceof ZObject && ((ZObject) v).className.equals(cmd.name)) refs.add(obj);
        }
        if (!refs.isEmpty()) throw new IllegalArgumentException("存在 " + refs.size() + " 个对象引用 " + cmd.name + "，拒绝删除");
        for (ZObject obj : st.ofClass(cmd.name)) st.remove(obj.oid);
        cat.remove(cmd.name);
        return SqlResult.ok(cmd.normalized, "DROPPED " + cmd.name);
    }

    private SqlResult describe(SqlAst.DescribeClass cmd, Catalog cat, ObjectStore st) {
        ClassDef def = cat.get(cmd.name);
        if (def == null) throw new IllegalArgumentException("类不存在: " + cmd.name);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("class", def.name);
        row.put("version", def.version);
        List<String> fields = new ArrayList<>();
        for (ClassDef.FieldDef f : def.fields) {
            fields.add(f.name + ":" + f.type + "(slot=" + f.slot + ",default=" + Values.print(f.defaultValue) + ")");
        }
        row.put("fields", fields);
        List<String> methods = new ArrayList<>();
        for (ClassDef.MethodDef m : def.methods) methods.add(m.name + m.descriptor);
        row.put("methods", methods);
        row.put("objects", st.count(def.name));
        return SqlResult.rows(cmd.normalized, java.util.Collections.singletonList(row));
    }

    private SqlResult showClasses(Catalog cat) {
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> names = cat.names();
        names.sort(String::compareTo);
        for (String name : names) {
            ClassDef def = cat.get(name);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("class", name);
            row.put("version", def.version);
            row.put("fields", def.fields.size());
            row.put("methods", def.methods.size());
            rows.add(row);
        }
        return SqlResult.rows("SHOW CLASSES", rows);
    }

    private SqlResult showCommands() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (CommandLog.Entry entry : dir.log.readAll()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("seq", entry.seq);
            row.put("schemaVersion", entry.schemaVersion);
            row.put("normalized", entry.normalized);
            rows.add(row);
        }
        return SqlResult.rows("SHOW COMMANDS", rows);
    }

    private SqlResult showStatus(Catalog cat, ObjectStore st) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("dir", dir.root.toAbsolutePath().toString());
        row.put("classes", cat.size());
        row.put("objects", st.all().size());
        row.put("logSeq", logSeq);
        row.put("transaction", inTransaction ? "OPEN" : "NONE");
        return SqlResult.rows("SHOW STATUS", java.util.Collections.singletonList(row));
    }

    // ---------- DML ----------

    private SqlResult insert(SqlAst.Insert cmd, Catalog cat, ObjectStore st) {
        ClassDef def = cat.get(cmd.className);
        if (def == null) throw new IllegalArgumentException("类不存在: " + cmd.className);
        if (cmd.columns.size() != def.fields.size()) {
            // 允许部分列：未给出的列用默认值
        }
        ZObject obj = new ZObject(st.allocateOid(), cmd.className);
        for (ClassDef.FieldDef f : def.fields) obj.fields.put(f.name, f.defaultValue);
        for (int i = 0; i < cmd.columns.size(); i++) {
            String col = cmd.columns.get(i);
            ClassDef.FieldDef fd = def.field(col);
            if (fd == null) throw new IllegalArgumentException("字段不存在: " + col);
            Object value = resolveLiteral(cmd.values.get(i), st);
            obj.fields.put(col, SchemaSource.coerce("INSERT " + col, fd.type, value));
        }
        st.put(obj);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("OID", "@" + obj.oid);
        return SqlResult.rows(cmd.normalized, java.util.Collections.singletonList(row),
                cmd.returnOid ? "@" + obj.oid : "INSERTED 1");
    }

    private SqlResult select(SqlAst.Select cmd, Catalog cat, ObjectStore st) {
        ClassDef def = cat.get(cmd.className);
        if (def == null) throw new IllegalArgumentException("类不存在: " + cmd.className);
        List<String> cols = new ArrayList<>(cmd.columns);
        if (cols.isEmpty()) {
            cols.add("OID");
            for (ClassDef.FieldDef f : def.fields) cols.add(f.name);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ZObject obj : sorted(st.ofClass(def.name))) {
            if (cmd.where != null && !matches(cmd.where, obj)) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            for (String col : cols) {
                if (col.equals("OID")) row.put("OID", "@" + obj.oid);
                else {
                    if (def.field(col) == null) throw new IllegalArgumentException("字段不存在: " + col);
                    row.put(col, Values.print(obj.fields.get(col)));
                }
            }
            rows.add(row);
        }
        return SqlResult.rows(cmd.normalized, rows);
    }

    private SqlResult update(SqlAst.Update cmd, Catalog cat, ObjectStore st) {
        ClassDef def = cat.get(cmd.className);
        if (def == null) throw new IllegalArgumentException("类不存在: " + cmd.className);
        int affected = 0;
        for (ZObject obj : sorted(st.ofClass(def.name))) {
            if (cmd.where != null && !matches(cmd.where, obj)) continue;
            for (SqlAst.Assignment a : cmd.assignments) {
                ClassDef.FieldDef fd = def.field(a.field);
                if (fd == null) throw new IllegalArgumentException("字段不存在: " + a.field);
                obj.fields.put(a.field, SchemaSource.coerce("UPDATE " + a.field, fd.type,
                        resolveLiteral(a.value, st)));
            }
            affected++;
        }
        return SqlResult.ok(cmd.normalized, "UPDATED " + affected);
    }

    private SqlResult delete(SqlAst.Delete cmd, Catalog cat, ObjectStore st) {
        if (!cat.has(cmd.className)) throw new IllegalArgumentException("类不存在: " + cmd.className);
        int affected = 0;
        for (ZObject obj : new ArrayList<>(st.ofClass(cmd.className))) {
            if (cmd.where != null && !matches(cmd.where, obj)) continue;
            st.remove(obj.oid);
            affected++;
        }
        return SqlResult.ok(cmd.normalized, "DELETED " + affected);
    }

    private SqlResult call(SqlAst.Call cmd, Catalog cat, ObjectStore st) {
        ZObject obj = st.get(cmd.oid);
        if (obj == null) throw new IllegalArgumentException("对象不存在: @" + cmd.oid);
        // 用当前 catalog 的所有类构建一个可执行的 Z2 程序
        Catalog snapshot = cat;
        Ast.Program program = Parser.parse(SchemaSource.renderProgram(snapshot.all()));
        SemaCheck.check(program);
        Interpreter interpreter = interpreter(program);
        List<Object> args = new ArrayList<>();
        for (Object arg : cmd.args) args.add(resolveLiteral(arg, st));
        Object result = interpreter.callMethod(obj, cmd.method, args);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("result", Values.print(result));
        row.put("OID", "@" + obj.oid);
        return SqlResult.ok(cmd.normalized, "CALL " + cmd.method + " -> " + Values.print(result), row);
    }

    // ---------- 运行态：RUN ----------

    /**
     * RUN 是「执行」而不是「存储」：
     * 类在 Catalog 里只是结构，方法体只有在 RUN/CALL 时才被渲染成 Z 源码交给 Interpreter。
     */
    private SqlResult run(SqlAst.Run cmd, Catalog cat, ObjectStore st) {
        if (cmd.kind == SqlAst.Run.Kind.SOURCE) {
            Ast.Program program = Parser.parse(cmd.source);
            SemaCheck.check(program);
            List<String> printed = new ArrayList<>();
            Interpreter interpreter = new Interpreter(program, line -> {
                printed.add(line);
                if (out != null) out.accept(line);
            }, null, null, SqlEngine.this::activeStore);
            Object result = interpreter.runMain(new ArrayList<>());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("return", Values.print(result));
            row.put("output", printed.isEmpty() ? "" : String.join(" | ", printed));
            String msg = "RUN SOURCE -> 输出 " + printed.size() + " 行"
                    + (result == null ? "" : "，返回 " + Values.print(result));
            return SqlResult.ok(cmd.normalized, msg, row);
        }

        ClassDef def = cat.get(cmd.className);
        if (def == null) throw new IllegalArgumentException("类不存在: " + cmd.className);
        if (def.methods.isEmpty()) {
            throw new IllegalArgumentException("类 " + cmd.className
                    + " 只有字段、没有方法，无法运行。用 ALTER CLASS " + cmd.className
                    + " ADD METHOD <名> AS $$ ... $$ 加方法后再 RUN");
        }
        String method = cmd.method == null ? def.methods.get(0).name : cmd.method;
        ClassDef.MethodDef md = def.method(method, cmd.args.size());
        if (md == null) {
            throw new IllegalArgumentException("类 " + cmd.className + " 没有方法: " + method
                    + "（现有: " + methodNames(def) + "）");
        }

        List<ZObject> objects = st.ofClass(cmd.className);
        if (objects.isEmpty()) {
            throw new IllegalArgumentException("类 " + cmd.className + " 还没有实例，先 INSERT 再 RUN");
        }

        // 一次渲染、一次校验、一个解释器：所有实例共享同一份已编译程序
        Ast.Program program = Parser.parse(SchemaSource.renderProgram(cat.all()));
        SemaCheck.check(program);
        Interpreter interpreter = interpreter(program);

        List<Object> args = new ArrayList<>();
        for (Object arg : cmd.args) args.add(resolveLiteral(arg, st));

        List<Map<String, Object>> rows = new ArrayList<>();
        int okCount = 0;
        int failCount = 0;
        for (ZObject obj : objects) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("OID", "@" + obj.oid);
            try {
                Object result = interpreter.callMethod(obj, method, args);
                row.put("status", "OK");
                row.put("result", Values.print(result));
                okCount++;
            } catch (RuntimeException e) {
                row.put("status", "ERROR");
                row.put("error", e.getMessage());
                failCount++;
            }
            rows.add(row);
        }
        return SqlResult.rows(cmd.normalized, rows,
                "RUN " + cmd.className + "." + method + " -> 实例 " + objects.size()
                        + "，成功 " + okCount + "，失败 " + failCount);
    }

    private static String methodNames(ClassDef def) {
        StringBuilder sb = new StringBuilder();
        for (ClassDef.MethodDef m : def.methods) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(m.name).append(m.descriptor == null ? "" : m.descriptor);
        }
        return sb.toString();
    }

    // ---------- WHERE 求值 ----------

    private boolean matches(SqlAst.Expr expr, ZObject obj) {
        if (expr instanceof SqlAst.Logic) {
            SqlAst.Logic l = (SqlAst.Logic) expr;
            return l.and ? matches(l.left, obj) && matches(l.right, obj)
                    : matches(l.left, obj) || matches(l.right, obj);
        }
        if (expr instanceof SqlAst.IsNull) {
            SqlAst.IsNull n = (SqlAst.IsNull) expr;
            Object actual = fieldValue(n.field, obj);
            return n.negated ? actual != null : actual == null;
        }
        SqlAst.Compare c = (SqlAst.Compare) expr;
        Object actual = fieldValue(c.field, obj);
        if (actual == null) return false;
        Object expected = resolveLiteral(c.value, null);
        int cmp = compareValues(actual, expected);
        switch (c.op) {
            case EQ: return cmp == 0;
            case NE: return cmp != 0;
            case LT: return cmp < 0;
            case LE: return cmp <= 0;
            case GT: return cmp > 0;
            case GE: return cmp >= 0;
            default: return false;
        }
    }

    private Object fieldValue(String field, ZObject obj) {
        if (field.equals("OID")) return obj.oid;
        return obj.fields.get(field);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private int compareValues(Object actual, Object expected) {
        if (actual instanceof Number && expected instanceof Number) {
            double a = ((Number) actual).doubleValue();
            double b = ((Number) expected).doubleValue();
            return Double.compare(a, b);
        }
        if (actual instanceof Boolean && expected instanceof Boolean) {
            return ((Boolean) actual).compareTo((Boolean) expected);
        }
        if (actual instanceof Character && expected instanceof Character) {
            return ((Character) actual).compareTo((Character) expected);
        }
        if (actual instanceof Comparable && expected != null && actual.getClass().isInstance(expected)) {
            return ((Comparable) actual).compareTo(expected);
        }
        return String.valueOf(actual).compareTo(String.valueOf(expected));
    }

    /** 以当前生效对象表装配解释器：运行时分配、字符串驻留与 count() 共用同一张表。 */
    private Interpreter interpreter(Ast.Program program) {
        return new Interpreter(program, out, null, null, this::activeStore);
    }

    /** 字面量中若含 @引用，解析为对象；字符串字面量驻留为 ZString。 */
    private Object resolveLiteral(Object value, ObjectStore st) {
        if (value instanceof ZObject && ((ZObject) value).className.equals("@ref")) {
            long oid = ((ZObject) value).oid;
            if (st == null) return oid;
            ZObject ref = st.get(oid);
            if (ref == null) throw new IllegalArgumentException("引用的对象不存在: @" + oid);
            return ref;
        }
        if (value instanceof String && st != null) return st.intern((String) value);
        return value;
    }

    private List<ZObject> sorted(List<ZObject> objects) {
        List<ZObject> copy = new ArrayList<>(objects);
        copy.sort(Comparator.comparingLong(o -> o.oid));
        return copy;
    }

    // ---------- 事务 / 检查点 ----------

    private SqlResult begin(String normalized) {
        if (inTransaction) throw new IllegalArgumentException("事务已开启");
        txCatalog = catalog.copy();
        txStore = store.copy();
        txCommands.clear();
        inTransaction = true;
        return SqlResult.ok(normalized, "BEGIN");
    }

    private SqlResult commit(String normalized, boolean writeLog) {
        if (!inTransaction) throw new IllegalArgumentException("没有活动事务");
        // 提交前整体校验
        validateAll(txCatalog, null);
        // 先落 WAL：把事务内暂存的每条变更命令顺序写入，重放即可完整复现。
        // 若写 WAL 失败，则不安装新状态，事务仍保持打开，调用方可决定重试或回滚。
        if (writeLog) {
            List<String> pending = new ArrayList<>(txCommands);
            for (String command : pending) appendLog(command);
        }
        catalog = txCatalog;
        store = txStore;
        inTransaction = false;
        txCatalog = null;
        txStore = null;
        txCommands.clear();
        if (writeLog) {
            try {
                dir.persist(catalog, store, logSeq);
            } catch (IOException e) {
                throw new IllegalStateException("提交持久化失败: " + e.getMessage(), e);
            }
        }
        return SqlResult.ok(normalized, "COMMIT");
    }

    private SqlResult rollback(String normalized) {
        if (!inTransaction) throw new IllegalArgumentException("没有活动事务");
        discardTransaction();
        return SqlResult.ok(normalized, "ROLLBACK");
    }

    private void discardTransaction() {
        inTransaction = false;
        txCatalog = null;
        txStore = null;
        txCommands.clear();
    }

    private SqlResult checkpoint(String normalized, boolean writeLog) {
        if (inTransaction) throw new IllegalArgumentException("事务中不能 CHECKPOINT");
        try {
            dir.checkpoint(catalog, store, logSeq);
        } catch (IOException e) {
            throw new IllegalStateException("检查点失败: " + e.getMessage(), e);
        }
        return SqlResult.ok(normalized, "CHECKPOINT seq=" + logSeq);
    }

    /** 全量校验：把当前所有类渲染成 Z2 源码交给 Parser + Sema；extra/replace 用于 DDL 预演。 */
    private void validateAll(Catalog cat, ClassDef extra) {
        validateAll(cat, extra, null);
    }

    private void validateAll(Catalog cat, ClassDef extra, ClassDef toReplace) {
        List<ClassDef> defs = new ArrayList<>();
        for (ClassDef d : cat.all()) {
            defs.add((toReplace != null && d.name.equals(toReplace.name)) ? extra : d);
        }
        if (extra != null && (toReplace == null || !cat.has(extra.name))) defs.add(extra);
        // Catalog 中的同名类优先于外部只读签名（SQL 改类可覆盖导入的 jar 类）。
        java.util.Set<String> local = new java.util.HashSet<>();
        for (ClassDef d : defs) local.add(d.name);
        List<Ast.ClassDecl> external = new ArrayList<>();
        for (Ast.ClassDecl c : externalSignatures) {
            if (!local.contains(c.name) && !local.contains(c.qualifiedName())) external.add(c);
        }
        SchemaSource.validate(defs, external);
    }

    private long maxVersion() {
        long max = 0;
        for (ClassDef d : activeCatalog().all()) max = Math.max(max, d.version);
        return max;
    }

    private ClassDef cloneDef(ClassDef def) {
        return def.copy();
    }

    /** 为 ALTER 方法探针补充当前 Catalog 其余类与依赖签名，使方法体可引用其他 SQL 类。 */
    private List<Ast.ClassDecl> probeExternalClasses(String exclude) {
        List<ClassDef> others = new ArrayList<>();
        for (ClassDef d : activeCatalog().all()) {
            if (!d.name.equals(exclude)) others.add(d);
        }
        List<Ast.ClassDecl> out = new ArrayList<>();
        java.util.Set<String> local = new java.util.HashSet<>();
        for (ClassDef d : others) local.add(d.name);
        for (Ast.ClassDecl c : externalSignatures) {
            if (!local.contains(c.name) && !local.contains(c.qualifiedName())) out.add(c);
        }
        if (!others.isEmpty()) out.addAll(Parser.parse(SchemaSource.renderProgram(others)).classes);
        return out;
    }

    /** 校验 Sema 的轻量包装（避免在 console 包直接暴露静态调用细节）。 */
    private static final class SemaCheck {
        static void check(Ast.Program program) { z.lang.Sema.check(program); }
        static void check(Ast.Program program, List<Ast.ClassDecl> external) {
            z.lang.Sema.check(program, external, z.runtime.NativeRegistry.standard());
        }
    }
}