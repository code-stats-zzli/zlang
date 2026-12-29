package z.web;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;
import z.db.data.engine.SchemaSource;
import z.db.data.engine.SqlResult;
import z.db.data.store.ClassDef;
import z.embed.ZEmbed;
import z.interop.j8.Java8ToZAst;
import z.interop.j8.JavaSourceEmitter;
import z.runtime.ZObject;
import z.runtime.ZString;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Spring 服务内嵌 Z 运行时：启动时用 SQL 初始化类与脚本，运行期通过 SQL 实时替换内嵌类。
 *
 * <p>服务固定持有一个 ZObject 句柄：Web 接口把它（带类名与 OID）交给外部，
 * 外部按 OID 手动调用方法；SQL 改类后同一对象继续按最新类定义分派。</p>
 *
 * <p>支持纯内存与指定路径持久化两种模式，由 z.embed.mode / z.embed.dir 配置。</p>
 */
@Service
public class ZEmbedService {
    private final ZEmbed embed;
    private final String initSqlLocation;
    private final String fixedClass;
    private final boolean jarUpload;
    private final String jarRoot;
    private ZObject fixedObject;

    public ZEmbedService(@Value("${z.embed.mode:memory}") String mode,
                         @Value("${z.embed.dir:}") String dir,
                         @Value("${z.embed.init-sql:classpath:embed-init.sql}") String initSql,
                         @Value("${z.embed.fixed-class:Greeter}") String fixedClass) throws IOException {
        this(mode, dir, initSql, fixedClass, true, "");
    }

    @Autowired
    public ZEmbedService(@Value("${z.embed.mode:memory}") String mode,
                         @Value("${z.embed.dir:}") String dir,
                         @Value("${z.embed.init-sql:classpath:embed-init.sql}") String initSql,
                         @Value("${z.embed.fixed-class:Greeter}") String fixedClass,
                         @Value("${z.embed.jar-upload:true}") boolean jarUpload,
                         @Value("${z.embed.jar-root:}") String jarRoot) throws IOException {
        this.initSqlLocation = initSql;
        this.fixedClass = fixedClass;
        this.jarUpload = jarUpload;
        this.jarRoot = jarRoot;
        this.embed = "persistent".equalsIgnoreCase(mode)
                ? ZEmbed.persistent(Paths.get(dir))
                : ZEmbed.inMemory();
    }

    /** 启动即通过 SQL 加载初始类并持有固定对象；初始化 SQL 出错直接阻止服务启动。 */
    @PostConstruct
    public void init() throws IOException {
        for (SqlResult r : embed.sql(readInitSql(initSqlLocation))) {
            if (!r.ok()) throw new IllegalStateException("内嵌 Z 初始化 SQL 失败: " + r.error);
        }
        ZObject existing = embed.get(1);
        this.fixedObject = existing != null && fixedClass.equals(existing.className)
                ? existing : embed.newObject(fixedClass);
    }

    /** 返回固定对象句柄（带类名、OID 与字段），供外部长期持有并手动调用。 */
    public synchronized Map<String, Object> fixedObject() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("oid", embed.oid(fixedObject));
        m.put("class", fixedObject.className);
        Map<String, Object> fields = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : fixedObject.fields.entrySet()) {
            fields.put(e.getKey(), normalize(e.getValue()));
        }
        m.put("fields", fields);
        return m;
    }

    /** 对固定对象（或同运行时内指定 OID 的对象）手动调用方法，按最新类定义分派。 */
    public synchronized Object callObject(long oid, String method, Object[] args) {
        ZObject target = oid == embed.oid(fixedObject) ? fixedObject : embed.get(oid);
        if (target == null) throw new IllegalArgumentException("对象不存在: @" + oid);
        Object value = args == null || args.length == 0
                ? embed.call(target, method)
                : embed.call(target, method, args);
        return normalize(value);
    }

    /** Java 侧手动调用 Z 类的静态方法。 */
    public synchronized Object call(String className, String method, Object[] args) {
        Object value = args == null || args.length == 0
                ? embed.callStatic(className, method)
                : embed.callStatic(className, method, args);
        return normalize(value);
    }

    /** SQL 为主：初始化加载、实时改类、DML 与事务均走此入口。 */
    public synchronized List<Map<String, Object>> sql(String command) {
        List<SqlResult> results = embed.sql(command);
        List<Map<String, Object>> out = new ArrayList<>();
        for (SqlResult r : results) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", r.ok());
            m.put("message", r.message);
            m.put("error", r.error);
            m.put("rows", r.rows);
            out.add(m);
        }
        return out;
    }

    /** 返回内嵌类当前真实 Z 源码：Catalog 类优先，其次已导入 jar 的 Z AST 类。 */
    public synchronized Map<String, Object> source(String className) {
        String name = className == null || className.trim().isEmpty() ? fixedClass : className.trim();
        ClassDef def = embed.sqlEngine().catalog().get(name);
        Map<String, Object> m = new LinkedHashMap<>();
        if (def != null) {
            m.put("class", def.name);
            m.put("version", def.version);
            m.put("source", SchemaSource.renderClass(def));
            return m;
        }
        z.lang.ast.Ast.ClassDecl jarCls = embed.jarClass(name);
        if (jarCls != null) {
            m.put("class", jarCls.name);
            m.put("version", 0);
            m.put("source", JavaSourceEmitter.zClassSource(jarCls));
            return m;
        }
        for (z.lang.ast.Ast.ClassDecl c : embed.zEngine().loadedClassDeclarations()) {
            if (c.name.equals(name)) {
                m.put("class", c.name);
                m.put("version", 0);
                m.put("signatureOnly", true);
                m.put("source", JavaSourceEmitter.zClassSource(c));
                return m;
            }
        }
        throw new IllegalArgumentException("内嵌类不存在: " + name);
    }

    /** 依据 AST 构造指定类的完整持有结构树（字段持有为主，methods=true 展开方法实现附加边）。 */
    public synchronized Map<String, Object> holdingTree(String className, int maxDepth, boolean includeMethods) {
        String name = className == null || className.trim().isEmpty() ? fixedClass : className.trim();
        return embed.holdingTree(name, maxDepth, includeMethods);
    }

    /** 返回当前运行时全部类（导入 jar 类、SQL 类、标准库类）及来源、版本与静态方法摘要。 */
    public synchronized Map<String, Object> classes() {
        Set<String> jarNames = new HashSet<>();
        for (z.lang.ast.Ast.ClassDecl c : embed.jarClasses()) jarNames.add(c.name);
        Map<String, Map<String, Object>> byName = new LinkedHashMap<>();
        for (ClassDef def : embed.sqlEngine().catalog().all()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", def.name);
            item.put("origin", originOf(def.name, def, jarNames));
            item.put("version", def.version);
            item.put("fields", def.fields.size());
            item.put("methods", def.methods.size());
            item.put("staticMethods", staticMethods(def));
            byName.put(def.name, item);
        }
        for (z.lang.ast.Ast.ClassDecl c : embed.jarClasses()) {
            if (byName.containsKey(c.name)) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", c.name);
            item.put("origin", "jar");
            item.put("version", 0);
            item.put("fields", c.fields.size());
            item.put("methods", c.methods.size());
            item.put("staticMethods", staticMethods(c));
            byName.put(c.name, item);
        }
        for (z.lang.ast.Ast.ClassDecl c : embed.zEngine().loadedClassDeclarations()) {
            if (byName.containsKey(c.name)) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", c.name);
            item.put("origin", "stdlib");
            item.put("version", 0);
            item.put("fields", c.fields.size());
            item.put("methods", c.methods.size());
            item.put("staticMethods", staticMethods(c));
            byName.put(c.name, item);
        }
        List<Map<String, Object>> list = new ArrayList<>(byName.values());
        list.sort(Comparator.comparingInt((Map<String, Object> m) -> originRank(String.valueOf(m.get("origin"))))
                .thenComparing(m -> String.valueOf(m.get("name"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", list.size());
        out.put("jar", jarNames.size());
        out.put("classes", list);
        return out;
    }

    private static String originOf(String name, ClassDef def, Set<String> jarNames) {
        if (jarNames.contains(name)) return "jar";
        if (def.origin == ClassDef.Origin.USER && !def.readonly) return "sql";
        return def.origin.name().toLowerCase(java.util.Locale.ROOT);
    }

    private static int originRank(String origin) {
        if ("jar".equals(origin)) return 0;
        if ("sql".equals(origin)) return 1;
        return 2;
    }

    private static List<String> staticMethods(ClassDef def) {
        List<String> out = new ArrayList<>();
        for (ClassDef.MethodDef m : def.methods) {
            String src = m.source == null ? "" : m.source.trim();
            if (!src.startsWith("public static") || m.descriptor == null) continue;
            int end = m.descriptor.indexOf(')');
            if (end >= 0) out.add(m.name + m.descriptor.substring(0, end + 1));
        }
        return out;
    }

    private static List<String> staticMethods(z.lang.ast.Ast.ClassDecl cls) {
        List<String> out = new ArrayList<>();
        for (z.lang.ast.Ast.MethodDecl m : cls.methods) {
            if (!m.isStatic || m.isPrivate) continue;
            StringBuilder sb = new StringBuilder(m.name).append('(');
            for (int i = 0; i < m.params.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(m.params.get(i).type);
            }
            out.add(sb.append(')').toString());
        }
        return out;
    }

    /** API 方式加载 Z 脚本（辅助入口；初始化与改类以 SQL 为主）。 */
    public synchronized void load(String source) {
        embed.load(source);
    }

    /** TSL-J8：导入 base64 编码的 Java 8 jar（默认开启，可用 z.embed.jar-upload=false 关闭）。 */
    public synchronized Map<String, Object> loadJarBase64(String base64) throws IOException {
        if (!jarUpload) throw new IllegalStateException("jar 上传已关闭（z.embed.jar-upload=false）");
        if (base64 == null || base64.trim().isEmpty()) throw new IllegalArgumentException("jarBase64 不能为空");
        return installJar(Java8ToZAst.fromJarBytes(java.util.Base64.getDecoder().decode(base64)));
    }

    /** TSL-J8：导入服务端受控目录下的 Java 8 jar（需配置 z.embed.jar-root）。 */
    public synchronized Map<String, Object> loadJarPath(String path) throws IOException {
        if (jarRoot == null || jarRoot.trim().isEmpty()) {
            throw new IllegalStateException("未配置 z.embed.jar-root，禁止导入服务端路径");
        }
        if (path == null || path.trim().isEmpty()) throw new IllegalArgumentException("path 不能为空");
        java.nio.file.Path root = Paths.get(jarRoot).toRealPath();
        java.nio.file.Path target = root.resolve(path).normalize().toRealPath();
        if (!target.startsWith(root)) throw new IllegalArgumentException("jar 路径越界: " + path);
        return installJar(Java8ToZAst.fromJar(target));
    }

    private Map<String, Object> installJar(Java8ToZAst.Result result) throws IOException {
        embed.installJarResult(result);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mainClass", result.mainClass);
        List<String> classes = new ArrayList<>();
        for (z.lang.ast.Ast.ClassDecl c : result.program.classes) classes.add(c.name);
        m.put("classes", classes);
        m.put("coverage", result.coverage());
        m.put("diagnostics", result.diagnostics);
        m.put("unsupported", result.unsupported);
        m.put("externDowngrades", result.externDowngrades);
        return m;
    }

    public synchronized Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mode", embed.persistent() ? "persistent" : "memory");
        m.put("runtimeDir", embed.runtimeDir() == null ? null : embed.runtimeDir().toString());
        m.put("initSql", initSqlLocation);
        m.put("classes", embed.sqlEngine().catalog().size());
        m.put("fixedOid", embed.oid(fixedObject));
        m.put("fixedClass", fixedObject.className);
        return m;
    }

    /** 暴露内嵌运行时给 Java 宿主直接手动调用（load / invoke / newObject / call / sql）。 */
    public ZEmbed embed() {
        return embed;
    }

    @PreDestroy
    public void close() throws IOException {
        embed.close();
    }

    private static Object normalize(Object value) {
        return value instanceof ZString ? value.toString() : value;
    }

    private static String readInitSql(String location) throws IOException {
        String text = location.startsWith("classpath:")
                ? StreamUtils.copyToString(new ClassPathResource(location.substring("classpath:".length()))
                        .getInputStream(), StandardCharsets.UTF_8)
                : new String(Files.readAllBytes(Paths.get(location)), StandardCharsets.UTF_8);
        StringBuilder clean = new StringBuilder();
        for (String line : text.split("\n")) {
            if (!line.trim().startsWith("--")) clean.append(line).append('\n');
        }
        return clean.toString();
    }
}
