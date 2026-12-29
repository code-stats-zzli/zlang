package z.vm;

import z.compiler.Bytecode;
import z.lang.TokenType;
import z.lang.ZType;
import z.runtime.Assertions;
import z.runtime.NativeRegistry;
import z.runtime.Generics;
import z.runtime.Monitors;
import z.runtime.ObjectTable;
import z.runtime.ProxySupport;
import z.runtime.StaticStore;
import z.runtime.StringMethods;
import z.runtime.TypeHierarchy;
import z.runtime.Values;
import z.runtime.ZArray;
import z.runtime.ZClosure;
import z.runtime.ZObject;
import z.runtime.ZString;
import z.runtime.ZThrowSignal;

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

public final class Vm {
    private final Bytecode.ProgramCode program;
    private final Consumer<String> out;
    /** 内置 count(ClassName) 的数据源；未注入时返回 0。 */
    private final ToIntFunction<String> instanceCount;
    /** 统一对象表供给器：字符串字面量驻留与对象分配走同一张表。 */
    private final Supplier<ObjectTable> storeSupplier;
    /** 原生函数白名单，与解释器共用。 */
    private final NativeRegistry natives;
    /** 外部 .zbc 类库（无源码，仅字节码与签名）。 */
    private final Map<String, Bytecode.ClassCode> library;
    /** 解析后的全量类表与父类型表：program/library 在构造后不可变，缓存以避免每次查询重建。 */
    private final Map<String, Bytecode.ClassCode> resolvedClasses;
    private final Map<String, List<String>> resolvedParents;
    /** 类静态字段存储；与解释器共享同一实例。 */
    private final StaticStore staticStore;
    /** 类库回调源码对象方法时的回派钩子（源码直跑模式由引擎注入）。 */
    public interface MethodCallback {
        Object call(ZObject object, String name, List<Object> args);
    }
    private final MethodCallback callback;
    private final java.util.function.Consumer<ZObject> allocationSink;
    private final ThreadLocal<Deque<Frame>> activeFrames =
            ThreadLocal.withInitial(java.util.ArrayDeque::new);

    public Vm(Bytecode.ProgramCode program, Consumer<String> out) {
        this(program, out, null, null, NativeRegistry.standard(), Collections.emptyMap());
    }

    public Vm(Bytecode.ProgramCode program, Consumer<String> out,
              ToIntFunction<String> instanceCount) {
        this(program, out, instanceCount, null, NativeRegistry.standard(), Collections.emptyMap());
    }

    public Vm(Bytecode.ProgramCode program, Consumer<String> out,
              ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier) {
        this(program, out, instanceCount, storeSupplier, NativeRegistry.standard(), Collections.emptyMap());
    }

    public Vm(Bytecode.ProgramCode program, Consumer<String> out,
              ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier,
              NativeRegistry natives) {
        this(program, out, instanceCount, storeSupplier, natives, Collections.emptyMap());
    }

    public Vm(Bytecode.ProgramCode program, Consumer<String> out,
              ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier,
              NativeRegistry natives, Map<String, Bytecode.ClassCode> library) {
        this(program, out, instanceCount, storeSupplier, natives, library, new StaticStore());
    }

    public Vm(Bytecode.ProgramCode program, Consumer<String> out,
              ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier,
              NativeRegistry natives, Map<String, Bytecode.ClassCode> library,
              StaticStore staticStore) {
        this(program, out, instanceCount, storeSupplier, natives, library, staticStore, null);
    }

    public Vm(Bytecode.ProgramCode program, Consumer<String> out,
              ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier,
              NativeRegistry natives, Map<String, Bytecode.ClassCode> library,
              StaticStore staticStore, MethodCallback callback) {
        this(program, out, instanceCount, storeSupplier, natives, library, staticStore, callback, null);
    }

    /** 带对象分配监听的构造器：把字节码路径创建的对象登记进统一对象堆参与 GC。 */
    public Vm(Bytecode.ProgramCode program, Consumer<String> out,
              ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier,
              NativeRegistry natives, Map<String, Bytecode.ClassCode> library,
              StaticStore staticStore, MethodCallback callback,
              java.util.function.Consumer<ZObject> allocationSink) {
        this.program = program;
        this.out = out;
        this.instanceCount = instanceCount;
        this.storeSupplier = storeSupplier;
        this.natives = natives;
        this.library = library == null ? Collections.emptyMap() : library;
        this.staticStore = staticStore == null ? new StaticStore() : staticStore;
        this.callback = callback;
        this.allocationSink = allocationSink;
        Map<String, Bytecode.ClassCode> all = new HashMap<>(z.compiler.Compiler.builtinClassCodes());
        all.putAll(program.classes);
        all.putAll(this.library);
        this.resolvedClasses = all;
        Map<String, List<String>> parents = new HashMap<>();
        for (Bytecode.ClassCode cls : all.values()) {
            List<String> direct = new ArrayList<>();
            if (cls.superClass != null) direct.add(cls.superClass);
            direct.addAll(cls.interfaces);
            parents.put(cls.name, direct);
        }
        this.resolvedParents = parents;
        if (this.natives != null) initReflection();
    }

    /** 当前线程字节码调用帧中的对象引用，供对象堆 GC 作为根集。 */
    public Iterable<Object> rootSource() {
        return () -> new Iterator<Object>() {
            private final Iterator<Frame> frames = activeFrames.get().iterator();
            private Iterator<Object> current = Collections.emptyIterator();

            @Override public boolean hasNext() {
                while (!current.hasNext()) {
                    if (!frames.hasNext()) return false;
                    Frame frame = frames.next();
                    List<Object> roots = new ArrayList<>(frame.stack);
                    roots.addAll(frame.locals.values());
                    if (frame.self != null) roots.add(frame.self);
                    current = roots.iterator();
                }
                return true;
            }

            @Override public Object next() { return current.next(); }
        };
    }

    /** 装配基于已加载 Z 类字节码的受限反射元数据与回调。 */
    private void initReflection() {
        java.util.Map<String, java.util.List<String>> methods = new java.util.LinkedHashMap<>();
        java.util.Map<String, java.util.List<String>> members = new java.util.LinkedHashMap<>();
        java.util.Map<String, String> returns = new java.util.LinkedHashMap<>();
        java.util.ArrayList<Bytecode.ClassCode> all = new java.util.ArrayList<>(program.classes.values());
        all.addAll(library.values());
        for (Bytecode.ClassCode cc : all) {
            java.util.Set<String> names = new java.util.TreeSet<>();
            for (Bytecode.MethodCode m : cc.methods.values()) {
                if ("<clinit>".equals(m.name)) continue;
                names.add(m.name);
                ZType ret = m.genericReturnType == null ? m.returnType : m.genericReturnType;
                if (ret != null) returns.put(cc.name + "#" + m.name, ret.descriptor());
            }
            methods.put(cc.name, new java.util.ArrayList<>(names));
            java.util.Set<String> fields = new java.util.TreeSet<>();
            for (Bytecode.FieldCode f : cc.fields) fields.add(f.name);
            members.put(cc.name, new java.util.ArrayList<>(fields));
        }
        natives.mergeReflectMetadata(methods, members, returns);
        natives.setReflectorIfAbsent(new NativeRegistry.Reflector() {
            @Override public ZObject newInstance(String className, List<Object> args) {
                return Vm.this.newObject(className, args);
            }
            @Override public Object invoke(ZObject object, String methodName, List<Object> args) {
                return Vm.this.callMethod(object, methodName, args);
            }
            @Override public Object invokeStatic(String className, String methodName, List<Object> args) {
                return Vm.this.callStatic(className, methodName, args);
            }
        });
    }

    public StaticStore staticStore() { return staticStore; }

    /** 首次访问类时初始化静态字段与 static {} 块；重入时直接返回。 */
    private void ensureInitialized(String name) {
        Bytecode.ClassCode cls = classCode(name);
        if (cls == null) return;
        synchronized (staticStore.initLock(cls.name)) {
            if (!staticStore.markIfNeeded(cls.name)) return;
            if (cls.superClass != null) ensureInitialized(cls.superClass);
            for (Bytecode.FieldCode f : cls.staticFields) {
                staticStore.define(cls.name, f.name, f.type.zeroValue());
            }
            if (cls.staticInitializer != null) {
                invoke(cls.staticInitializer, Collections.emptyList(), null);
            }
        }
    }

    /** 按短名解析已加载类（源码类与标准库优先于内核兼容引导类）。 */
    public String resolveShortName(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        if (program.classes.containsKey(raw) || library.containsKey(raw)) return raw;
        if (raw.contains(".")) return resolvedClasses.containsKey(raw) ? raw : null;
        String packaged = null;
        for (String name : allClasses().keySet()) {
            packaged = considerShortName(packaged, name, raw);
            if ("".equals(packaged)) return null;
        }
        for (String name : library.keySet()) {
            if (resolvedClasses.containsKey(name)) continue;
            packaged = considerShortName(packaged, name, raw);
            if ("".equals(packaged)) return null;
        }
        if (packaged != null) return packaged;
        return z.compiler.Compiler.builtinClassCodes().containsKey(raw) ? raw : null;
    }

    /** 短名唯一匹配判定：null=尚未匹配，""=存在歧义，其余=匹配到的全限定名。 */
    private static String considerShortName(String packaged, String name, String raw) {
        if (!name.endsWith("." + raw)) return packaged;
        if (packaged == null) return name;
        if (packaged.startsWith("std.")) return name;
        if (name.startsWith("std.")) return packaged;
        return "";
    }

    private Map<String, Bytecode.ClassCode> allClasses() {
        return resolvedClasses;
    }

    /** 按全限定名或唯一短名查找源码类 / 类库类；动态依赖类直读可变 library，卸载后不会残留快照。 */
    private Bytecode.ClassCode classCode(String name) {
        String resolved = resolveShortName(name);
        if (resolved == null) return null;
        Bytecode.ClassCode cls = resolvedClasses.get(resolved);
        return cls != null ? cls : library.get(resolved);
    }

    private Map<String, List<String>> directParents() {
        return resolvedParents;
    }

    private ObjectTable table() {
        return storeSupplier == null ? null : storeSupplier.get();
    }

    public Object runMain(List<Object> args) {
        Bytecode.MethodCode main = program.functions.get("main");
        if (main == null) throw new IllegalStateException("字节码中没有 main 入口");
        return invoke(main, args, null);
    }

    public Object callFunction(String name, List<Object> args) {
        Bytecode.MethodCode method = program.functions.get(name);
        if (method == null) throw new IllegalStateException("未定义函数: " + name);
        return invoke(method, args, null);
    }

    private Object invokeClosure(ZClosure closure, List<Object> args) {
        if (closure.functionName == null && closure.lambda != null && callback != null) {
            return callback.call(closure, closure.samName, args);
        }
        Bytecode.MethodCode fn = program.functions.get(closure.functionName);
        if (fn == null) throw new IllegalStateException("未定义 Lambda 函数: " + closure.functionName);
        List<Object> all = new ArrayList<>(closure.capturedValues);
        int captured = closure.capturedValues.size();
        int offset = Math.max(0, fn.paramTypes.size() - captured);
        for (int i = 0; i < args.size() && i < offset; i++) {
            ZType target = captured + i < fn.paramTypes.size() ? fn.paramTypes.get(captured + i) : ZType.OBJECT;
            all.add(coerce(args.get(i), target));
        }
        return invoke(fn, all, null);
    }

    public Object callMethod(ZObject object, String name, List<Object> args) {
        if (object instanceof ZString) return StringMethods.invoke(table(), (ZString) object, name, args);
        if (object instanceof ZClosure) return invokeClosure((ZClosure) object, args);
        if (ProxySupport.isProxy(object)) {
            return ProxySupport.dispatch(object, name, args, natives.reflector(), table());
        }
        Bytecode.ClassCode cls = classCode(object.className);
        if (cls == null) {
            if (callback != null) return callback.call(object, name, args);
            throw new IllegalStateException("未定义类: " + object.className);
        }
        ensureInitialized(cls.name);
        Bytecode.MethodCode method = findMethod(cls, name, args, false);
        if (method == null) throw new IllegalStateException(object.className + " 没有匹配的方法 " + name);
        return invoke(method, args, object);
    }

    /** 调用类库（或源码类）的静态方法。 */
    public Object callStatic(String className, String name, List<Object> args) {
        if ("String".equals(className)) return StringMethods.invokeStatic(table(), name, args);
        Bytecode.ClassCode cls = classCode(className);
        if (cls == null) throw new IllegalStateException("未定义类: " + className);
        ensureInitialized(cls.name);
        Bytecode.MethodCode method = findMethod(cls, name, args, true);
        if (method == null) throw new IllegalStateException(cls.name + " 没有匹配的静态方法 " + name);
        return invoke(method, args, null);
    }

    /** 读取已加载类的静态字段（供源码解释器跨库访问）。 */
    public boolean hasStaticField(String className, String name) {
        return fieldType(className, name) != null;
    }

    public Object getStaticField(String className, String name) {
        ensureInitialized(className);
        return staticStore.get(className, name);
    }

    public Object putStaticField(String className, String name, Object value) {
        ensureInitialized(className);
        Object coerced = coerce(value, fieldType(className, name));
        staticStore.put(className, name, coerced);
        return coerced;
    }

    public ZObject newObject(String className, List<Object> args) {
        if ("String".equals(className)) throw new IllegalStateException("String 是内置类，请使用字符串字面量创建");
        Bytecode.ClassCode cls = classCode(className);
        if (cls == null) throw new IllegalStateException("未定义类: " + className);
        if (cls.isAbstract) throw new IllegalStateException("不能实例化 abstract 类: " + cls.name);
        ensureInitialized(cls.name);
        ObjectTable t = table();
        if (!resolvedParents.containsKey(cls.name)) {
            List<String> direct = new ArrayList<>();
            if (cls.superClass != null) direct.add(cls.superClass);
            direct.addAll(cls.interfaces);
            resolvedParents.put(cls.name, direct);
        }
        List<String> parents = TypeHierarchy.collect(directParents(), cls.name);
        ZObject object = t == null ? new ZObject(0, cls.name, parents)
                : new ZObject(t.allocateOid(), cls.name, parents);
        if (t != null) t.put(object);
        if (allocationSink != null) allocationSink.accept(object);
        List<String> lineage = new ArrayList<>();
        for (Bytecode.ClassCode p = cls; p != null; ) {
            lineage.add(0, p.name);
            p = p.superClass == null ? null : classCode(p.superClass);
        }
        for (String name : lineage) {
            Bytecode.ClassCode ancestor = classCode(name);
            if (ancestor != null) {
                for (Bytecode.FieldCode field : ancestor.fields) {
                    object.fields.put(field.name, field.type.zeroValue());
                }
            }
        }
        Bytecode.MethodCode ctor = matchConstructor(cls, args);
        if (ctor != null) invoke(ctor, args, object);
        else if (!args.isEmpty()) throw new IllegalStateException(cls.name + " 没有匹配的构造器");
        return object;
    }

    private Bytecode.MethodCode matchConstructor(Bytecode.ClassCode cls, List<Object> args) {
        List<String> typeParams = cls == null ? Collections.emptyList() : cls.typeParams;
        for (Bytecode.MethodCode ctor : cls.constructors) {
            if (ctor.paramTypes.size() != args.size()) continue;
            boolean match = true;
            for (int i = 0; i < args.size(); i++) {
                if (!matchesParam(Generics.erase(ctor.paramTypes.get(i), typeParams), args.get(i))) {
                    match = false;
                    break;
                }
            }
            if (match) return ctor;
        }
        return null;
    }

    private Object coerce(Object value, ZType target) {
        return target == null ? value : Values.convertWithTable(value, target, table());
    }

    private List<String> typeParamsOf(String className) {
        Bytecode.ClassCode cls = classCode(className);
        return cls == null ? Collections.emptyList() : cls.typeParams;
    }

    private ZType eraseType(ZType type, String className) {
        return type == null ? null : Generics.erase(type, typeParamsOf(className));
    }

    private Object invoke(Bytecode.MethodCode method, List<Object> args, ZObject self) {
        if (method.isAbstract) throw new IllegalStateException("不能调用抽象方法: " + method.owner + "." + method.name);
        Frame frame = new Frame(method, self);
        frame.locals.put("$this", self);
        frame.locals.put("$class", method.owner);
        Bytecode.ClassCode ownerCls = classCode(method.owner);
        List<String> typeParams = ownerCls == null ? Collections.emptyList() : ownerCls.typeParams;
        for (int i = 0; i < method.params.size(); i++) {
            ZType target = Generics.erase(method.paramTypes.get(i), typeParams);
            Object value = i < args.size() ? args.get(i) : target.zeroValue();
            frame.locals.put(method.params.get(i), coerce(value, target));
        }
        Deque<Frame> frames = activeFrames.get();
        frames.push(frame);
        try {
            return execute(method, frame);
        } finally {
            frames.pop();
        }
    }

    private Object execute(Bytecode.MethodCode method, Frame frame) {
        List<Bytecode.Instr> code = method.code;
        int pc = 0;
        ZThrowSignal pending = null;
        Object returnValue = null;
        boolean returning = false;
        try {
        while (pc < code.size()) {
          try {
            Bytecode.Instr ins = code.get(pc++);
            switch (ins.op) {
                case NOP:
                    break;
                case PUSH_CONST:
                    frame.stack.add(ins.a);
                    break;
                case LDC_STRING: {
                    String text = (String) ins.a;
                    ObjectTable t = table();
                    frame.stack.add(t == null ? new ZString(0, text) : t.intern(text));
                    break;
                }
                case LOAD:
                    String loadName = (String) ins.a;
                    if (!frame.locals.containsKey(loadName)) throw new IllegalStateException("未定义局部变量: " + loadName);
                    frame.stack.add(frame.locals.get(loadName));
                    break;
                case STORE: {
                    String name = (String) ins.a;
                    ZType localType = eraseType(frame.method.localTypes.get(name), frame.method.owner);
                    try {
                        frame.locals.put(name, coerce(pop(frame), localType));
                    } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException(frame.method.owner + "." + frame.method.name
                                + " 局部变量 " + name + "(" + localType + "): " + e.getMessage(), e);
                    }
                    break;
                }
                case LOAD_FIELD: {
                    ZObject object = asObject(pop(frame));
                    if (!object.fields.containsKey(ins.a)) throw new IllegalStateException("没有字段 " + ins.a);
                    frame.stack.add(object.fields.get(ins.a));
                    break;
                }
                case STORE_FIELD: {
                    Object value = pop(frame);
                    ZObject object = asObject(pop(frame));
                    value = coerce(value, fieldType(object.className, (String) ins.a));
                    object.fields.put((String) ins.a, value);
                    frame.stack.add(value);
                    break;
                }
                case DUP:
                    frame.stack.add(frame.stack.get(frame.stack.size() - 1));
                    break;
                case DUP2: {
                    int size = frame.stack.size();
                    if (size < 2) throw new IllegalStateException("栈不足，无法 DUP2");
                    Object top = frame.stack.get(size - 1);
                    Object next = frame.stack.get(size - 2);
                    frame.stack.add(next);
                    frame.stack.add(top);
                    break;
                }
                case SWAP: {
                    Object a = pop(frame);
                    Object b = pop(frame);
                    frame.stack.add(a);
                    frame.stack.add(b);
                    break;
                }
                case POP:
                    pop(frame);
                    break;
                case ADD: case SUB: case MUL: case DIV: case REM:
                case EQ: case NE: case LT: case LE: case GT: case GE:
                case BIT_AND: case BIT_OR: case BIT_XOR: case SHL: case SHR: case USHR: {
                    Object right = pop(frame);
                    Object left = pop(frame);
                    frame.stack.add(Values.binary(binaryToken(ins.op), left, right, table()));
                    break;
                }
                case NEG: case BANG: case BIT_NOT:
                    frame.stack.add(Values.unary(unaryToken(ins.op), pop(frame)));
                    break;
                case CONVERT:
                    frame.stack.add(Values.cast(pop(frame),
                            eraseType((ZType) ins.a, frame.method.owner), table()));
                    break;
                case JMP: {
                    int next = target(ins.a);
                    releaseMonitors(frame, next);
                    pc = next;
                    break;
                }
                case JMP_IF_FALSE: {
                    Object cond = pop(frame);
                    if (!(cond instanceof Boolean)) throw new IllegalStateException("条件必须是 boolean");
                    if (!(Boolean) cond) pc = target(ins.a);
                    break;
                }
                case JMP_IF_TRUE: {
                    Object cond = pop(frame);
                    if (!(cond instanceof Boolean)) throw new IllegalStateException("条件必须是 boolean");
                    if ((Boolean) cond) pc = target(ins.a);
                    break;
                }
                case CALL: {
                    int count = (Integer) ins.b;
                    List<Object> args = popArgs(frame, count);
                    String name = (String) ins.a;
                    Bytecode.MethodCode target = program.functions.get(name);
                    if (target != null) {
                        frame.stack.add(invoke(target, args, null));
                    } else {
                        ZObject self = (ZObject) frame.locals.get("$this");
                        if (self != null && ProxySupport.isProxy(self)) {
                            frame.stack.add(ProxySupport.dispatch(self, name, args,
                                    natives.reflector(), table()));
                            break;
                        }
                        // 与解释器一致：裸调用的方法按运行时对象类型虚分派，保证子类重写生效。
                        Bytecode.ClassCode cls = self != null
                                ? classCode(self.className)
                                : classCode((String) frame.locals.get("$class"));
                        boolean requireStatic = self == null;
                        Bytecode.MethodCode m = cls == null ? null : findMethod(cls, name, args, requireStatic);
                        if (m == null) throw new IllegalStateException("未定义函数或方法: " + name);
                        frame.stack.add(invoke(m, args, m.isStatic ? null : self));
                    }
                    break;
                }
                case CALL_VIRTUAL: {
                    int count = (Integer) ins.b;
                    List<Object> args = popArgs(frame, count);
                    ZObject object = asObject(pop(frame));
                    if (object instanceof ZString) {
                        frame.stack.add(StringMethods.invoke(table(), (ZString) object, (String) ins.a, args));
                        break;
                    }
                    if (object instanceof ZClosure) {
                        frame.stack.add(invokeClosure((ZClosure) object, args));
                        break;
                    }
                    if (ProxySupport.isProxy(object)) {
                        frame.stack.add(ProxySupport.dispatch(object, (String) ins.a, args,
                                natives.reflector(), table()));
                        break;
                    }
                    Bytecode.ClassCode cls = classCode(object.className);
                    if (cls == null) {
                        if (callback != null) {
                            frame.stack.add(callback.call(object, (String) ins.a, args));
                            break;
                        }
                        throw new IllegalStateException("未定义类: " + object.className);
                    }
                    Bytecode.MethodCode m = findMethod(cls, (String) ins.a, args, false);
                    if (m == null) throw new IllegalStateException(object.className + " 没有匹配的方法 " + ins.a);
                    frame.stack.add(invoke(m, args, object));
                    break;
                }
                case CALL_STATIC: {
                    int count = (Integer) ins.b;
                    List<Object> args = popArgs(frame, count);
                    String target = (String) ins.a;
                    int dot = target.lastIndexOf('.');
                    if (dot < 0) throw new IllegalStateException("非法静态方法目标: " + target);
                    frame.stack.add(callStatic(target.substring(0, dot), target.substring(dot + 1), args));
                    break;
                }
                case CALL_SUPER: {
                    String parent = (String) ins.a;
                    List<Object> args = popArgs(frame, (Integer) ins.b);
                    Bytecode.ClassCode parentCls = classCode(parent);
                    Bytecode.MethodCode ctor = parentCls == null ? null : matchConstructor(parentCls, args);
                    if (ctor != null) {
                        invoke(ctor, args, frame.self);
                    } else if (!args.isEmpty()) {
                        throw new IllegalStateException(parent + " 没有匹配的构造器");
                    }
                    break;
                }
                case INVOKE_THIS: {
                    List<Object> args = popArgs(frame, (Integer) ins.a);
                    Bytecode.ClassCode ownerCls = classCode((String) frame.locals.get("$class"));
                    Bytecode.MethodCode target = ownerCls == null ? null : matchConstructor(ownerCls, args);
                    if (target == null || target == frame.method) {
                        throw new IllegalStateException("构造器 this(...) 委托目标无效");
                    }
                    invoke(target, args, frame.self);
                    break;
                }
                case INVOKE_SUPER: {
                    List<Object> args = popArgs(frame, (Integer) ins.b);
                    String target = (String) ins.a;
                    int dot = target.lastIndexOf('.');
                    if (dot < 0) throw new IllegalStateException("非法 super 调用: " + target);
                    Bytecode.ClassCode lexical = classCode(target.substring(0, dot));
                    String methodName = target.substring(dot + 1);
                    Bytecode.ClassCode parent = lexical == null || lexical.superClass == null
                            ? null : classCode(lexical.superClass);
                    Bytecode.MethodCode found = null;
                    for (Bytecode.ClassCode p = parent; p != null; ) {
                        found = findMethod(p, methodName, args, false);
                        if (found != null) break;
                        p = p.superClass == null ? null : classCode(p.superClass);
                    }
                    if (found == null) throw new IllegalStateException("父类没有匹配的方法 " + methodName);
                    frame.stack.add(invoke(found, args, frame.self));
                    break;
                }
                case GET_STATIC: {
                    String key = (String) ins.a;
                    int dot = key.lastIndexOf('.');
                    if (dot < 0) throw new IllegalStateException("非法静态字段: " + key);
                    String owner = key.substring(0, dot);
                    ensureInitialized(owner);
                    frame.stack.add(staticStore.get(owner, key.substring(dot + 1)));
                    break;
                }
                case PUT_STATIC: {
                    String key = (String) ins.a;
                    int dot = key.lastIndexOf('.');
                    if (dot < 0) throw new IllegalStateException("非法静态字段: " + key);
                    String owner = key.substring(0, dot);
                    ensureInitialized(owner);
                    String fieldName = key.substring(dot + 1);
                    Object value = coerce(pop(frame), fieldType(owner, fieldName));
                    staticStore.put(owner, fieldName, value);
                    frame.stack.add(value);
                    break;
                }
                case NEW: {
                    int count = (Integer) ins.b;
                    List<Object> args = popArgs(frame, count);
                    frame.stack.add(newObject((String) ins.a, args));
                    break;
                }
                case NEW_ARRAY: {
                    int size = ((Number) pop(frame)).intValue();
                    if (size < 0) throw new IllegalArgumentException("数组长度不能为负: " + size);
                    frame.stack.add(new ZArray((ZType) ins.a, size));
                    break;
                }
                case ARRAY_LOAD: {
                    int index = ((Number) pop(frame)).intValue();
                    ZArray array = asArray(pop(frame));
                    frame.stack.add(array.get(index));
                    break;
                }
                case ARRAY_STORE: {
                    Object value = pop(frame);
                    int index = ((Number) pop(frame)).intValue();
                    ZArray array = asArray(pop(frame));
                    value = coerce(value, array.elementType);
                    array.set(index, value);
                    frame.stack.add(value);
                    break;
                }
                case ARRAY_LENGTH: {
                    Object target = pop(frame);
                    try {
                        frame.stack.add(asArray(target).length());
                    } catch (IllegalStateException e) {
                        throw new IllegalStateException(frame.method.owner + "." + frame.method.name
                                + " ARRAY_LENGTH: " + e.getMessage(), e);
                    }
                    break;
                }
                case ARRAY_INC: {
                    int index = ((Number) pop(frame)).intValue();
                    ZArray array = asArray(pop(frame));
                    Object old = array.get(index);
                    int delta = ((Number) ins.a).intValue();
                    Object next = Values.binary(delta > 0 ? TokenType.PLUS : TokenType.MINUS, old, Math.abs(delta));
                    array.set(index, coerce(next, array.elementType));
                    frame.stack.add(Boolean.TRUE.equals(ins.b) ? next : old);
                    break;
                }
                case CLOSURE: {
                    String payload = (String) ins.a;
                    int sep = payload.indexOf('#');
                    String iface = payload.substring(0, sep);
                    String fnName = payload.substring(sep + 1);
                    @SuppressWarnings("unchecked")
                    List<String> captured = (List<String>) ins.b;
                    List<Object> values = new ArrayList<>();
                    for (int i = 0; i < captured.size(); i++) values.add(pop(frame));
                    Collections.reverse(values);
                    ObjectTable t = table();
                    long oid = t == null ? 0 : t.allocateOid();
                    ZClosure closure = new ZClosure(oid, iface, fnName, values,
                            Collections.emptyList(), Collections.emptyList(), ZType.OBJECT);
                    if (t != null) t.put(closure);
                    frame.stack.add(closure);
                    break;
                }
                case EXTERN: {
                    int count = (Integer) ins.b;
                    List<Object> args = popArgs(frame, count);
                    String name = (String) ins.a;
                    NativeRegistry.Entry entry = natives == null ? null : natives.find(name);
                    if (entry == null) throw new IllegalStateException("未注册的原生函数: " + name);
                    for (int i = 0; i < args.size() && i < entry.paramTypes.size(); i++) {
                        args.set(i, coerce(args.get(i), entry.paramTypes.get(i)));
                    }
                    frame.stack.add(entry.fn.invoke(args,
                            new NativeRegistry.Context(out, table(), natives.annotations(), natives)));
                    break;
                }
                case PRINT:
                    out.accept(Values.print(pop(frame)));
                    frame.stack.add(null);
                    break;
                case INSTANCES: {
                    String className = (String) ins.a;
                    int value = instanceCount != null ? instanceCount.applyAsInt(className)
                            : countInTable(className);
                    frame.stack.add(value);
                    break;
                }
                case ASSERT: {
                    Object cond = pop(frame);
                    Object msg = pop(frame);
                    if (Assertions.enabled() && !(cond instanceof Boolean)) {
                        throw new IllegalStateException("assert 条件必须是 boolean");
                    }
                    if (Assertions.enabled() && !((Boolean) cond)) {
                        throw new ZThrowSignal(newObject("std.lang.AssertionError",
                                Collections.singletonList(msg == null ? "Assertion failed" : msg)));
                    }
                    break;
                }
                case THROW:
                    throw new ZThrowSignal(pop(frame));
                case RETHROW:
                    if (pending == null && returning) {
                        Bytecode.ExceptionEntry outer = findFinallyHandler(method, pc - 1);
                        if (outer != null) {
                            pc = outer.target;
                            break;
                        }
                        releaseAllMonitors(frame);
                        return returnValue;
                    }
                    throw pending == null ? new ZThrowSignal(null) : pending;
                case MONITOR_ENTER: {
                    Object lock = pop(frame);
                    Monitors.enter(lock);
                    frame.monitors.add(new MonitorScope(lock, pc - 1, target(ins.a)));
                    break;
                }
                case MONITOR_EXIT: {
                    if (frame.monitors.isEmpty()) throw new IllegalStateException("未持有对象监视器");
                    Monitors.exit(frame.monitors.remove(frame.monitors.size() - 1).lock);
                    break;
                }
                case RETURN: {
                    Object result = frame.stack.isEmpty() ? null : pop(frame);
                    result = method.returnType.isVoid() ? null
                            : coerce(result, eraseType(method.returnType, method.owner));
                    // return/break/continue 离开 try 时必须先执行 finally，再继续传播返回值。
                    Bytecode.ExceptionEntry fin = findFinallyHandler(method, pc - 1);
                    if (fin != null) {
                        returning = true;
                        returnValue = result;
                        pc = fin.target;
                        break;
                    }
                    releaseAllMonitors(frame);
                    return result;
                }
                case HALT:
                    releaseAllMonitors(frame);
                    return null;
                default:
                    throw new IllegalStateException("未知指令: " + ins.op);
            }
          } catch (ZThrowSignal sig) {
            pending = sig;
            Bytecode.ExceptionEntry handler = findHandler(method, pc - 1, sig.payload);
            if (handler == null) throw sig;
            frame.stack.add(sig.payload);
            pc = handler.target;
          }
        }
        return null;
        } finally {
            releaseAllMonitors(frame);
        }
    }

    /** 非正常跳转（break/continue/return/异常）离开 synchronized 作用域时释放监视器。 */
    private static void releaseMonitors(Frame frame, int nextPc) {
        while (!frame.monitors.isEmpty()) {
            MonitorScope top = frame.monitors.get(frame.monitors.size() - 1);
            if (nextPc >= top.startPc && nextPc < top.endPc) break;
            Monitors.exit(frame.monitors.remove(frame.monitors.size() - 1).lock);
        }
    }

    private static void releaseAllMonitors(Frame frame) {
        while (!frame.monitors.isEmpty()) {
            Monitors.exit(frame.monitors.remove(frame.monitors.size() - 1).lock);
        }
    }

    /** 未注入宿主计数源时，从统一对象表统计存活实例。 */
    private int countInTable(String className) {
        ObjectTable t = table();
        if (t == null || className == null) return 0;
        int n = 0;
        for (z.runtime.ZObject obj : t.all()) {
            if (className.equals(obj.className)) n++;
        }
        if (n > 0 || !className.contains(".")) return n;
        String shortName = className.substring(className.lastIndexOf('.') + 1);
        for (z.runtime.ZObject obj : t.all()) {
            if (obj.className.endsWith("." + shortName)) n++;
        }
        return n;
    }

    /** 查找覆盖 pc 的最内层 finally 处理器（catchType == null）。 */
    private static Bytecode.ExceptionEntry findFinallyHandler(Bytecode.MethodCode method, int pc) {
        for (Bytecode.ExceptionEntry entry : method.handlers) {
            if (entry.catchType == null && pc >= entry.from && pc < entry.to) return entry;
        }
        return null;
    }

    /** 按异常抛出位置与类型查找 catch；无匹配时返回 finally 处理器。 */
    private static Bytecode.ExceptionEntry findHandler(Bytecode.MethodCode method, int pc, Object payload) {
        Bytecode.ExceptionEntry fallback = null;
        for (Bytecode.ExceptionEntry entry : method.handlers) {
            if (pc < entry.from || pc >= entry.to) continue;
            if (entry.catchType == null) {
                fallback = entry;
                continue;
            }
            if (payload instanceof ZObject && ((ZObject) payload).isInstanceOf(entry.catchType)) return entry;
        }
        return fallback;
    }

    /** 按方法名 + 实参运行时类型选择重载；接口接收者按实现类分派。 */
    private Bytecode.MethodCode findMethod(Bytecode.ClassCode cls, String name,
                                           List<Object> args, boolean requireStatic) {
        List<Bytecode.MethodCode> candidates = new ArrayList<>();
        for (Bytecode.ClassCode p = cls; p != null; ) {
            candidates.addAll(p.methods.values());
            for (String iface : p.interfaces) {
                collectDefaultMethods(classCode(iface), candidates, new java.util.HashSet<String>());
            }
            p = p.superClass == null ? null : classCode(p.superClass);
        }
        if (cls.isInterface) {
            for (Bytecode.ClassCode other : allClasses().values()) {
                if (other.isInterface || !other.interfaces.contains(cls.name)) continue;
                candidates.addAll(other.methods.values());
            }
        }
        Bytecode.MethodCode best = null;
        int bestRank = Integer.MAX_VALUE;
        for (Bytecode.MethodCode m : candidates) {
            if (!m.name.equals(name)) continue;
            if (requireStatic && !m.isStatic) continue;
            if (m.paramTypes.size() != args.size()) continue;
            boolean ok = true;
            int rank = 0;
            for (int i = 0; i < args.size(); i++) {
                ZType expected = Generics.erase(m.paramTypes.get(i), typeParamsOf(m.owner));
                if (!matchesParam(expected, args.get(i))) { ok = false; break; }
                rank += Math.max(0, expected.rank());
            }
            if (ok && rank < bestRank) { best = m; bestRank = rank; }
        }
        return best;
    }

    /** 递归收集接口链上的 default 方法，供实现类实例调用。 */
    private void collectDefaultMethods(Bytecode.ClassCode iface,
                                       List<Bytecode.MethodCode> out, java.util.Set<String> seen) {
        if (iface == null || !seen.add(iface.name)) return;
        for (Bytecode.MethodCode m : iface.methods.values()) {
            if (m.isDefault || (!m.isStatic && !m.isAbstract && !m.code.isEmpty())) out.add(m);
        }
        for (String parent : iface.interfaces) collectDefaultMethods(classCode(parent), out, seen);
    }

    private ZType fieldType(String className, String name) {
        for (Bytecode.ClassCode p = classCode(className); p != null;
             p = p.superClass == null ? null : classCode(p.superClass)) {
            for (Bytecode.FieldCode f : p.fields) {
                if (f.name.equals(name)) return Generics.erase(f.type, p.typeParams);
            }
            for (Bytecode.FieldCode f : p.staticFields) {
                if (f.name.equals(name)) return Generics.erase(f.type, p.typeParams);
            }
        }
        return null;
    }

    private static boolean matchesParam(ZType type, Object value) {
        if (value == null) return type.isReference();
        if (type.isArray()) {
            return value instanceof ZArray
                    && ((ZArray) value).elementType.equals(type.elementType.erase());
        }
        if (type.isReference()) {
            if (Values.primitiveOfWrapper(type.className) != null) return true;
            if (type.className == null) return true; // Object 接受任意值（基本类型自动装箱）
            if (value instanceof ZArray) return false;
            return value instanceof ZObject && ((ZObject) value).isInstanceOf(type.className);
        }
        if (value instanceof ZObject && Values.primitiveOfWrapper(((ZObject) value).className) != null) return true;
        return Values.convertSafe(value, type) != null;
    }

    private static ZArray asArray(Object value) {
        if (!(value instanceof ZArray)) throw new IllegalStateException("不是数组: " + value);
        return (ZArray) value;
    }

    private static List<Object> popArgs(Frame frame, int count) {
        List<Object> args = new ArrayList<>();
        for (int i = 0; i < count; i++) args.add(0, pop(frame));
        return args;
    }

    private static Object pop(Frame frame) {
        if (frame.stack.isEmpty()) throw new IllegalStateException("栈空");
        return frame.stack.remove(frame.stack.size() - 1);
    }

    private static int target(Object value) {
        if (value instanceof Number) return ((Number) value).intValue();
        throw new IllegalStateException("跳转目标未解析: " + value);
    }

    private static ZObject asObject(Object value) {
        if (!(value instanceof ZObject)) throw new IllegalStateException("空引用或不是对象: " + value);
        return (ZObject) value;
    }

    private static TokenType binaryToken(Bytecode.Op op) {
        switch (op) {
            case ADD: return TokenType.PLUS;
            case SUB: return TokenType.MINUS;
            case MUL: return TokenType.STAR;
            case DIV: return TokenType.SLASH;
            case REM: return TokenType.PERCENT;
            case EQ: return TokenType.EQ;
            case NE: return TokenType.NE;
            case LT: return TokenType.LT;
            case LE: return TokenType.LE;
            case GT: return TokenType.GT;
            case GE: return TokenType.GE;
            case BIT_AND: return TokenType.BIT_AND;
            case BIT_OR: return TokenType.BIT_OR;
            case BIT_XOR: return TokenType.BIT_XOR;
            case SHL: return TokenType.SHL;
            case SHR: return TokenType.SHR;
            case USHR: return TokenType.USHR;
            default: throw new IllegalArgumentException("不是二元运算: " + op);
        }
    }

    private static TokenType unaryToken(Bytecode.Op op) {
        switch (op) {
            case NEG: return TokenType.MINUS;
            case BANG: return TokenType.BANG;
            case BIT_NOT: return TokenType.BIT_NOT;
            default: throw new IllegalArgumentException("不是一元运算: " + op);
        }
    }

    private static final class MonitorScope {
        final Object lock;
        final int startPc;
        final int endPc;

        MonitorScope(Object lock, int startPc, int endPc) {
            this.lock = lock;
            this.startPc = startPc;
            this.endPc = endPc;
        }
    }

    private static final class Frame {
        final Map<String, Object> locals = new HashMap<>();
        final List<Object> stack = new ArrayList<>();
        final List<MonitorScope> monitors = new ArrayList<>();
        final Bytecode.MethodCode method;
        final ZObject self;

        Frame(Bytecode.MethodCode method, ZObject self) {
            this.method = method;
            this.self = self;
        }
    }
}
