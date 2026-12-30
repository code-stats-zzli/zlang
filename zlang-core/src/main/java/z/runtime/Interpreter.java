package z.runtime;

import z.lang.TokenType;
import z.lang.ZType;
import z.lang.ast.Ast;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.TreeMap;

public final class Interpreter {
    private final Ast.Program program;
    private final Map<String, Ast.ClassDecl> classes = new HashMap<>();
    private final Map<String, List<String>> directParents = new HashMap<>();
    private final Map<String, Ast.MethodDecl> functions = new HashMap<>();
    private final Consumer<String> out;
    private final ObjectHeap heap;
    /** 统一对象表供给器：字符串字面量驻留与无堆模式对象分配走同一张表。 */
    private final Supplier<ObjectTable> storeSupplier;
    /** 内置 count(ClassName) 的数据源；未注入时退回当前堆内存活对象计数。 */
    private final ToIntFunction<String> instanceCount;
    /** 原生函数白名单，与虚拟机共用。 */
    private final NativeRegistry natives;
    /** 已编译 .zbc 类库调用桥；为空时仅执行源码类。 */
    private final LibraryBridge bridge;
    /** 类静态字段存储；与虚拟机共享同一实例。 */
    private final StaticStore staticStore;
    /** 活动调用帧的局部环境，作为 GC 根集。 */
    private final Deque<Env> activeEnvs = new ArrayDeque<>();
    /** 交互会话的持久全局环境：跨语句保留变量，并常驻 GC 根集。 */
    private final Env globalEnv = new Env(null);
    /** GC 根集视图：遍历所有活动帧链中的对象引用。 */
    private final Iterable<Object> rootSource = () -> new Iterator<Object>() {
        private final Iterator<Env> envs = activeEnvs.iterator();
        private Iterator<Object> current = Collections.emptyIterator();
        private Env walked = null;
        private boolean staticWalked = false;

        @Override public boolean hasNext() {
            while (!current.hasNext()) {
                if (walked == null) {
                    if (!envs.hasNext()) {
                        if (staticWalked) return false;
                        staticWalked = true;
                        current = staticStore.allValues().iterator();
                        if (current.hasNext()) return true;
                        return false;
                    }
                    walked = envs.next();
                }
                current = walked.allValues().iterator();
                walked = null;
            }
            return true;
        }
        @Override public Object next() { return current.next(); }
    };

    public Interpreter(Ast.Program program, Consumer<String> out) {
        this(program, out, null, null, null, NativeRegistry.standard());
    }

    /** 注入对象堆，使解释器分配的对象纳入 GC 管理。 */
    public Interpreter(Ast.Program program, Consumer<String> out, ObjectHeap heap) {
        this(program, out, heap, null, null, NativeRegistry.standard());
    }

    /** 同时注入对象堆与类实例计数源（供内置 count(ClassName) 使用）。 */
    public Interpreter(Ast.Program program, Consumer<String> out, ObjectHeap heap,
                       ToIntFunction<String> instanceCount) {
        this(program, out, heap, instanceCount, heap == null ? null : heap::table);
    }

    /** 注入对象堆、类实例计数源与统一对象表（支持字符串驻留与无堆模式分配）。 */
    public Interpreter(Ast.Program program, Consumer<String> out, ObjectHeap heap,
                       ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier) {
        this(program, out, heap, instanceCount, storeSupplier, NativeRegistry.standard());
    }

    /** 完整注入：对象表、计数源与原生函数白名单。 */
    public Interpreter(Ast.Program program, Consumer<String> out, ObjectHeap heap,
                       ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier,
                       NativeRegistry natives) {
        this(program, out, heap, instanceCount, storeSupplier, natives, null);
    }

    /** 完整注入并挂载已编译类库调用桥。 */
    public Interpreter(Ast.Program program, Consumer<String> out, ObjectHeap heap,
                       ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier,
                       NativeRegistry natives, LibraryBridge bridge) {
        this(program, out, heap, instanceCount, storeSupplier, natives, bridge, null);
    }

    /** 完整注入并共享类静态字段存储。 */
    public Interpreter(Ast.Program program, Consumer<String> out, ObjectHeap heap,
                       ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier,
                       NativeRegistry natives, LibraryBridge bridge, StaticStore staticStore) {
        this.program = program;
        this.out = out;
        this.heap = heap;
        this.instanceCount = instanceCount;
        this.storeSupplier = storeSupplier;
        this.natives = natives;
        this.bridge = bridge;
        this.staticStore = staticStore == null ? new StaticStore() : staticStore;
        if (heap != null) heap.addRootSource(rootSource);
        activeEnvs.push(globalEnv);
        for (Ast.ClassDecl c : z.lang.Sema.builtinClasses()) {
            // 已加载类库提供了同名类时不再注册内核兼容引导类，避免遮蔽 std.lang.* 标准异常。
            if (bridge != null
                    && bridge.resolveClassName(c.name, program.packageName, program.imports) != null) continue;
            classes.putIfAbsent(c.qualifiedName(), c);
        }
        for (Ast.ClassDecl c : program.classes) {
            classes.put(c.qualifiedName(), c);
        }
        // 类库继承链参与类型闭包，避免 std.lang.* 异常链在解释器侧断裂。
        // 类库类只提供父类型名，不把无源码体的签名纳入解释器类表（构造器执行由桥接委派给虚拟机）。
        if (bridge != null) directParents.putAll(bridge.libraryParents());
        for (Ast.ClassDecl c : classes.values()) {
            List<String> parents = new ArrayList<>();
            for (String raw : c.directParents()) {
                String full = resolveClassName(raw);
                parents.add(full == null ? raw : full);
            }
            directParents.put(c.qualifiedName(), parents);
        }
        for (Ast.MethodDecl f : program.functions) functions.put(f.name, f);
    }

    /** 按当前包与 import 解析已编译类库的类名。 */
    private String resolveLibraryClass(String raw) {
        if (raw == null || bridge == null) return null;
        if (bridge.hasClass(raw)) return raw;
        if (raw.contains(".")) return null;
        String pkg = program.packageName == null ? "" : program.packageName;
        if (!pkg.isEmpty() && bridge.hasClass(pkg + "." + raw)) return pkg + "." + raw;
        if (program.imports != null) {
            for (String imp : program.imports) {
                if (imp.endsWith(".*")) {
                    String candidate = imp.substring(0, imp.length() - 1) + raw;
                    if (bridge.hasClass(candidate)) return candidate;
                } else if (imp.endsWith("." + raw) && bridge.hasClass(imp)) {
                    return imp;
                }
            }
        }
        return null;
    }

    /** 按全限定名或唯一短名查找类声明。 */
    public Ast.ClassDecl classDecl(String name) {
        if (name == null) return null;
        Ast.ClassDecl exact = classes.get(name);
        if (exact != null) return exact;
        String pkg = program.packageName == null ? "" : program.packageName;
        if (!pkg.isEmpty()) {
            Ast.ClassDecl inPkg = classes.get(pkg + "." + name);
            if (inPkg != null) return inPkg;
        }
        if (program.imports != null) {
            for (String imp : program.imports) {
                String candidate = imp.endsWith(".*") ? imp.substring(0, imp.length() - 1) + name : imp;
                if (candidate.endsWith("." + name)) {
                    Ast.ClassDecl hit = classes.get(candidate);
                    if (hit != null) return hit;
                }
            }
        }
        Ast.ClassDecl unique = null;
        for (Ast.ClassDecl c : classes.values()) {
            if (c.name.equals(name) || c.qualifiedName().equals(name)) {
                if (unique != null) return null; // 歧义
                unique = c;
            }
        }
        return unique;
    }

    /** 按当前包、import 与唯一短名解析类全名。 */
    private String resolveClassName(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        if (classes.containsKey(raw)) return raw;
        if (raw.contains(".")) return null;
        String pkg = program.packageName == null ? "" : program.packageName;
        if (!pkg.isEmpty() && classes.containsKey(pkg + "." + raw)) return pkg + "." + raw;
        if (program.imports != null) {
            for (String imp : program.imports) {
                if (!imp.endsWith(".*") && imp.endsWith("." + raw) && classes.containsKey(imp)) return imp;
            }
        }
        String hit = null;
        for (String full : classes.keySet()) {
            if (full.endsWith("." + raw)) {
                if (hit != null) return null;
                hit = full;
            }
        }
        return hit;
    }

    public ObjectHeap heap() { return heap; }

    public StaticStore staticStore() { return staticStore; }

    /** 首次访问类时初始化静态字段与 static {} 块；重入直接返回。 */
    private void ensureInitialized(String name) {
        Ast.ClassDecl cls = classDecl(name);
        if (cls == null) return;
        synchronized (staticStore.initLock(cls.qualifiedName())) {
            if (!staticStore.markIfNeeded(cls.qualifiedName())) return;
            if (cls.superClass != null) {
                String parent = resolveClassName(cls.superClass);
                if (parent != null) ensureInitialized(parent);
            }
            for (Ast.FieldDecl f : cls.fields) {
                if (f.isStatic) {
                    staticStore.define(cls.qualifiedName(), f.name,
                            eraseGen(f.type, cls, null).zeroValue());
                }
            }
            for (Ast.MethodDecl m : cls.methods) {
                if ("<clinit>".equals(m.name)) {
                    call(m, null, cls.qualifiedName(), Collections.emptyList());
                    return;
                }
            }
        }
    }

    /** 判断字段访问的目标是否为类名引用，并返回已解析的完整类名。 */
    private String staticFieldOwner(Ast.Expr object, String fieldName, Env env) {
        String raw = z.lang.Sema.qualifiedNameOf(object);
        if (raw == null || env.get(raw) != null) return null;
        int dot = raw.lastIndexOf('.');
        if (dot >= 0 && env.get(raw.substring(0, dot)) != null) return null;
        Ast.ClassDecl cls = classDecl(raw);
        if (cls != null) {
            for (Ast.FieldDecl f : cls.fields) {
                if (f.name.equals(fieldName)) {
                    if (!f.isStatic) throw new IllegalStateException("非静态字段不能通过类名访问: " + cls.name + "." + fieldName);
                    return cls.qualifiedName();
                }
            }
        }
        if (bridge != null) {
            String full = bridge.hasClass(raw)
                    ? bridge.resolveClassName(raw, program.packageName, program.imports)
                    : resolveClassName(raw);
            if (full != null && bridge.hasStaticField(full, fieldName)) return full;
        }
        return null;
    }

    private ObjectTable table() {
        return storeSupplier != null ? storeSupplier.get() : (heap == null ? null : heap.table());
    }

    public Object runMain(List<Object> args) {
        Ast.MethodDecl main = functions.get("main");
        if (main == null) throw new IllegalStateException("找不到顶层 main 函数");
        return call(main, null, args);
    }

    /** 增量注册交互会话新增的类与顶层函数，保留已有全局变量的运行时值。 */
    public void installDeclarations(Ast.Program decl) {
        for (Ast.ClassDecl c : decl.classes) {
            classes.put(c.qualifiedName(), c);
            List<String> parents = new ArrayList<>();
            for (String raw : c.directParents()) {
                String full = resolveClassName(raw);
                parents.add(full == null ? raw : full);
            }
            directParents.put(c.qualifiedName(), parents);
        }
        for (Ast.MethodDecl f : decl.functions) functions.put(f.name, f);
    }

    /** 删除动态类定义。 */
    public void removeClass(String qualifiedName) {
        classes.remove(qualifiedName);
        directParents.remove(qualifiedName);
    }

    /** 在持久全局环境上增量执行语句，返回最后一条表达式语句的值。 */
    public Object evalRepl(List<Ast.Stmt> statements) {
        Object last = null;
        for (Ast.Stmt s : statements) {
            if (s instanceof Ast.ExprStmt) {
                last = eval(((Ast.ExprStmt) s).expr, globalEnv);
            } else {
                exec(s, globalEnv);
                last = null;
            }
        }
        return last;
    }

    /** 在持久全局环境上求值裸表达式并回传结果值。 */
    public Object evalReplExpression(Ast.Expr expr) {
        return eval(expr, globalEnv);
    }

    /** 将宿主对象（如 SQL 数据平面的 @OID 对象）绑定到会话全局变量。 */
    public void bindReplValue(String name, Object value) {
        globalEnv.define(name, value);
    }

    /** 当前 REPL 会话全局变量的值快照，供宿主展示运行态环境。 */
    public Map<String, Object> replVariables() {
        Map<String, Object> snapshot = new TreeMap<>();
        snapshot.putAll(globalEnv.values);
        return snapshot;
    }

    public Object call(Ast.MethodDecl method, ZObject self, List<Object> args) {
        return call(method, self, self == null ? null : self.className, args);
    }

    private Object call(Ast.MethodDecl method, ZObject self, String classContext, List<Object> args) {
        Env env = new Env(null);
        env.define("$this", self);
        env.define("$class", classContext);
        Ast.ClassDecl ownerCls = classDecl((String) env.get("$class"));
        for (int i = 0; i < method.params.size(); i++) {
            Ast.Param p = method.params.get(i);
            Object value = i < args.size() ? args.get(i) : p.type.zeroValue();
            ZType paramType = eraseGen(p.type, ownerCls, method);
            env.define(p.name, coerce(value, paramType), paramType);
        }
        activeEnvs.push(env);
        try {
            exec(method.body, env);
        } catch (ReturnSignal r) {
            return method.returnType.isVoid() ? null : coerce(r.value, eraseGen(method.returnType, ownerCls, method));
        } finally {
            activeEnvs.pop();
        }
        if (!method.returnType.isVoid()) return eraseGen(method.returnType, ownerCls, method).zeroValue();
        return null;
    }

    private static ZType eraseGen(ZType type, Ast.ClassDecl owner, Ast.MethodDecl method) {
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.Map<String, ZType> bounds = new java.util.LinkedHashMap<>();
        if (owner != null) { names.addAll(owner.typeParams); bounds.putAll(owner.typeBounds); }
        if (method != null) { names.addAll(method.typeParams); bounds.putAll(method.typeBounds); }
        return Generics.erase(type, names, bounds);
    }

    /** 把强转类型中的类级类型变量擦除为上界/Object，供运行期 cast 使用。 */
    private ZType eraseCastType(ZType type, Env env) {
        Ast.ClassDecl owner = null;
        String className = (String) env.get("$class");
        if (className != null) owner = classDecl(className);
        if (owner == null) {
            Object self = env.get("$this");
            if (self instanceof ZObject) owner = classDecl(((ZObject) self).className);
        }
        if (owner == null || owner.typeParams.isEmpty()) return type.erase();
        return eraseGen(type, owner, null);
    }

    /** 活跃调用帧的 GC 根视图，供宿主在多解释器共享堆时注册/注销。 */
    public Iterable<Object> rootSource() { return rootSource; }

    /** 并发线程入口：支持无参顶层函数或 ClassName.staticMethod 全限定名。 */
    public void callTarget(String target) {
        int dot = target.lastIndexOf('.');
        if (dot < 0) {
            callFunction(target, Collections.emptyList());
            return;
        }
        String className = target.substring(0, dot);
        String methodName = target.substring(dot + 1);
        Ast.ClassDecl cls = classDecl(className);
        if (cls == null) throw new IllegalStateException("未定义类: " + className);
        ensureInitialized(cls.name);
        Ast.MethodDecl m = selectMethod(cls, methodName, Collections.emptyList(), true);
        if (m == null) throw new IllegalStateException(cls.name + " 没有无参静态方法 " + methodName);
        call(m, null, Collections.emptyList());
    }

    public Object callFunction(String name, List<Object> args) {
        Ast.MethodDecl method = functions.get(name);
        if (method == null) throw new IllegalStateException("未定义函数: " + name);
        return call(method, null, args);
    }

    private Object callClosure(ZClosure closure, List<Object> args) {
        Ast.Lambda lambda = closure.lambda;
        Env bodyEnv = new Env(closure.capturedEnv);
        for (int i = 0; i < lambda.params.size(); i++) {
            ZType expected = i < closure.paramTypes.size() ? closure.paramTypes.get(i) : ZType.OBJECT;
            bodyEnv.define(lambda.params.get(i).name,
                    Values.convertWithTable(args.get(i), expected, table()));
        }
        if (lambda.body != null) return eval(lambda.body, bodyEnv);
        try {
            exec(lambda.block, bodyEnv);
        } catch (ReturnSignal r) {
            return r.value;
        }
        return null;
    }

    public Object callMethod(ZObject object, String name, List<Object> args) {
        if (object instanceof ZString) return StringMethods.invoke(table(), (ZString) object, name, args);
        if (object instanceof ZClosure) return callClosure((ZClosure) object, args);
        if (ProxySupport.isProxy(object)) {
            return ProxySupport.dispatch(object, name, args, natives.reflector(), table());
        }
        if (bridge != null && bridge.hasClass(object.className)) {
            return bridge.callMethod(object, name, args);
        }
        Ast.ClassDecl cls = classDecl(object.className);
        if (cls == null) throw new IllegalStateException("未定义类: " + object.className);
        ensureInitialized(cls.name);
        Ast.MethodDecl m = selectMethod(cls, name, args, false);
        if (m == null) throw new IllegalStateException(cls.name + " 没有匹配的方法 " + name);
        // 沿父类解析到类库签名方法（只有签名、无源码体）时，交由类库虚拟机执行。
        if (m.body == null && bridge != null) return bridge.callMethod(object, name, args);
        return call(m, object, args);
    }

    /** 受限反射入口：按全限定类名调用已加载 Z 类的静态方法。 */
    public Object callStatic(String className, String methodName, List<Object> args) {
        String lib = resolveLibraryClass(className);
        if (lib != null && bridge != null) return bridge.callStatic(lib, methodName, args);
        Ast.ClassDecl cls = classDecl(className);
        if (cls == null) throw new IllegalStateException("未定义类: " + className);
        ensureInitialized(cls.qualifiedName());
        Ast.MethodDecl m = selectMethod(cls, methodName, args, true);
        if (m == null) throw new IllegalStateException(cls.name + " 没有匹配的静态方法 " + methodName);
        return call(m, null, cls.qualifiedName(), args);
    }

    public ZObject newObject(String className, List<Object> args) {
        if ("String".equals(className)) throw new IllegalStateException("String 是内置类，请使用字符串字面量创建");
        Ast.ClassDecl cls = classDecl(className);
        if (cls == null) {
            String lib = resolveLibraryClass(className);
            if (lib != null) return bridge.newObject(lib, args);
            throw new IllegalStateException("未定义类: " + className);
        }
        if (cls.isAbstract) throw new IllegalStateException("不能实例化 abstract 类: " + cls.name);
        String full = cls.qualifiedName();
        ensureInitialized(full);
        List<String> parents = TypeHierarchy.collect(directParents, full);
        ZObject object;
        if (heap != null) {
            object = heap.alloc(full, parents);
        } else {
            ObjectTable t = table();
            object = t == null ? new ZObject(0, full, parents)
                    : new ZObject(t.allocateOid(), full, parents);
            if (t != null) t.put(object);
        }
        runConstructor(cls, object, args);
        return object;
    }

    /** 把宿主侧 RuntimeException 映射为对应 Z 标准异常对象，供 catch 子句按类型匹配。 */
    private Object wrapRuntimeFailure(RuntimeException failure) {
        String text = failure.getMessage() == null ? failure.toString() : failure.getMessage();
        ObjectTable t = table();
        Object message = t == null ? new ZString(0, text) : t.intern(text);
        String simple = failure.getClass().getSimpleName();
        String candidate = "std.lang." + simple;
        String className = (classDecl(candidate) != null
                || (bridge != null && bridge.hasClass(candidate)))
                ? candidate : "std.lang.RuntimeException";
        try {
            return newObject(className, Collections.singletonList(message));
        } catch (RuntimeException ignored) {
            return newObject("std.lang.Exception", Collections.singletonList(message));
        }
    }

    private Ast.ClassDecl parentOf(Ast.ClassDecl cls) {
        if (cls == null || cls.superClass == null) return null;
        String full = resolveClassName(cls.superClass);
        return full == null ? null : classes.get(full);
    }

    private static Ast.SuperCall firstSuperCall(Ast.ConstructorDecl ctor) {
        if (ctor == null || ctor.body == null || ctor.body.statements.isEmpty()) return null;
        Ast.Stmt first = ctor.body.statements.get(0);
        return first instanceof Ast.SuperCall ? (Ast.SuperCall) first : null;
    }

    private static Ast.ThisCall firstThisCall(Ast.ConstructorDecl ctor) {
        if (ctor == null || ctor.body == null || ctor.body.statements.isEmpty()) return null;
        Ast.Stmt first = ctor.body.statements.get(0);
        return first instanceof Ast.ThisCall ? (Ast.ThisCall) first : null;
    }

    private Ast.ConstructorDecl matchConstructor(Ast.ClassDecl cls, List<Object> args) {
        for (Ast.ConstructorDecl ctor : cls.constructors) {
            if (ctor.params.size() != args.size()) continue;
            boolean match = true;
            for (int i = 0; i < args.size(); i++) {
                ZType target = eraseGen(ctor.params.get(i).type, cls, null);
                if (!matchesRuntimeArg(target, args.get(i), cls)) {
                    match = false;
                    break;
                }
            }
            if (match) return ctor;
        }
        return null;
    }

    private boolean matchesRuntimeArg(ZType target, Object value, Ast.ClassDecl owner) {
        ZType t = target.erase();
        if (t.isVoid()) return false;
        if (t.equals(ZType.OBJECT)) return true;
        if (t.equals(ZType.BOOLEAN)) return value instanceof Boolean;
        if (t.equals(ZType.CHAR)) return value instanceof Character;
        if (t.isNumeric()) {
            if (value instanceof Character) return t.equals(ZType.INT) || t.equals(ZType.LONG);
            if (!(value instanceof Number)) return false;
            if (t.equals(ZType.BYTE)) return value instanceof Byte;
            if (t.equals(ZType.SHORT)) return value instanceof Byte || value instanceof Short;
            if (t.equals(ZType.INT)) return value instanceof Byte || value instanceof Short || value instanceof Integer;
            if (t.equals(ZType.LONG)) return value instanceof Byte || value instanceof Short
                    || value instanceof Integer || value instanceof Long;
            return value instanceof Number;
        }
        if (t.isString()) return value instanceof z.runtime.ZString;
        if (t.isArray()) return value instanceof ZArray;
        if (t.isReference()) {
            if (value == null) return true;
            if (value instanceof ZObject) {
                ZObject obj = (ZObject) value;
                if (t.className.equals(obj.className)
                        || t.className.endsWith("." + obj.className)
                        || obj.className.endsWith("." + t.className)) return true;
                for (Ast.ClassDecl p = owner; p != null; p = parentOf(p)) {
                    if (p.qualifiedName().equals(obj.className)) return true;
                }
                return isAssignableClass(obj.className, t.className, new java.util.HashSet<String>());
            }
            return true; // 包装类与内置值可赋给 Object/引用参数
        }
        return true;
    }

    /** 运行期按继承链与 implements 关系判断对象类是否可赋给目标接口/父类。 */
    private boolean isAssignableClass(String actual, String expected, java.util.Set<String> seen) {
        if (actual.equals(expected)) return true;
        if (program == null || !seen.add(actual)) return false;
        Ast.ClassDecl decl = findClass(actual);
        if (decl == null) return false;
        java.util.List<String> parents = new java.util.ArrayList<String>();
        if (decl.superClass != null) parents.add(decl.superClass);
        parents.addAll(decl.interfaces);
        for (String raw : parents) {
            String full = resolveClassName(raw, decl);
            if (full == null) continue;
            if (sameType(full, expected) || isAssignableClass(full, expected, seen)) return true;
        }
        return false;
    }

    private static boolean sameType(String a, String b) {
        return a.equals(b) || a.endsWith("." + b) || b.endsWith("." + a)
                || simpleName(a).equals(simpleName(b));
    }

    private static String simpleName(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(dot + 1);
    }

    private Ast.ClassDecl findClass(String name) {
        if (program == null) return null;
        for (Ast.ClassDecl c : program.classes) {
            if (c.qualifiedName.equals(name)) return c;
        }
        for (Ast.ClassDecl c : program.classes) {
            if (c.qualifiedName.endsWith("." + name)) return c;
        }
        return null;
    }

    private String resolveClassName(String raw, Ast.ClassDecl context) {
        for (Ast.ClassDecl c : program.classes) {
            if (c.qualifiedName.equals(raw)) return raw;
        }
        String pkg = context == null ? "" : packageOf(context.qualifiedName);
        if (!pkg.isEmpty()) {
            String candidate = pkg + "." + raw;
            for (Ast.ClassDecl c : program.classes) {
                if (c.qualifiedName.equals(candidate)) return candidate;
            }
        }
        for (Ast.ClassDecl c : program.classes) {
            if (c.qualifiedName.endsWith("." + raw)) return c.qualifiedName;
        }
        return null;
    }

    private static String packageOf(String qualifiedName) {
        int dot = qualifiedName.lastIndexOf('.');
        return dot < 0 ? "" : qualifiedName.substring(0, dot);
    }

    /** 按 Java 顺序执行父构造器 → 本类字段初始化 → 本类构造器体。 */
    private void runConstructor(Ast.ClassDecl cls, ZObject object, List<Object> args) {
        Ast.ClassDecl parent = parentOf(cls);
        Ast.ConstructorDecl ctor = matchConstructor(cls, args);
        if (ctor == null && !args.isEmpty()) {
            throw new IllegalStateException(cls.name + " 没有匹配的构造器");
        }
        Ast.ThisCall delegated = firstThisCall(ctor);
        if (delegated != null) {
            Env env = ctorEnv(cls, ctor, object, args);
            activeEnvs.push(env);
            try {
                List<Object> delegatedArgs = new ArrayList<>();
                for (Ast.Expr a : delegated.args) delegatedArgs.add(eval(a, env));
                Ast.ConstructorDecl target = matchConstructor(cls, delegatedArgs);
                if (target == null || target == ctor) {
                    throw new IllegalStateException(cls.name + " 构造器 this(...) 委托目标无效");
                }
                runConstructor(cls, object, delegatedArgs);
            } catch (ReturnSignal ignored) {
                // 构造器中的 return 不返回值，直接结束初始化
            } finally {
                activeEnvs.pop();
            }
            return;
        }
        Ast.SuperCall explicit = firstSuperCall(ctor);
        if (parent != null && explicit == null) {
            runConstructor(parent, object, Collections.emptyList());
            initFields(cls, object, null);
            if (ctor != null) execCtorBody(cls, ctor, object, args, null);
            return;
        }
        if (parent != null) {
            Env env = ctorEnv(cls, ctor, object, args);
            activeEnvs.push(env);
            try {
                List<Object> superArgs = new ArrayList<>();
                for (Ast.Expr a : explicit.args) superArgs.add(eval(a, env));
                runConstructor(parent, object, superArgs);
                initFields(cls, object, env);
                for (Ast.Stmt s : ctor.body.statements) {
                    if (s != explicit) exec(s, env);
                }
            } catch (ReturnSignal ignored) {
                // 构造器中的 return 不返回值，直接结束初始化
            } finally {
                activeEnvs.pop();
            }
            return;
        }
        initFields(cls, object, null);
        if (ctor != null) execCtorBody(cls, ctor, object, args, null);
    }

    private Env ctorEnv(Ast.ClassDecl cls, Ast.ConstructorDecl ctor, ZObject object, List<Object> args) {
        Env env = new Env(null);
        env.define("$this", object);
        env.define("$class", cls.qualifiedName());
        for (int i = 0; i < ctor.params.size(); i++) {
            Ast.Param p = ctor.params.get(i);
            ZType target = eraseGen(p.type, cls, null);
            env.define(p.name, coerce(i < args.size() ? args.get(i) : target.zeroValue(), target), target);
        }
        return env;
    }

    private void execCtorBody(Ast.ClassDecl cls, Ast.ConstructorDecl ctor, ZObject object,
                              List<Object> args, Ast.SuperCall skip) {
        Env env = ctorEnv(cls, ctor, object, args);
        activeEnvs.push(env);
        try {
            for (Ast.Stmt s : ctor.body.statements) {
                if (s != skip) exec(s, env);
            }
        } catch (ReturnSignal ignored) {
            // 构造器中的 return 不返回值
        } finally {
            activeEnvs.pop();
        }
    }

    private void initFields(Ast.ClassDecl cls, ZObject object, Env env) {
        Env fieldEnv = env == null ? new Env(null) : env;
        if (env == null) {
            fieldEnv.define("$this", object);
            fieldEnv.define("$class", cls.qualifiedName());
        }
        for (Ast.FieldDecl field : cls.fields) {
            if (field.isStatic) continue;
            ZType fieldType = eraseGen(field.type, cls, null);
            Object value = field.initializer == null
                    ? fieldType.zeroValue()
                    : coerce(eval(field.initializer, fieldEnv), fieldType);
            object.fields.put(field.name, value);
        }
    }

    private void exec(Ast.Stmt stmt, Env env) {
        if (stmt instanceof Ast.Block) {
            Env blockEnv = new Env(env);
            for (Ast.Stmt s : ((Ast.Block) stmt).statements) exec(s, blockEnv);
            return;
        }
        if (stmt instanceof Ast.VarDecl) {
            Ast.VarDecl v = (Ast.VarDecl) stmt;
            Object value = v.initializer == null ? v.type.zeroValue() : coerce(eval(v.initializer, env), v.type);
            env.define(v.name, value, v.type);
            return;
        }
        if (stmt instanceof Ast.ExprStmt) {
            eval(((Ast.ExprStmt) stmt).expr, env);
            return;
        }
        if (stmt instanceof Ast.If) {
            Ast.If s = (Ast.If) stmt;
            if (truthy(eval(s.condition, env))) exec(s.thenBranch, env);
            else if (s.elseBranch != null) exec(s.elseBranch, env);
            return;
        }
        if (stmt instanceof Ast.While) {
            Ast.While s = (Ast.While) stmt;
            while (truthy(eval(s.condition, env))) {
                try {
                    exec(s.body, env);
                } catch (BreakSignal b) {
                    break;
                } catch (ContinueSignal c) {
                    // 继续下一轮
                }
            }
            return;
        }
        if (stmt instanceof Ast.For) {
            Ast.For s = (Ast.For) stmt;
            Env loopEnv = new Env(env);
            if (s.init != null) exec(s.init, loopEnv);
            while (s.condition == null || truthy(eval(s.condition, loopEnv))) {
                try {
                    exec(s.body, loopEnv);
                } catch (BreakSignal b) {
                    break;
                } catch (ContinueSignal c) {
                    // continue 仍执行 update
                }
                if (s.update != null) eval(s.update, loopEnv);
            }
            return;
        }
        if (stmt instanceof Ast.DoWhile) {
            Ast.DoWhile s = (Ast.DoWhile) stmt;
            do {
                try {
                    exec(s.body, env);
                } catch (BreakSignal b) {
                    break;
                } catch (ContinueSignal ignored) {
                    // 继续到条件判断
                }
            } while (truthy(eval(s.condition, env)));
            return;
        }
        if (stmt instanceof Ast.Try) {
            Ast.Try s = (Ast.Try) stmt;
            Object thrown = null;
            boolean pending = false;
            RuntimeException controlSignal = null;
            try {
                exec(s.body, new Env(env));
            } catch (ZThrowSignal sig) {
                thrown = sig.payload;
                pending = true;
            } catch (RuntimeException failure) {
                // return / break / continue 是解释器控制流信号：先执行 finally，再继续向外传播。
                if (failure instanceof ReturnSignal || failure instanceof BreakSignal
                        || failure instanceof ContinueSignal) {
                    controlSignal = failure;
                } else {
                    // 原生调用 / 运行时底层异常（如 Socket 写入失败）统一包装为 Z 异常对象，
                    // 使 try/catch(Exception) 能捕获并让宿主线程维持存活。
                    thrown = wrapRuntimeFailure(failure);
                    pending = true;
                }
            }
            if (controlSignal != null) {
                if (s.finallyBlock != null) exec(s.finallyBlock, new Env(env));
                throw controlSignal;
            }
            if (pending) {
                for (Ast.Catch c : s.catches) {
                    boolean matched = false;
                    for (int ci = 0; ci < c.types.size(); ci++) {
                        String raw = c.resolvedNames != null && ci < c.resolvedNames.size()
                                ? c.resolvedNames.get(ci) : c.types.get(ci).className;
                        Ast.ClassDecl catchCls = raw == null ? null : classDecl(raw);
                        String target = catchCls == null ? raw : catchCls.qualifiedName();
                        if (thrown instanceof ZObject && ((ZObject) thrown).isInstanceOf(target)) {
                            matched = true;
                            break;
                        }
                    }
                    if (matched) {
                        Env catchEnv = new Env(env);
                        catchEnv.define(c.name, thrown);
                        try {
                            exec(c.body, catchEnv);
                        } finally {
                            if (s.finallyBlock != null) exec(s.finallyBlock, new Env(env));
                        }
                        return;
                    }
                }
            }
            if (s.finallyBlock != null) exec(s.finallyBlock, new Env(env));
            if (pending) throw new ZThrowSignal(thrown);
            return;
        }
        if (stmt instanceof Ast.Synchronized) {
            Ast.Synchronized s = (Ast.Synchronized) stmt;
            Object lock = eval(s.lock, env);
            Monitors.enter(lock);
            try {
                exec(s.body, new Env(env));
            } finally {
                Monitors.exit(lock);
            }
            return;
        }
        if (stmt instanceof Ast.Throw) {
            throw new ZThrowSignal(eval(((Ast.Throw) stmt).value, env));
        }
        if (stmt instanceof Ast.Assert) {
            Ast.Assert s = (Ast.Assert) stmt;
            if (Assertions.enabled() && !truthy(eval(s.condition, env))) {
                Ast.Expr msg = s.message == null
                        ? new Ast.Literal(s.token, "Assertion failed", ZType.STRING) : s.message;
                Ast.New err = new Ast.New(s.token, "std.lang.AssertionError",
                        Collections.singletonList(msg));
                throw new ZThrowSignal(eval(err, env));
            }
            return;
        }
        if (stmt instanceof Ast.ForEach) {
            Ast.ForEach f = (Ast.ForEach) stmt;
            Object source = eval(f.source, env);
            ZType elem = f.elemType.erase();
            if (f.arraySource) {
                ZArray arr = (ZArray) source;
                for (Object item : arr.data) {
                    Env loop = new Env(env);
                    loop.define(f.name, coerce(item, elem), elem);
                    exec(f.body, loop);
                }
            } else {
                ZObject iterator = asObject(callMethod(asObject(source), "iterator", Collections.emptyList()));
                while (Boolean.TRUE.equals(coerce(callMethod(iterator, "hasNext", Collections.emptyList()), ZType.BOOLEAN))) {
                    Object item = callMethod(iterator, "next", Collections.emptyList());
                    Env loop = new Env(env);
                    loop.define(f.name, coerce(item, elem), elem);
                    exec(f.body, loop);
                }
            }
            return;
        }
        if (stmt instanceof Ast.SuperCall || stmt instanceof Ast.ThisCall) return;
        if (stmt instanceof Ast.Break) throw new BreakSignal();
        if (stmt instanceof Ast.Continue) throw new ContinueSignal();
        if (stmt instanceof Ast.Return) {
            Ast.Return r = (Ast.Return) stmt;
            throw new ReturnSignal(r.value == null ? null : eval(r.value, env));
        }
        throw new IllegalStateException("未知语句: " + stmt);
    }

    private Object eval(Ast.Expr expr, Env env) {
        if (expr instanceof Ast.Literal) {
            Ast.Literal lit = (Ast.Literal) expr;
            if (lit.type.isString()) {
                String text = (String) lit.value;
                ObjectTable t = table();
                return t == null ? new ZString(0, text) : t.intern(text);
            }
            return lit.value;
        }
        if (expr instanceof Ast.Var) return readVar((Ast.Var) expr, env);
        if (expr instanceof Ast.This) {
            Object self = env.get("$this");
            if (self == null) throw new IllegalStateException("this 只能在实例方法中使用");
            return self;
        }
        if (expr instanceof Ast.Binary) {
            Ast.Binary b = (Ast.Binary) expr;
            if (b.op.type == TokenType.AND_AND) {
                if (!truthy(eval(b.left, env))) return false;
                return truthy(eval(b.right, env));
            }
            if (b.op.type == TokenType.OR_OR) {
                if (truthy(eval(b.left, env))) return true;
                return truthy(eval(b.right, env));
            }
            return Values.binary(b.op.type, eval(b.left, env), eval(b.right, env), table());
        }
        if (expr instanceof Ast.Unary) {
            Ast.Unary u = (Ast.Unary) expr;
            if (u.op.type == TokenType.INCREMENT || u.op.type == TokenType.DECREMENT) {
                Object old = readTarget(u.operand, env);
                Object next = Values.binary(u.op.type == TokenType.INCREMENT ? TokenType.PLUS : TokenType.MINUS, old, 1);
                writeTarget(u.operand, next, env);
                return next;
            }
            return Values.unary(u.op.type, eval(u.operand, env));
        }
        if (expr instanceof Ast.Postfix) {
            Ast.Postfix p = (Ast.Postfix) expr;
            Object old = readTarget(p.target, env);
            Object next = Values.binary(p.op.type == TokenType.INCREMENT ? TokenType.PLUS : TokenType.MINUS, old, 1);
            writeTarget(p.target, next, env);
            return old;
        }
        if (expr instanceof Ast.Assign) {
            Ast.Assign a = (Ast.Assign) expr;
            Object value = eval(a.value, env);
            if (a.op.type != TokenType.ASSIGN) {
                Object current = readTarget(a.target, env);
                TokenType binaryOp = compoundBase(a.op.type);
                value = Values.binary(binaryOp, current, value, table());
            }
            writeTarget(a.target, value, env);
            return value;
        }
        if (expr instanceof Ast.FieldAccess) {
            Ast.FieldAccess f = (Ast.FieldAccess) expr;
            String owner = staticFieldOwner(f.object, f.name, env);
            if (owner != null) {
                if (bridge != null && !classes.containsKey(owner) && bridge.hasStaticField(owner, f.name)) {
                    return bridge.getStaticField(owner, f.name);
                }
                ensureInitialized(owner);
                return staticStore.get(owner, f.name);
            }
            Object target = eval(f.object, env);
            if (target instanceof ZArray) {
                if ("length".equals(f.name)) return ((ZArray) target).length();
                throw new IllegalStateException("数组没有字段 " + f.name);
            }
            ZObject object = asObject(target);
            if (!object.fields.containsKey(f.name)) {
                throw new IllegalStateException(object.className + " 没有字段 " + f.name);
            }
            return object.fields.get(f.name);
        }
        if (expr instanceof Ast.Index) {
            Ast.Index idx = (Ast.Index) expr;
            Object target = eval(idx.target, env);
            if (!(target instanceof ZArray)) throw new IllegalStateException("不是数组: " + target);
            return ((ZArray) target).get(((Number) eval(idx.index, env)).intValue());
        }
        if (expr instanceof Ast.ArrayNew) {
            Ast.ArrayNew n = (Ast.ArrayNew) expr;
            int size = ((Number) eval(n.size, env)).intValue();
            if (size < 0) throw new IllegalArgumentException("数组长度不能为负: " + size);
            return new ZArray(n.elementType.erase(), size);
        }
        if (expr instanceof Ast.ArrayInit) {
            Ast.ArrayInit init = (Ast.ArrayInit) expr;
            ZType elem = init.elementType.erase();
            List<Object> values = new ArrayList<>();
            for (Ast.Expr e : init.elements) values.add(coerce(eval(e, env), elem));
            return new ZArray(elem, values);
        }
        if (expr instanceof Ast.Call) return evalCall((Ast.Call) expr, env);
        if (expr instanceof Ast.Lambda) {
            Ast.Lambda lambda = (Ast.Lambda) expr;
            long oid = heap != null ? heap.alloc(lambda.interfaceName,
                    java.util.Collections.singletonList(lambda.interfaceName)).oid
                    : (table() == null ? 0 : table().allocateOid());
            ZClosure closure = new ZClosure(oid, lambda.interfaceName, lambda, env);
            if (heap == null && table() != null) table().put(closure);
            return closure;
        }
        if (expr instanceof Ast.New) {
            Ast.New n = (Ast.New) expr;
            List<Object> args = new ArrayList<>();
            for (Ast.Expr a : n.args) args.add(eval(a, env));
            return newObject(n.className, args);
        }
        if (expr instanceof Ast.Cast) {
            Ast.Cast c = (Ast.Cast) expr;
            ZType castType = eraseCastType(c.type, env);
            return Values.cast(eval(c.value, env), castType, table());
        }
        if (expr instanceof Ast.Ternary) {
            Ast.Ternary t = (Ast.Ternary) expr;
            return truthy(eval(t.condition, env)) ? eval(t.thenExpr, env) : eval(t.elseExpr, env);
        }
        throw new IllegalStateException("未知表达式: " + expr);
    }

    private Object evalCall(Ast.Call call, Env env) {
        // count(ClassName)：类名是标识符而非变量，必须在参数求值前处理。
        if (call.callee instanceof Ast.Var
                && "count".equals(((Ast.Var) call.callee).name)) {
            String className = z.lang.Sema.qualifiedNameOf(call.args.get(0));
            int value = instanceCount != null
                    ? instanceCount.applyAsInt(className)
                    : countInHeap(className);
            return value;
        }
        String nativeName = z.lang.Sema.qualifiedNameOf(call.callee);
        if (nativeName != null && natives != null && natives.contains(nativeName)) {
            NativeRegistry.Entry entry = natives.find(nativeName);
            List<Object> args = new ArrayList<>();
            for (int i = 0; i < call.args.size(); i++) {
                Object value = eval(call.args.get(i), env);
                if (i < entry.paramTypes.size()) value = coerce(value, entry.paramTypes.get(i));
                args.add(value);
            }
            return entry.fn.invoke(args,
                    new NativeRegistry.Context(out, table(), natives.annotations(), natives));
        }
        List<Object> args = new ArrayList<>();
        for (Ast.Expr a : call.args) args.add(eval(a, env));
        if (call.varargsPack) {
            int fixed = call.varargsFixed;
            List<Object> packed = new ArrayList<>(args.subList(0, fixed));
            packed.add(new ZArray(call.varargsElemType, args.subList(fixed, args.size())));
            args = packed;
        }

        if (call.callee instanceof Ast.Var) {
            String name = ((Ast.Var) call.callee).name;
            if (name.equals("print")) {
                if (args.size() != 1) throw new IllegalStateException("print 需要 1 个参数");
                out.accept(Values.print(args.get(0)));
                return null;
            }
            if (env.contains(name)) throw new IllegalStateException("变量 " + name + " 不可调用");
            if (call.staticImportOwner != null) {
                String lib = resolveLibraryClass(call.staticImportOwner);
                if (lib != null) return bridge.callStatic(lib, name, args);
                Ast.ClassDecl cls = classDecl(call.staticImportOwner);
                if (cls != null) {
                    ensureInitialized(cls.name);
                    Ast.MethodDecl m = selectMethod(cls, name, args, true);
                    if (m == null) throw new IllegalStateException(cls.name + " 没有匹配的静态方法 " + name);
                    return call(m, null, cls.qualifiedName(), packVarargs(m, cls, args));
                }
            }
            if (functions.containsKey(name)) {
                return callFunction(name, packVarargs(functions.get(name), null, args));
            }

            Object self = env.get("$this");
            if (self != null) {
                Ast.ClassDecl cls = classDecl(((ZObject) self).className);
                if (cls != null) {
                    Ast.MethodDecl m = selectMethod(cls, name, args, false);
                    if (m != null) return call(m, (ZObject) self, packVarargs(m, cls, args));
                }
            }
            String className = (String) env.get("$class");
            Ast.ClassDecl current = className == null ? null : classDecl(className);
            if (current != null) {
                Ast.MethodDecl m = selectMethod(current, name, args, true);
                if (m != null) return call(m, null, current.qualifiedName(), packVarargs(m, current, args));
            }
            throw new IllegalStateException("未定义函数或方法: " + name);
        }

        if (call.callee instanceof Ast.FieldAccess) {
            Ast.FieldAccess f = (Ast.FieldAccess) call.callee;
            String ownerName = z.lang.Sema.qualifiedNameOf(f.object);
            if (ownerName != null && env.get(ownerName) == null) {
                if ("String".equals(ownerName)) return StringMethods.invokeStatic(table(), f.name, args);
                int dot = ownerName.lastIndexOf('.');
                if (dot < 0 || env.get(ownerName.substring(0, dot)) == null) {
                    String lib = resolveLibraryClass(ownerName);
                    if (lib != null) return bridge.callStatic(lib, f.name, args);
                    Ast.ClassDecl ref = classDecl(ownerName);
                    if (ref != null) {
                        ensureInitialized(ref.name);
                        Ast.MethodDecl m = selectMethod(ref, f.name, args, true);
                        if (m == null) throw new IllegalStateException(ref.name + " 没有匹配的静态方法 " + f.name);
                        return call(m, null, ref.qualifiedName(), packVarargs(m, ref, args));
                    }
                }
            }
            if (f.object instanceof Ast.Super) {
                ZObject self = asObject(env.get("$this"));
                // super 按词法所属类解析，而不是按运行时对象类，避免重写链中的递归。
                String lexicalClass = (String) env.get("$class");
                Ast.ClassDecl parent = parentOf(classDecl(lexicalClass));
                Ast.MethodDecl m = parent == null ? null : selectMethod(parent, f.name, args, false);
                if (m == null) throw new IllegalStateException("父类没有匹配的方法 " + f.name);
                return call(m, self, parent.qualifiedName(), packVarargs(m, parent, args));
            }
            ZObject object = asObject(eval(f.object, env));
            if (object instanceof ZString) {
                return StringMethods.invoke(table(), (ZString) object, f.name, args);
            }
            if (object instanceof ZClosure) return callClosure((ZClosure) object, args);
            if (ProxySupport.isProxy(object)) {
                return ProxySupport.dispatch(object, f.name, args, natives.reflector(), table());
            }
            Ast.ClassDecl cls = classDecl(object.className);
            // 无包名的本地/Catalog 类优先于标准库同名类的短名解析。
            if (cls != null && (!object.className.contains(".")
                    || bridge == null || !bridge.hasClass(object.className))) {
                Ast.MethodDecl local = selectMethod(cls, f.name, args, false);
                if (local == null) throw new IllegalStateException(cls.name + " 没有匹配的方法 " + f.name);
                return call(local, object, packVarargs(local, cls, args));
            }
            if (bridge != null && bridge.hasClass(object.className)) {
                return bridge.callMethod(object, f.name, args);
            }
            if (cls == null) throw new IllegalStateException("未定义类: " + object.className);
            Ast.MethodDecl m = selectMethod(cls, f.name, args, false);
            if (m == null) throw new IllegalStateException(cls.name + " 没有匹配的方法 " + f.name);
            return call(m, object, packVarargs(m, cls, args));
        }

        throw new IllegalStateException("不支持的调用目标: " + call.callee);
    }

    /** 按方法名 + 实参运行时类型选择重载；接口接收者按实际对象分派到实现类。 */
    private Ast.MethodDecl selectMethod(Ast.ClassDecl cls, String name,
                                        List<Object> args, boolean requireStatic) {
        List<Ast.MethodDecl> candidates = new ArrayList<>();
        for (Ast.ClassDecl p = cls; p != null; p = parentOf(p)) {
            candidates.addAll(p.methods);
            for (String ifaceName : p.interfaces) {
                Ast.ClassDecl iface = classDecl(ifaceName);
                if (iface != null) collectDefaultMethods(iface, candidates, new java.util.HashSet<String>());
            }
        }
        if (cls.isInterface) {
            for (Ast.ClassDecl other : classes.values()) {
                if (!other.isInterface && other.isInstanceOfInterface(cls.qualifiedName())) {
                    candidates.addAll(other.methods);
                }
            }
        }
        Ast.MethodDecl best = null;
        int bestRank = Integer.MAX_VALUE;
        for (Ast.MethodDecl m : candidates) {
            if (!m.name.equals(name)) continue;
            if (requireStatic && !m.isStatic) continue;
            boolean isVarargs = !m.params.isEmpty() && m.params.get(m.params.size() - 1).isVarargs;
            int fixed = m.params.size() - (isVarargs ? 1 : 0);
            if (args.size() < fixed || (!isVarargs && args.size() != m.params.size())) continue;
            boolean directArray = false;
            if (isVarargs) {
                directArray = args.size() == fixed + 1
                        && matchesParam(eraseGen(m.params.get(fixed).type, cls, m), args.get(fixed));
            }
            boolean ok = true;
            int rank = 0;
            for (int i = 0; i < args.size(); i++) {
                ZType paramType = (isVarargs && i >= fixed && !directArray)
                        ? m.params.get(fixed).type.elementType
                        : m.params.get(Math.min(i, fixed)).type;
                if (paramType == null) { ok = false; break; }
                ZType expected = eraseGen(paramType, cls, m);
                if (!matchesParam(expected, args.get(i))) { ok = false; break; }
                rank += Math.max(0, expected.rank());
            }
            if (ok && rank < bestRank) { best = m; bestRank = rank; }
        }
        return best;
    }

    /** 递归收集接口链上的 default 方法，供实现类实例调用。 */
    private void collectDefaultMethods(Ast.ClassDecl iface, List<Ast.MethodDecl> out,
                                       java.util.Set<String> seen) {
        if (iface == null || !seen.add(iface.qualifiedName())) return;
        for (Ast.MethodDecl m : iface.methods) {
            if (m.isDefault || (m.body != null && !m.isStatic && !m.isAbstract)) out.add(m);
        }
        for (String parent : iface.interfaces) collectDefaultMethods(classDecl(parent), out, seen);
    }

    /** 把可变参数调用的尾部实参打包为数组；直接传数组或普通参数时原样返回。 */
    private List<Object> packVarargs(Ast.MethodDecl m, Ast.ClassDecl cls, List<Object> args) {
        if (m == null || m.params.isEmpty() || !m.params.get(m.params.size() - 1).isVarargs) return args;
        int fixed = m.params.size() - 1;
        if (args.size() < fixed) return args;
        ZType arrayType = eraseGen(m.params.get(fixed).type, cls, m).erase();
        if (args.size() == fixed + 1 && matchesParam(arrayType, args.get(fixed))) return args;
        List<Object> out = new ArrayList<>(args.subList(0, fixed));
        out.add(new ZArray(arrayType.elementType, args.subList(fixed, args.size())));
        return out;
    }

    private static boolean matchesParam(ZType type, Object value) {
        if (value == null) return type.isReference();
        if (type.isArray()) {
            return value instanceof ZArray
                    && ((ZArray) value).elementType.equals(type.elementType.erase());
        }
        if (type.isReference()) {
            if (Values.primitiveOfWrapper(type.className) != null) return true;
            if (value instanceof ZArray) return type.className == null;
            return value instanceof ZObject
                    && (type.className == null || ((ZObject) value).isInstanceOf(type.className));
        }
        if (value instanceof ZObject && Values.primitiveOfWrapper(((ZObject) value).className) != null) return true;
        return Values.convertSafe(value, type) != null;
    }

    private Object readTarget(Ast.Expr target, Env env) {
        if (target instanceof Ast.Var) return readVar((Ast.Var) target, env);
        if (target instanceof Ast.FieldAccess || target instanceof Ast.Index) return eval(target, env);
        throw new IllegalStateException("非法赋值目标: " + target);
    }

    private void writeTarget(Ast.Expr target, Object value, Env env) {
        if (target instanceof Ast.Var) {
            String name = ((Ast.Var) target).name;
            String owner = ownerStaticField(name, env);
            if (owner != null) {
                ensureInitialized(owner);
                Ast.FieldDecl fd = findDeclaredField(classDecl(owner), name);
                staticStore.put(owner, name, fd == null ? value : coerce(value, eraseGen(fd.type, classDecl(owner), null)));
                return;
            }
            env.set(name, coerce(value, env.typeOf(name)));
            return;
        }
        if (target instanceof Ast.FieldAccess) {
            Ast.FieldAccess f = (Ast.FieldAccess) target;
            String owner = staticFieldOwner(f.object, f.name, env);
            if (owner != null) {
                if (bridge != null && !classes.containsKey(owner) && bridge.hasStaticField(owner, f.name)) {
                    bridge.putStaticField(owner, f.name, value);
                    return;
                }
                ensureInitialized(owner);
                Ast.ClassDecl cls = classDecl(owner);
                Ast.FieldDecl fd = findDeclaredField(cls, f.name);
                staticStore.put(owner, f.name, fd == null || cls == null
                        ? value : coerce(value, eraseGen(fd.type, cls, null)));
                return;
            }
            ZObject object = asObject(eval(f.object, env));
            if (!object.fields.containsKey(f.name)) throw new IllegalStateException("没有字段 " + f.name);
            Ast.ClassDecl cls = classDecl(object.className);
            Ast.FieldDecl fd = findDeclaredField(cls, f.name);
            object.fields.put(f.name, fd == null || cls == null
                    ? value : coerce(value, eraseGen(fd.type, cls, null)));
            return;
        }
        if (target instanceof Ast.Index) {
            Ast.Index idx = (Ast.Index) target;
            Object array = eval(idx.target, env);
            if (!(array instanceof ZArray)) throw new IllegalStateException("不是数组: " + array);
            ZArray zarr = (ZArray) array;
            zarr.set(((Number) eval(idx.index, env)).intValue(), coerce(value, zarr.elementType));
            return;
        }
        throw new IllegalStateException("非法赋值目标: " + target);
    }

    private Object readVar(Ast.Var var, Env env) {
        if (env.contains(var.name)) return env.get(var.name);
        if (var.staticImportOwner != null) {
            String owner = resolveLibraryClass(var.staticImportOwner);
            if (owner != null) return bridge.getStaticField(owner, var.name);
            Ast.ClassDecl cls = classDecl(var.staticImportOwner);
            if (cls != null) {
                ensureInitialized(cls.name);
                return staticStore.get(cls.qualifiedName(), var.name);
            }
        }
        String owner = ownerStaticField(var.name, env);
        if (owner != null) {
            ensureInitialized(owner);
            return staticStore.get(owner, var.name);
        }
        throw new IllegalStateException("未定义变量: " + var.name);
    }

    private Object coerce(Object value, ZType target) {
        return target == null ? value : Values.convertWithTable(value, target, table());
    }

    private Ast.FieldDecl findDeclaredField(Ast.ClassDecl cls, String name) {
        for (Ast.ClassDecl p = cls; p != null; p = parentOf(p)) {
            for (Ast.FieldDecl f : p.fields) if (f.name.equals(name)) return f;
        }
        return null;
    }

    /** 当前类方法体内无类名引用的静态字段。 */
    private String ownerStaticField(String name, Env env) {
        String className = (String) env.get("$class");
        Ast.ClassDecl cls = className == null ? null : classDecl(className);
        if (cls == null) return null;
        for (Ast.FieldDecl f : cls.fields) {
            if (f.name.equals(name) && f.isStatic) return cls.qualifiedName();
        }
        return null;
    }

    /** 未注入数据平面计数源时，退回统计当前堆内的存活对象。 */
    private int countInHeap(String className) {
        if (heap == null) return 0;
        int n = 0;
        for (ZObject obj : heap.objects()) {
            if (obj != null && className.equals(obj.className)) n++;
        }
        return n;
    }

    private static ZObject asObject(Object value) {
        if (value == null) throw new IllegalStateException("空引用访问字段或方法");
        if (!(value instanceof ZObject)) throw new IllegalStateException("不是对象: " + value);
        return (ZObject) value;
    }

    private static boolean truthy(Object value) {
        if (!(value instanceof Boolean)) throw new IllegalStateException("条件必须是 boolean: " + value);
        return (Boolean) value;
    }

    private static TokenType compoundBase(TokenType op) {
        switch (op) {
            case PLUS_ASSIGN: return TokenType.PLUS;
            case MINUS_ASSIGN: return TokenType.MINUS;
            case STAR_ASSIGN: return TokenType.STAR;
            case SLASH_ASSIGN: return TokenType.SLASH;
            case PERCENT_ASSIGN: return TokenType.PERCENT;
            case AND_ASSIGN: return TokenType.BIT_AND;
            case OR_ASSIGN: return TokenType.BIT_OR;
            case XOR_ASSIGN: return TokenType.BIT_XOR;
            case SHL_ASSIGN: return TokenType.SHL;
            case SHR_ASSIGN: return TokenType.SHR;
            case USHR_ASSIGN: return TokenType.USHR;
            default: throw new IllegalArgumentException("不是复合赋值: " + op);
        }
    }

    static final class Env {
        private final Map<String, Object> values = new HashMap<>();
        private final Map<String, ZType> types = new HashMap<>();
        private final Env parent;

        Env(Env parent) { this.parent = parent; }

        void define(String name, Object value) { define(name, value, null); }

        void define(String name, Object value, ZType type) {
            values.put(name, value);
            if (type != null) types.put(name, type);
        }

        ZType typeOf(String name) {
            if (types.containsKey(name)) return types.get(name);
            return parent == null ? null : parent.typeOf(name);
        }

        /** 当前作用域及父链的所有值，供 GC 根集遍历。 */
        List<Object> allValues() {
            List<Object> all = new ArrayList<>(values.values());
            if (parent != null) all.addAll(parent.allValues());
            return all;
        }

        boolean contains(String name) {
            return values.containsKey(name) || (parent != null && parent.contains(name));
        }

        Object get(String name) {
            if (values.containsKey(name)) return values.get(name);
            if (parent != null) return parent.get(name);
            return null;
        }

        void set(String name, Object value) {
            if (values.containsKey(name)) {
                values.put(name, value);
            } else if (parent != null) {
                parent.set(name, value);
            } else {
                throw new IllegalStateException("未定义变量: " + name);
            }
        }
    }

    private static final class ReturnSignal extends RuntimeException {
        final Object value;
        ReturnSignal(Object value) { this.value = value; }
    }

    private static final class BreakSignal extends RuntimeException {}
    private static final class ContinueSignal extends RuntimeException {}
}
