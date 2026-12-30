package z.engine;

import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.ZbcLibrary;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ZType;
import z.lang.ast.Ast;
import z.runtime.AnnotationStore;
import z.runtime.ExecutionGate;
import z.runtime.Interpreter;
import z.runtime.LibraryBridge;
import z.runtime.NativeRegistry;
import z.runtime.ObjectHeap;
import z.runtime.ObjectTable;
import z.runtime.StaticStore;
import z.runtime.ZObject;
import z.runtime.ZString;
import z.vm.Vm;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.TreeMap;

/**
 * 引擎内核：基于 Z2 单一语言内核，提供源码加载、类型检查、执行与宿主调用。
 *
 * <p>这是 z.engine.ZEngine 的底层实现。语言前端、语义分析与解释器全部来自 Z2 内核，
 * 引擎层只负责多源合并、装配与热重载的版本替换策略。</p>
 */
final class EngineKernel {
    private final Consumer<String> output;
    private final ToIntFunction<String> instanceCount;
    private final Supplier<ObjectTable> storeSupplier;
    private final Path fsRoot;
    private final String[] cliArgs;
    private final boolean allowNetwork;
    private final boolean allowProcess;
    private final ExecutionGate gate = new ExecutionGate();
    private Ast.Program program;
    private Interpreter interpreter;
    private ObjectHeap heap;
    private ZbcLibrary library = ZbcLibrary.empty();
    private DependencyCache dependencies;
    private Sema.Session replSession;
    private NativeRegistry natives;
    /** 运行期动态发布覆盖的类：优先于启动时加载的同名 .zbc 类库。 */
    private final java.util.Set<String> dynamicClasses = java.util.concurrent.ConcurrentHashMap.newKeySet();

    EngineKernel(Consumer<String> output) {
        this(output, null, null, null, null, false);
    }

    EngineKernel(Consumer<String> output, ToIntFunction<String> instanceCount) {
        this(output, instanceCount, null, null, null, false);
    }

    EngineKernel(Consumer<String> output, ToIntFunction<String> instanceCount,
                 Supplier<ObjectTable> storeSupplier) {
        this(output, instanceCount, storeSupplier, null, null, false);
    }

    EngineKernel(Consumer<String> output, ToIntFunction<String> instanceCount,
                 Supplier<ObjectTable> storeSupplier, Path fsRoot, String[] cliArgs) {
        this(output, instanceCount, storeSupplier, fsRoot, cliArgs, false, false);
    }

    EngineKernel(Consumer<String> output, ToIntFunction<String> instanceCount,
                 Supplier<ObjectTable> storeSupplier, Path fsRoot, String[] cliArgs, boolean allowNetwork) {
        this(output, instanceCount, storeSupplier, fsRoot, cliArgs, allowNetwork, false);
    }

    EngineKernel(Consumer<String> output, ToIntFunction<String> instanceCount,
                 Supplier<ObjectTable> storeSupplier, Path fsRoot, String[] cliArgs,
                 boolean allowNetwork, boolean allowProcess) {
        this.output = output;
        this.instanceCount = instanceCount;
        this.storeSupplier = storeSupplier;
        this.fsRoot = fsRoot;
        this.cliArgs = cliArgs;
        this.allowNetwork = allowNetwork;
        this.allowProcess = allowProcess;
    }

    /** 原子安装：先解析+校验+构建新解释器，全部成功才替换旧版本。 */
    void install(List<String> sources) {
        install(sources, ZbcLibrary.empty());
    }

    ExecutionGate gate() { return gate; }

    void setDependencies(DependencyCache dependencies) { this.dependencies = dependencies; }

    /** 原子安装源码与已编译 .zbc 类库；类库以签名参与 Sema，以字节码参与执行。 */
    void install(List<String> sources, ZbcLibrary library) {
        gate.write(() -> {
            installLocked(sources, library);
            return null;
        });
    }

    private void installLocked(List<String> sources, ZbcLibrary library) {
        ZbcLibrary libs = library == null ? ZbcLibrary.empty() : library;
        this.library = libs;
        List<Ast.ClassDecl> classes = new ArrayList<>();
        List<Ast.MethodDecl> functions = new ArrayList<>();
        List<Ast.ExternDecl> externs = new ArrayList<>();
        List<String> imports = new ArrayList<>();
        String packageName = "";
        for (String text : sources) {
            Ast.Program parsed = Parser.parse(text);
            classes.addAll(parsed.classes);
            functions.addAll(parsed.functions);
            externs.addAll(parsed.externs);
            imports.addAll(parsed.imports);
            if (!parsed.packageName.isEmpty()) packageName = parsed.packageName;
        }
        List<String> starImports = new ArrayList<>();
        for (String imp : imports) if (imp.endsWith(".*")) starImports.add(imp);
        for (String imp : starImports) {
            String pkg = imp.substring(0, imp.length() - 1);
            for (String full : libs.classes().keySet()) {
                if (full.startsWith(pkg) && full.lastIndexOf('.') == pkg.length() - 1) {
                    imports.add(full);
                }
            }
        }
        Ast.Program merged = new Ast.Program(packageName, imports, classes, functions, externs);
        installMerged(merged, libs);
    }

    /** 原子安装已解析的 AST 程序（TSL-J8：Java 8 字节码归一后的单一 IR）。 */
    void installProgram(Ast.Program program, ZbcLibrary libs) {
        gate.write(() -> {
            installMerged(program, libs == null ? ZbcLibrary.empty() : libs);
            return null;
        });
    }

    private void installMerged(Ast.Program merged, ZbcLibrary libs) {
        this.library = libs;
        List<Ast.ClassDecl> signatures = dependencies == null ? libs.signatures() : dependencies.signatures();
        Sema.check(merged, signatures, NativeRegistry.standard());

        ToIntFunction<String> effectiveCount = instanceCount;
        if (effectiveCount == null && storeSupplier != null) {
            final Ast.Program loaded = merged;
            effectiveCount = name -> {
                ObjectTable t = storeSupplier.get();
                if (t == null) return 0;
                String target = name;
                if (target != null && !target.contains(".")) {
                    for (Ast.ClassDecl c : loaded.classes) {
                        if (c.name.equals(target) || c.qualifiedName().equals(target)) {
                            target = c.qualifiedName();
                            break;
                        }
                    }
                    if (target.equals(name)) {
                        String resolved = libs.resolve(name, loaded.packageName, loaded.imports);
                        if (resolved == null && dependencies != null) {
                            resolved = dependencies.resolveClassName(name, loaded.packageName, loaded.imports);
                        }
                        if (resolved != null) target = resolved;
                    }
                }
                int n = 0;
                for (ZObject o : t.all()) if (target.equals(o.className)) n++;
                return n;
            };
        }
        ObjectHeap nextHeap = new ObjectHeap(storeSupplier);
        StaticStore staticStore = new StaticStore();
        final Ast.Program loaded = merged;
        java.util.concurrent.atomic.AtomicReference<LibraryBridge> bridgeRef =
                new java.util.concurrent.atomic.AtomicReference<>();
        NativeRegistry base = NativeRegistry.withCapabilities(null, fsRoot, cliArgs, allowNetwork, allowProcess);
        ZThreads threads = new ZThreads(merged, output, nextHeap, effectiveCount,
                storeSupplier, bridgeRef::get, staticStore, gate, base);
        NativeRegistry threadAware = threads.natives();
        threadAware.setAnnotations(buildAnnotations(merged, libs));
        natives = threadAware;
        List<Ast.ClassDecl> allSigs = new ArrayList<>(merged.classes);
        allSigs.addAll(libs.signatures());
        refreshReflectMetadata(threadAware, allSigs);
        java.util.concurrent.atomic.AtomicReference<Interpreter> interpRef =
                new java.util.concurrent.atomic.AtomicReference<>();
        Map<String, Bytecode.ClassCode> vmLibrary =
                dependencies == null ? libs.classes() : dependencies.vmClasses();
        Vm libraryVm = new Vm(new Bytecode.ProgramCode(), output, effectiveCount,
                nextHeap::table, threadAware, vmLibrary, staticStore,
                (object, name, args) -> {
                    Interpreter interp = interpRef.get();
                    if (interp == null) throw new IllegalStateException("未定义类: " + object.className);
                    return interp.callMethod(object, name, args);
                }, nextHeap::adopt);
        LibraryBridge bridge = new LibraryBridge() {
            private Map<String, List<String>> libraryParentsCache;
            @Override public Map<String, List<String>> libraryParents() {
                if (libraryParentsCache == null) {
                    Map<String, List<String>> m = new LinkedHashMap<>();
                    for (Ast.ClassDecl c : allSigs) {
                        if (loaded.classes.stream().anyMatch(p -> p.qualifiedName().equals(c.qualifiedName()))) continue;
                        String pkg = c.qualifiedName().contains(".")
                                ? c.qualifiedName().substring(0, c.qualifiedName().lastIndexOf('.')) : "";
                        List<String> direct = new ArrayList<>();
                        for (String raw : c.directParents()) {
                            String full = libs.resolve(raw, pkg, null);
                            direct.add(full == null ? raw : full);
                        }
                        m.put(c.qualifiedName(), direct);
                    }
                    libraryParentsCache = m;
                }
                return libraryParentsCache;
            }
            @Override public boolean hasClass(String fullName) {
                String resolved = libs.resolve(fullName, loaded.packageName, loaded.imports);
                if (dynamicClasses.contains(fullName)
                        || (resolved != null && dynamicClasses.contains(resolved))) return false;
                return resolved != null || (dependencies != null && dependencies.hasClass(fullName));
            }
            @Override public String resolveClassName(String raw, String packageName, List<String> imports) {
                String resolved = libs.resolve(raw, packageName, imports);
                return resolved != null ? resolved
                        : dependencies == null ? null : dependencies.resolveClassName(raw, packageName, imports);
            }
            @Override public Object callMethod(ZObject object, String name, List<Object> args) {
                if (dependencies != null && dependencies.isDynamic(object.className)) {
                    dependencies.load(object.className);
                }
                return libraryVm.callMethod(object, name, args);
            }
            @Override public Object callStatic(String className, String name, List<Object> args) {
                String full = resolveClassName(className, loaded.packageName, loaded.imports);
                String target = full == null ? className : full;
                if (dependencies != null && dependencies.isDynamic(target)) dependencies.load(target);
                return libraryVm.callStatic(target, name, args);
            }
            @Override public ZObject newObject(String className, List<Object> args) {
                String full = resolveClassName(className, loaded.packageName, loaded.imports);
                String target = full == null ? className : full;
                if (dependencies != null && dependencies.isDynamic(target)) dependencies.load(target);
                return libraryVm.newObject(target, args);
            }
            @Override public boolean hasStaticField(String className, String name) {
                String full = resolveClassName(className, loaded.packageName, loaded.imports);
                String target = full == null ? className : full;
                if (dependencies != null && dependencies.isDynamic(target)) dependencies.load(target);
                return libraryVm.hasStaticField(target, name);
            }
            @Override public Object getStaticField(String className, String name) {
                String full = resolveClassName(className, loaded.packageName, loaded.imports);
                String target = full == null ? className : full;
                if (dependencies != null && dependencies.isDynamic(target)) dependencies.load(target);
                return libraryVm.getStaticField(target, name);
            }
            @Override public Object putStaticField(String className, String name, Object value) {
                String full = resolveClassName(className, loaded.packageName, loaded.imports);
                String target = full == null ? className : full;
                if (dependencies != null && dependencies.isDynamic(target)) dependencies.load(target);
                return libraryVm.putStaticField(target, name, value);
            }
        };
        bridgeRef.set(bridge);
        threadAware.setReflector(new NativeRegistry.Reflector() {
            @Override public ZObject newInstance(String className, List<Object> args) {
                String full = libs.resolve(className, loaded.packageName, loaded.imports);
                if (full == null && dependencies != null) {
                    full = dependencies.resolveClassName(className, loaded.packageName, loaded.imports);
                }
                if (full != null && dependencies != null && dependencies.isDynamic(full)) {
                    dependencies.load(full);
                    return libraryVm.newObject(full, args);
                }
                Interpreter interp = interpRef.get();
                if (interp == null) throw new IllegalStateException("引擎尚未就绪");
                return interp.newObject(full == null ? className : full, args);
            }
            @Override public Object invoke(ZObject object, String methodName, List<Object> args) {
                if (dependencies != null && dependencies.isDynamic(object.className)) {
                    dependencies.load(object.className);
                    return libraryVm.callMethod(object, methodName, args);
                }
                Interpreter interp = interpRef.get();
                if (interp == null) throw new IllegalStateException("引擎尚未就绪");
                return interp.callMethod(object, methodName, args);
            }
            @Override public Object invokeStatic(String className, String methodName, List<Object> args) {
                String full = libs.resolve(className, loaded.packageName, loaded.imports);
                if (full == null && dependencies != null) {
                    full = dependencies.resolveClassName(className, loaded.packageName, loaded.imports);
                }
                if (full != null && dependencies != null && dependencies.isDynamic(full)) {
                    dependencies.load(full);
                    return libraryVm.callStatic(full, methodName, args);
                }
                Interpreter interp = interpRef.get();
                if (interp == null) throw new IllegalStateException("引擎尚未就绪");
                return interp.callStatic(full == null ? className : full, methodName, args);
            }
            @Override public String replaceClass(String className, String source) {
                return replaceSingleClass(className, source);
            }
            @Override public void dropClass(String className) {
                dropSingleClass(className);
            }
            @Override public List<String> commitClasses(List<String> classNames, List<String> sources) {
                return EngineKernel.this.commitClasses(classNames, sources);
            }
            @Override public void dropClasses(List<String> classNames) {
                EngineKernel.this.dropClasses(classNames);
            }
        });
        Interpreter next = new Interpreter(merged, output, nextHeap, effectiveCount,
                storeSupplier, threadAware, bridge, staticStore);
        nextHeap.addRootSource(libraryVm.rootSource());
        interpRef.set(next);
        // 全部成功后才原子替换
        program = merged;
        heap = nextHeap;
        interpreter = next;
    }

    /** 从源码 AST 与已加载 .zbc 类库收集注解元数据，注入运行期只读视图。 */
    private static AnnotationStore buildAnnotations(Ast.Program merged, ZbcLibrary libs) {
        AnnotationStore store = new AnnotationStore();
        java.util.Set<String> sourceRetained = Compiler.sourceRetainedAnnotations(merged.classes);
        for (Ast.ClassDecl c : merged.classes) registerClassAnnotations(store, c, sourceRetained);
        for (Bytecode.ClassCode cc : libs.classes().values()) {
            Map<String, Map<String, Map<String, Object>>> methods = new LinkedHashMap<>();
            Map<String, Map<String, Map<String, Object>>> params = new LinkedHashMap<>();
            for (Bytecode.MethodCode m : cc.methods.values()) {
                if (!m.annotations.isEmpty()) methods.put(m.name, m.annotations);
                for (Map.Entry<String, Map<String, Map<String, Object>>> e : m.parameterAnnotations.entrySet()) {
                    Map<String, Map<String, Object>> pd = new LinkedHashMap<>(e.getValue());
                    if (!pd.containsKey("Param") && m.params.size() > Integer.parseInt(e.getKey())) {
                        Map<String, Object> synthetic = new LinkedHashMap<>();
                        synthetic.put("value", m.params.get(Integer.parseInt(e.getKey())));
                        pd.put("Param", synthetic);
                    }
                    params.put(m.name + "@" + e.getKey(), pd);
                }
                for (int i = 0; i < m.params.size(); i++) {
                    String key = m.name + "@" + i;
                    if (params.containsKey(key)) continue;
                    Map<String, Map<String, Object>> pd = new LinkedHashMap<>();
                    Map<String, Object> synthetic = new LinkedHashMap<>();
                    synthetic.put("value", m.params.get(i));
                    pd.put("Param", synthetic);
                    params.put(key, pd);
                }
            }
            Map<String, Map<String, Map<String, Object>>> fields = new LinkedHashMap<>();
            for (Bytecode.FieldCode f : cc.fields) {
                if (!f.annotations.isEmpty()) fields.put(f.name, f.annotations);
            }
            for (Bytecode.FieldCode f : cc.staticFields) {
                if (!f.annotations.isEmpty()) fields.put(f.name, f.annotations);
            }
            store.register(cc.name, cc.annotations, methods, fields, params);
            if (cc.isAnnotation) store.registerDefaults(cc.name, cc.annotationDefaults);
        }
        return store;
    }

    /** 把一个源码类的类/方法/字段/形参注解注册到运行期注解视图。 */
    private static void registerClassAnnotations(AnnotationStore store, Ast.ClassDecl c,
                                                 java.util.Set<String> sourceRetained) {
        Map<String, Map<String, Map<String, Object>>> methods = new LinkedHashMap<>();
        Map<String, Map<String, Map<String, Object>>> params = new LinkedHashMap<>();
        for (Ast.MethodDecl m : c.methods) {
            if ("<clinit>".equals(m.name)) continue;
            Map<String, Map<String, Object>> data = Compiler.annotationData(m.annotations, sourceRetained);
            if (!data.isEmpty()) methods.put(m.name, data);
            for (int i = 0; i < m.params.size(); i++) {
                Map<String, Map<String, Object>> pd =
                        Compiler.annotationData(m.params.get(i).annotations, sourceRetained);
                if (!pd.containsKey("Param")) {
                    Map<String, Object> synthetic = new LinkedHashMap<>();
                    synthetic.put("value", m.params.get(i).name);
                    pd.put("Param", synthetic);
                }
                if (!pd.isEmpty()) params.put(m.name + "@" + i, pd);
            }
        }
        Map<String, Map<String, Map<String, Object>>> fields = new LinkedHashMap<>();
        for (Ast.FieldDecl f : c.fields) {
            Map<String, Map<String, Object>> data = Compiler.annotationData(f.annotations, sourceRetained);
            if (!data.isEmpty()) fields.put(f.name, data);
        }
        store.register(c.qualifiedName(),
                Compiler.annotationData(c.annotations, sourceRetained), methods, fields, params);
        if (c.isAnnotation) {
            Map<String, Object> defaults = new LinkedHashMap<>();
            for (Ast.MethodDecl m : c.methods) {
                if (m.annotationDefault != null) {
                    defaults.put(m.name, Compiler.annotationValue(m.annotationDefault));
                }
            }
            store.registerDefaults(c.qualifiedName(), defaults);
        }
    }

    /** 刷新受限反射元数据（字段、方法名、成员名、返回类型），供发布后 Z 层 ReflectUtil 查询。 */
    private static void refreshReflectMetadata(NativeRegistry natives, List<Ast.ClassDecl> allSigs) {
        natives.setTypeFields(NativeRegistry.typeFieldsOf(allSigs));
        Map<String, List<String>> methodNames = new LinkedHashMap<>();
        Map<String, List<String>> memberNames = new LinkedHashMap<>();
        Map<String, String> returnTypes = new LinkedHashMap<>();
        for (Ast.ClassDecl c : allSigs) {
            java.util.Set<String> methods = new java.util.TreeSet<>();
            for (Ast.MethodDecl m : c.methods) {
                if ("<clinit>".equals(m.name)) continue;
                methods.add(m.name);
                if (m.returnType != null) {
                    returnTypes.put(c.qualifiedName() + "#" + m.name, m.returnType.descriptor());
                }
            }
            methodNames.put(c.qualifiedName(), new ArrayList<>(methods));
            java.util.Set<String> fields = new java.util.TreeSet<>();
            for (Ast.FieldDecl f : c.fields) fields.add(f.name);
            memberNames.put(c.qualifiedName(), new ArrayList<>(fields));
        }
        natives.setReflectMetadata(methodNames, memberNames, returnTypes);
    }

    Object runMain() {
        return gate.read(() -> {
            requireLoaded();
            return interpreter.runMain(new ArrayList<>());
        });
    }

    /** 当前解释器堆里的存活对象，供宿主把真实执行结果并入统一对象库。 */
    List<ZObject> liveObjects() {
        return gate.read(() -> {
            if (heap == null) return new ArrayList<>();
            List<ZObject> alive = new ArrayList<>();
            for (ZObject obj : heap.objects()) if (obj != null) alive.add(obj);
            return alive;
        });
    }

    /** 宿主传入的 Java String 归一化为共享对象表中的 ZString，以匹配 Z 的 String 参数类型。 */
    private List<Object> adaptArgs(Object... args) {
        List<Object> argv = new ArrayList<>();
        ObjectTable table = storeSupplier == null ? null : storeSupplier.get();
        for (Object a : args) {
            if (a instanceof String) {
                argv.add(table == null ? new ZString(0, (String) a) : table.intern((String) a));
            } else {
                argv.add(a);
            }
        }
        return argv;
    }

    Object invoke(String name, Object... args) {
        return gate.read(() -> {
            requireLoaded();
            return interpreter.callFunction(name, adaptArgs(args));
        });
    }

    /** 宿主按类名创建 Z 对象并持有其真实句柄，供后续跨类修改反复调用。 */
    ZObject newObject(String className, Object... args) {
        return gate.read(() -> {
            requireLoaded();
            return interpreter.newObject(className, adaptArgs(args));
        });
    }

    /** 宿主对已持有的 Z 对象调用实例方法；类被动态替换后仍按最新定义分派。 */
    Object callMethod(ZObject object, String method, Object... args) {
        return gate.read(() -> {
            requireLoaded();
            return interpreter.callMethod(object, method, adaptArgs(args));
        });
    }

    /** 宿主调用 Z 静态方法。 */
    Object callStatic(String className, String method, Object... args) {
        return gate.read(() -> {
            requireLoaded();
            return interpreter.callStatic(className, method, adaptArgs(args));
        });
    }

    Object getField(ZObject object, String field) {
        return gate.read(() -> {
            requireLoaded();
            if (!object.fields.containsKey(field)) {
                throw new IllegalStateException(object.className + " 没有字段 " + field);
            }
            return object.fields.get(field);
        });
    }

    void setField(ZObject object, String field, Object value) {
        gate.write(() -> {
            requireLoaded();
            boolean declared = false;
            for (Ast.ClassDecl c : program.classes) {
                if (!c.qualifiedName().equals(object.className) && !c.name.equals(object.className)) continue;
                for (Ast.FieldDecl f : c.fields) if (f.name.equals(field)) declared = true;
            }
            if (!declared && !object.fields.containsKey(field)) {
                throw new IllegalStateException(object.className + " 没有字段 " + field);
            }
            object.fields.put(field, value);
            return null;
        });
    }

    Ast.Program program() { return program; }

    private Sema.Session ensureReplSession() {
        if (replSession == null) {
            List<Ast.ClassDecl> external = new ArrayList<>();
            if (library != null) external.addAll(library.signatures());
            if (program != null) external.addAll(program.classes);
            replSession = new Sema.Session(external, NativeRegistry.standard());
        }
        return replSession;
    }

    /** 增量注册 REPL 中新增的类与顶层函数。 */
    void replDeclare(String source) {
        gate.read(() -> {
            requireLoaded();
            Ast.Program decl = Parser.parse(source);
            ensureReplSession().checkDeclarations(decl);
            interpreter.installDeclarations(decl);
            List<Ast.ClassDecl> classes = new ArrayList<>(program.classes);
            classes.addAll(decl.classes);
            List<Ast.MethodDecl> functions = new ArrayList<>(program.functions);
            functions.addAll(decl.functions);
            program = new Ast.Program(program.packageName, program.imports, classes, functions, program.externs);
            return null;
        });
    }

    /** 在持久会话上增量执行语句，返回最后一条表达式语句的值。 */
    Object replEval(String source) {
        return gate.read(() -> {
            requireLoaded();
            String body = source.trim();
            if (!body.endsWith(";") && !body.endsWith("}")) body += ";";
            List<Ast.Stmt> stmts = Parser.parse("public static void main() { " + body + " }")
                    .functions.get(0).body.statements;
            Sema.Session sema = ensureReplSession();
            sema.checkStatements(stmts);
            Object value = interpreter.evalRepl(stmts);
            sema.commitStatements(stmts);
            return value;
        });
    }

    /** 在 REPL 会话中绑定宿主对象，供 Z 代码直接引用 SQL 已存在的对象。 */
    void replBind(String name, Object value) {
        gate.read(() -> {
            requireLoaded();
            ZType type = value instanceof ZObject ? ZType.ref(((ZObject) value).className)
                    : value == null ? ZType.OBJECT : ZType.ref(value.getClass().getSimpleName());
            ensureReplSession().defineGlobal(name, type);
            interpreter.bindReplValue(name, value);
            return null;
        });
    }

    /** 当前 REPL 会话全局变量（类型 = 值），供宿主展示运行态环境。 */
    public Map<String, String> replVariables() {
        return gate.read(() -> {
            Map<String, String> types = replSession == null
                    ? Collections.emptyMap() : replSession.globalVariableTypes();
            Map<String, Object> values = interpreter.replVariables();
            Map<String, String> snapshot = new TreeMap<>();
            for (Map.Entry<String, Object> e : values.entrySet()) {
                String type = types.get(e.getKey());
                snapshot.put(e.getKey(), (type == null ? "var" : type) + " = " + String.valueOf(e.getValue()));
            }
            return snapshot;
        });
    }

    /** 用最新类定义替换动态类（如 SQL Catalog 变更），保留会话全局变量。 */
    void replSyncClasses(List<Ast.ClassDecl> classes) {
        gate.read(() -> {
            requireLoaded();
            ensureReplSession().replaceClasses(classes);
            Ast.Program decl = new Ast.Program("", Collections.emptyList(), classes,
                    Collections.emptyList(), Collections.emptyList());
            interpreter.installDeclarations(decl);
            List<Ast.ClassDecl> merged = new ArrayList<>(program.classes);
            for (Ast.ClassDecl c : classes) {
                String full = c.qualifiedName();
                merged.removeIf(x -> x.qualifiedName().equals(full));
                merged.add(c);
                dynamicClasses.add(full);
            }
            program = new Ast.Program(program.packageName, program.imports, merged,
                    program.functions, program.externs);
            return null;
        });
    }

    /** 在当前引擎中原子替换单个类；语义校验失败时保留旧定义，成功时返回旧类源码。 */
    String replaceSingleClass(String className, String source) {
        return commitClasses(Collections.singletonList(className),
                Collections.singletonList(source)).get(0);
    }

    /** 删除单个动态类；供新增类发布失败时回滚。 */
    void dropSingleClass(String className) {
        dropClasses(Collections.singletonList(className));
    }

    /**
     * 原子提交多类变更集：所有类先一次性通过语义校验（支持类间互相依赖），
     * 再统一安装到解释器、程序、注解元数据与反射元数据；任一步失败整体恢复。
     *
     * @return 与入参等长的旧类源码列表（新增类为空串），供调用方回滚
     */
    List<String> commitClasses(List<String> classNames, List<String> sources) {
        if (classNames == null || sources == null || classNames.size() != sources.size()) {
            throw new IllegalArgumentException("类名与源码数量不一致");
        }
        if (classNames.isEmpty()) return Collections.emptyList();
        return gate.read(() -> {
            requireLoaded();
            List<Ast.ClassDecl> replacements = new ArrayList<>();
            Map<String, Boolean> seen = new LinkedHashMap<>();
            for (int i = 0; i < classNames.size(); i++) {
                String className = classNames.get(i);
                String source = sources.get(i);
                if (className == null || className.trim().isEmpty()) throw new IllegalArgumentException("类名不能为空");
                if (source == null || source.trim().isEmpty()) throw new IllegalArgumentException("类源码不能为空");
                Ast.Program parsed = Parser.parse(source);
                if (parsed.classes.size() != 1) throw new IllegalArgumentException("一次只能提交一个类定义");
                Ast.ClassDecl replacement = parsed.classes.get(0);
                if (!replacement.name.equals(className) && !replacement.qualifiedName().equals(className)) {
                    throw new IllegalArgumentException("源码类名与目标类名不一致: " + className);
                }
                if (seen.put(replacement.qualifiedName(), Boolean.TRUE) != null) {
                    throw new IllegalArgumentException("变更集中存在重复类: " + replacement.qualifiedName());
                }
                replacements.add(replacement);
            }
            Ast.Program oldProgram = program;
            List<Ast.ClassDecl> oldDefs = new ArrayList<>();
            List<String> oldSources = new ArrayList<>();
            for (Ast.ClassDecl c : replacements) {
                Ast.ClassDecl old = findClass(oldProgram.classes, c.qualifiedName());
                oldDefs.add(old);
                if (old == null) {
                    oldSources.add("");
                } else {
                    String pkg = old.qualifiedName().contains(".")
                            ? old.qualifiedName().substring(0, old.qualifiedName().lastIndexOf('.')) : "";
                    oldSources.add((pkg.isEmpty() ? "" : "package " + pkg + ";\n")
                            + z.interop.j8.JavaSourceEmitter.zClassSource(old));
                }
            }
            Sema.Session repl = ensureReplSession();
            try {
                repl.replaceClasses(replacements);
                installClassSet(replacements);
                return oldSources;
            } catch (RuntimeException e) {
                rollbackClassSet(repl, oldProgram, replacements, oldDefs);
                throw e;
            }
        });
    }

    /** 批量删除动态类并同步元数据；供变更集发布失败时回滚新增类。 */
    void dropClasses(List<String> classNames) {
        if (classNames == null || classNames.isEmpty()) return;
        gate.read(() -> {
            requireLoaded();
            List<String> qualified = new ArrayList<>();
            for (String className : classNames) {
                Ast.ClassDecl target = findClass(program.classes, className);
                if (target != null) qualified.add(target.qualifiedName());
            }
            if (qualified.isEmpty()) return null;
            Sema.Session repl = ensureReplSession();
            for (String name : qualified) {
                repl.removeClass(name);
                interpreter.removeClass(name);
            }
            List<Ast.ClassDecl> merged = new ArrayList<>(program.classes);
            merged.removeIf(c -> qualified.contains(c.qualifiedName()));
            program = new Ast.Program(program.packageName, program.imports, merged,
                    program.functions, program.externs);
            AnnotationStore annotations = natives.annotations();
            for (String name : qualified) {
                annotations.remove(name);
                dynamicClasses.remove(name);
            }
            refreshReflectMetadata(natives, allSignatures(merged));
            return null;
        });
    }

    private static Ast.ClassDecl findClass(List<Ast.ClassDecl> classes, String name) {
        for (Ast.ClassDecl c : classes) {
            if (c.name.equals(name) || c.qualifiedName().equals(name)) return c;
        }
        return null;
    }

    private List<Ast.ClassDecl> allSignatures(List<Ast.ClassDecl> sourceClasses) {
        List<Ast.ClassDecl> allSigs = new ArrayList<>(sourceClasses);
        allSigs.addAll(library.signatures());
        return allSigs;
    }

    /** 安装已通过语义校验的类定义集，并一次性同步注解与受限反射元数据。 */
    private void installClassSet(List<Ast.ClassDecl> replacements) {
        interpreter.installDeclarations(new Ast.Program("", Collections.emptyList(),
                replacements, Collections.emptyList(), Collections.emptyList()));
        List<Ast.ClassDecl> merged = new ArrayList<>(program.classes);
        for (Ast.ClassDecl c : replacements) {
            merged.removeIf(x -> x.qualifiedName().equals(c.qualifiedName()));
            merged.add(c);
        }
        program = new Ast.Program(program.packageName, program.imports, merged,
                program.functions, program.externs);
        AnnotationStore annotations = natives.annotations();
        java.util.Set<String> sourceRetained = Compiler.sourceRetainedAnnotations(merged);
        for (Ast.ClassDecl c : replacements) {
            annotations.remove(c.qualifiedName());
            registerClassAnnotations(annotations, c, sourceRetained);
            dynamicClasses.add(c.qualifiedName());
        }
        refreshReflectMetadata(natives, allSignatures(merged));
    }

    /** 批量提交后续步骤失败时恢复符号表、解释器程序、注解与反射元数据。 */
    private void rollbackClassSet(Sema.Session repl, Ast.Program oldProgram,
                                  List<Ast.ClassDecl> replacements, List<Ast.ClassDecl> oldDefs) {
        try {
            List<Ast.ClassDecl> restoreDefs = new ArrayList<>();
            List<String> addedNames = new ArrayList<>();
            for (int i = 0; i < replacements.size(); i++) {
                if (oldDefs.get(i) == null) {
                    String added = replacements.get(i).qualifiedName();
                    addedNames.add(added);
                    dynamicClasses.remove(added);
                } else {
                    restoreDefs.add(oldDefs.get(i));
                }
            }
            if (!restoreDefs.isEmpty()) repl.replaceClasses(restoreDefs);
            for (String name : addedNames) repl.removeClass(name);
            if (!restoreDefs.isEmpty()) {
                interpreter.installDeclarations(new Ast.Program("", Collections.emptyList(),
                        restoreDefs, Collections.emptyList(), Collections.emptyList()));
            }
            for (String name : addedNames) interpreter.removeClass(name);
            program = oldProgram;
            AnnotationStore annotations = natives.annotations();
            java.util.Set<String> sourceRetained = Compiler.sourceRetainedAnnotations(oldProgram.classes);
            for (Ast.ClassDecl c : replacements) annotations.remove(c.qualifiedName());
            for (Ast.ClassDecl old : restoreDefs) registerClassAnnotations(annotations, old, sourceRetained);
            refreshReflectMetadata(natives, allSignatures(oldProgram.classes));
        } catch (RuntimeException ignored) {
            // 保留最初触发回滚的异常
        }
    }

    /** 触发一次对象标记-清除 GC，回收无根引用对象并同步清理统一对象表。 */
    void collect() {
        gate.write(() -> {
            if (heap != null) heap.collect();
            return null;
        });
    }

    AnnotationStore annotations() { return natives == null ? new AnnotationStore() : natives.annotations(); }

    int gcCount() { return heap == null ? 0 : heap.gcCount(); }
    int liveCount() { return heap == null ? 0 : heap.liveCount(); }
    int maxCallDepth() { return 0; }

    private void requireLoaded() {
        if (interpreter == null) throw new IllegalStateException("尚未加载源码，请先调用 load* 方法");
    }
}
