package z.compiler;

import z.lang.Parser;
import z.lang.Sema;
import z.lang.Token;
import z.lang.TokenType;
import z.lang.ZType;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public final class Compiler {
    private static final AtomicInteger FOR_EACH_SEQ = new AtomicInteger();
    private final Ast.Program program;
    private final Bytecode.ProgramCode out = new Bytecode.ProgramCode();
    private final Set<String> functionNames = new HashSet<>();
    private final Map<String, String> classNames = new HashMap<>();
    private final Map<String, String> superNames = new HashMap<>();
    private final Map<String, Set<String>> staticFieldNames = new HashMap<>();
    private final NativeRegistry natives;
    /** @Retention("SOURCE") 注解名集合：仅保留在源码，不写入 .zbc。 */
    private final Set<String> sourceRetained = new HashSet<>();
    private final List<Ast.Lambda> lambdas = new ArrayList<>();
    private final AtomicInteger LAMBDA_SEQ = new AtomicInteger();

    private Compiler(Ast.Program program, NativeRegistry natives,
                     List<Ast.ClassDecl> externalSignatures) {
        this.program = program;
        this.natives = natives;
        for (Ast.MethodDecl f : program.functions) functionNames.add(f.name);
        // 先登记外部类库签名，源码类 extends 外部类时才能解析父类。
        if (externalSignatures != null) registerNames(externalSignatures);
        registerNames(program.classes);
        sourceRetained.addAll(sourceRetainedAnnotations(program.classes));
    }

    /** 扫描 @interface 声明上的 @Retention("SOURCE")，返回仅保留在源码中的注解名。 */
    public static Set<String> sourceRetainedAnnotations(List<Ast.ClassDecl> decls) {
        Set<String> out = new HashSet<>();
        for (Ast.ClassDecl c : decls) {
            if (!c.isAnnotation) continue;
            for (Ast.Annotation meta : c.annotations) {
                String name = meta.name.contains(".")
                        ? meta.name.substring(meta.name.lastIndexOf('.') + 1) : meta.name;
                if (!"Retention".equals(name)) continue;
                Ast.Expr v = meta.values.get("value");
                if (v instanceof Ast.Literal && "SOURCE".equals(((Ast.Literal) v).value)) {
                    out.add(c.name);
                    out.add(c.qualifiedName());
                }
            }
        }
        return out;
    }

    private void registerNames(List<Ast.ClassDecl> decls) {
        for (Ast.ClassDecl c : decls) {
            String full = c.qualifiedName();
            classNames.put(full, full);
            String simple = c.name;
            classNames.putIfAbsent(simple, full);
            Set<String> statics = new HashSet<>();
            for (Ast.FieldDecl f : c.fields) if (f.isStatic) statics.add(f.name);
            staticFieldNames.put(full, statics);
        }
        for (Ast.ClassDecl c : decls) {
            if (c.superClass != null) {
                String resolved = resolveClass(c.superClass);
                if (resolved != null) superNames.put(c.qualifiedName(), resolved);
            }
        }
    }

    private boolean isStaticField(String owner, String name) {
        Set<String> statics = staticFieldNames.get(owner);
        return statics != null && statics.contains(name);
    }

    /** 与 Sema.resolve 同序：当前包 > 显式 import > 唯一短名。 */
    private String resolveClass(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String direct = classNames.get(raw);
        if (direct != null) return direct;
        if (raw.contains(".")) return null;
        String pkg = program.packageName == null ? "" : program.packageName;
        if (!pkg.isEmpty() && classNames.containsKey(pkg + "." + raw)) {
            return classNames.get(pkg + "." + raw);
        }
        if (program.imports != null) {
            for (String imp : program.imports) {
                if (imp.startsWith("static ")) continue;
                if (imp.endsWith(".*")) {
                    String candidate = imp.substring(0, imp.length() - 1) + raw;
                    if (classNames.containsKey(candidate)) return classNames.get(candidate);
                } else if (imp.endsWith("." + raw) && classNames.containsKey(imp)) {
                    return classNames.get(imp);
                }
            }
        }
        return null;
    }

    private static Map<String, Bytecode.ClassCode> builtinCodes;

    /** 兼容引导：预编译内置异常签名，供未加载 stdlib 的裸程序运行，供虚拟机按需加载，不污染用户 .zbc 产物。 */
    public static synchronized Map<String, Bytecode.ClassCode> builtinClassCodes() {
        if (builtinCodes == null) {
            Ast.Program builtins = new Ast.Program("", new ArrayList<String>(),
                    Sema.builtinClasses(), new ArrayList<Ast.MethodDecl>(), new ArrayList<Ast.ExternDecl>());
            Compiler compiler = new Compiler(builtins, NativeRegistry.standard(), null);
            compiler.compileAll();
            builtinCodes = java.util.Collections.unmodifiableMap(compiler.out.classes);
        }
        return builtinCodes;
    }

    public static Bytecode.ProgramCode compile(Ast.Program program) {
        return compile(program, NativeRegistry.standard(), null);
    }

    public static Bytecode.ProgramCode compile(Ast.Program program, NativeRegistry natives) {
        return compile(program, natives, null);
    }

    /** 在已有类库符号表的条件下编译源码；符号表中的类只参与解析，不产出重复字节码。 */
    public static Bytecode.ProgramCode compile(Ast.Program program, NativeRegistry natives,
                                               List<Ast.ClassDecl> externalSignatures) {
        Compiler compiler = new Compiler(program, natives, externalSignatures);
        compiler.compileAll();
        return compiler.out;
    }

    /**
     * 独立编译一个 .z 类库单元为 ZBC3 单类字节码，不要求 main 入口。
     * 调用方仅凭产出的 .zbc 即可做类型检查与执行，无需此源码。
     */
    public static byte[] compileClassSource(String source, List<Ast.ClassDecl> externalSignatures,
                                            NativeRegistry natives) throws IOException {
        Ast.Program unit = Parser.parse(source);
        Sema.checkLibrary(unit, externalSignatures, natives);
        Bytecode.ProgramCode code = compile(unit, natives, externalSignatures);
        if (code.classes.size() != 1) {
            throw new IOException("类库单元必须恰好包含一个类，实际 " + code.classes.size());
        }
        return Zbc3.writeClass(code.classes.values().iterator().next());
    }

    private void compileAll() {
        for (Ast.ClassDecl c : program.classes) compileClass(c);
        for (Ast.MethodDecl f : program.functions) out.functions.put(f.name, compileFunction(f));
        for (Ast.Lambda lambda : lambdas) out.functions.put(lambda.functionName, compileLambda(lambda));
    }

    private Bytecode.MethodCode compileLambda(Ast.Lambda lambda) {
        Token kw = lambda.token;
        List<Ast.Param> params = new ArrayList<>();
        for (int i = 0; i < lambda.captured.size(); i++) {
            ZType capturedType = i < lambda.capturedTypes.size() ? lambda.capturedTypes.get(i) : ZType.OBJECT;
            params.add(new Ast.Param(lambda.captured.get(i), capturedType));
        }
        for (int i = 0; i < lambda.params.size(); i++) {
            Ast.Param p = lambda.params.get(i);
            ZType type = ZType.OBJECT.equals(p.type) && i < lambda.samParamTypes.size()
                    ? lambda.samParamTypes.get(i) : p.type;
            params.add(new Ast.Param(p.name, type));
        }
        Ast.Block body = lambda.block != null ? lambda.block
                : new Ast.Block(kw, java.util.Collections.singletonList(new Ast.Return(kw, lambda.body)));
        Ast.MethodDecl synthetic = new Ast.MethodDecl(lambda.functionName, lambda.returnType,
                params, body, true, false, kw);
        return compileFunction(synthetic);
    }

    private void compileClass(Ast.ClassDecl cls) {
        Bytecode.ClassCode cc = new Bytecode.ClassCode(cls.qualifiedName());
        cc.isInterface = cls.isInterface;
        cc.isFinal = cls.isFinal;
        cc.isAnnotation = cls.isAnnotation;
        cc.isAbstract = cls.isAbstract;
        cc.annotations.putAll(annotationData(cls.annotations, sourceRetained));
        if (cls.isAnnotation) {
            for (Ast.MethodDecl m : cls.methods) {
                if (m.annotationDefault != null) {
                    cc.annotationDefaults.put(m.name, annotationValue(m.annotationDefault));
                }
            }
        }
        cc.superClass = cls.superClass == null ? null : resolveClass(cls.superClass);
        for (String iface : cls.interfaces) {
            String full = resolveClass(iface);
            cc.interfaces.add(full == null ? iface : full);
        }
        cc.typeParams.addAll(cls.typeParams);
        cc.typeBounds.putAll(cls.typeBounds);
        for (Ast.FieldDecl f : cls.fields) {
            Bytecode.FieldCode fc = new Bytecode.FieldCode(f.name, eraseGeneric(f.type, cls, null));
            fc.annotations.putAll(annotationData(f.annotations, sourceRetained));
            if (f.isStatic) cc.staticFields.add(fc);
            else cc.fields.add(fc);
        }
        for (Ast.MethodDecl m : cls.methods) {
            if (m.isExtern || m.body == null) {
                // 接口、注解元素方法与 abstract 类的抽象方法不产生字节码体，但仍写入签名供无源码调用方做类型检查。
                if ((cls.isInterface || cls.isAnnotation || m.isAbstract) && !m.isExtern) {
                    Bytecode.MethodCode sig = new Bytecode.MethodCode(m.name);
                    sig.owner = cls.qualifiedName();
                    sig.isStatic = m.isStatic;
                    sig.isAbstract = true;
                    sig.isDefault = m.isDefault;
                    sig.returnType = eraseGeneric(m.returnType, cls, m);
                    sig.genericReturnType = m.returnType;
                    sig.annotations.putAll(annotationData(m.annotations, sourceRetained));
                    fillParamAnnotations(sig, m.params);
                    sig.typeParams.addAll(m.typeParams);
                    sig.typeBounds.putAll(m.typeBounds);
                    sig.throwsTypes.addAll(m.throwsTypes);
                    for (Ast.Param p : m.params) {
                        sig.params.add(p.name);
                        sig.paramTypes.add(eraseGeneric(p.type, cls, m));
                        sig.genericParamTypes.add(p.type);
                    }
                    cc.methods.put(Bytecode.methodKey(m.name, sig.paramTypes), sig);
                }
                continue;
            }
            if ("<clinit>".equals(m.name)) {
                cc.staticInitializer = compileMethod(m, cls.qualifiedName());
                continue;
            }
            List<ZType> paramTypes = new ArrayList<>();
            for (Ast.Param p : m.params) paramTypes.add(eraseGeneric(p.type, cls, m));
            Bytecode.MethodCode mc = compileMethod(m, cls.qualifiedName(), cls);
            mc.typeParams.addAll(m.typeParams);
            mc.typeBounds.putAll(m.typeBounds);
            cc.methods.put(Bytecode.methodKey(m.name, paramTypes), mc);
        }
        if (!cls.constructors.isEmpty() || hasInitializer(cls)
                || superNames.containsKey(cls.qualifiedName())) {
            compileConstructors(cls, cc);
        }
        out.classes.put(cls.qualifiedName(), cc);
    }

    private boolean hasInitializer(Ast.ClassDecl cls) {
        for (Ast.FieldDecl f : cls.fields) if (!f.isStatic && f.initializer != null) return true;
        return false;
    }

    private void compileConstructors(Ast.ClassDecl cls, Bytecode.ClassCode cc) {
        List<Ast.ConstructorDecl> ctors = cls.constructors.isEmpty()
                ? java.util.Collections.singletonList(new Ast.ConstructorDecl(new ArrayList<Ast.Param>(), null))
                : cls.constructors;
        for (Ast.ConstructorDecl ctor : ctors) {
            Bytecode.MethodCode mc = compileConstructor(cls, ctor);
            cc.constructors.add(mc);
            if (cc.constructor == null) cc.constructor = mc;
        }
    }

    private Bytecode.MethodCode compileConstructor(Ast.ClassDecl cls, Ast.ConstructorDecl ctor) {
        Bytecode.MethodCode mc = new Bytecode.MethodCode("<init>");
        mc.owner = cls.qualifiedName();
        mc.returnType = ZType.VOID;
        if (ctor != null) mc.throwsTypes.addAll(ctor.throwsTypes);
        Emitter e = new Emitter();
        e.ownerClass = cls.qualifiedName();
        e.ownerStaticFields = staticFieldNames.getOrDefault(e.ownerClass, java.util.Collections.emptySet());
        e.typeParams = cls.typeParams;
        e.typeBounds = cls.typeBounds;
        e.locals.add("$this");
        if (ctor != null) {
            for (Ast.Param p : ctor.params) {
                mc.params.add(p.name);
                mc.paramTypes.add(eraseGeneric(p.type, cls, null));
                e.locals.add(p.name);
                e.localTypes.put(p.name, eraseGeneric(p.type, cls, null));
                e.scopes.peek().put(p.name, p.name);
            }
        }
        Ast.SuperCall explicit = firstSuperCall(ctor);
        Ast.ThisCall delegated = firstThisCall(ctor);
        String parent = superNames.get(cls.qualifiedName());
        if (delegated != null) {
            // this(...) 委托：由目标构造器完成 super 调用与字段初始化，避免重复执行。
            for (Ast.Expr arg : delegated.args) e.expr(arg);
            e.emit(Bytecode.Instr.of(Bytecode.Op.INVOKE_THIS, delegated.args.size()));
        } else {
            if (parent != null) {
                if (explicit != null) {
                    for (Ast.Expr arg : explicit.args) e.expr(arg);
                    e.emit(Bytecode.Instr.of(Bytecode.Op.CALL_SUPER, parent, explicit.args.size()));
                } else {
                    e.emit(Bytecode.Instr.of(Bytecode.Op.CALL_SUPER, parent, 0));
                }
            }
            for (Ast.FieldDecl f : cls.fields) {
                if (f.initializer == null || f.isStatic) continue;
                e.emit(Bytecode.Instr.of(Bytecode.Op.LOAD, "$this"));
                e.expr(f.initializer);
                e.emit(Bytecode.Instr.of(Bytecode.Op.STORE_FIELD, f.name), Bytecode.Instr.of(Bytecode.Op.POP));
            }
            if (ctor != null && ctor.body != null) {
                e.execSkipSuper(ctor.body, explicit);
            }
        }
        e.emit(Bytecode.Instr.of(Bytecode.Op.RETURN));
        mc.code.addAll(e.finish());
        mc.handlers.addAll(e.handlers());
        mc.localTypes.putAll(e.localTypes);
        return mc;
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

    /** 结合类级与方法级类型参数及其上界执行擦除。 */
    private static ZType eraseGeneric(ZType type, Ast.ClassDecl owner, Ast.MethodDecl method) {
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.Map<String, ZType> bounds = new java.util.LinkedHashMap<>();
        if (owner != null) { names.addAll(owner.typeParams); bounds.putAll(owner.typeBounds); }
        if (method != null) { names.addAll(method.typeParams); bounds.putAll(method.typeBounds); }
        return z.runtime.Generics.erase(type, names, bounds);
    }

    private Bytecode.MethodCode compileMethod(Ast.MethodDecl m, String owner) {
        return compileMethod(m, owner, null);
    }

    private Bytecode.MethodCode compileMethod(Ast.MethodDecl m, String owner, Ast.ClassDecl ownerCls) {
        Bytecode.MethodCode mc = new Bytecode.MethodCode(m.name);
        mc.owner = owner;
        mc.returnType = m.returnType;
        mc.isStatic = m.isStatic;
        mc.isFinal = m.isFinal;
        mc.isDefault = m.isDefault;
        mc.throwsTypes.addAll(m.throwsTypes);
        mc.annotations.putAll(annotationData(m.annotations, sourceRetained));
        fillParamAnnotations(mc, m.params);
        Emitter e = new Emitter();
        e.ownerClass = owner;
        e.ownerStaticFields = staticFieldNames.getOrDefault(owner, java.util.Collections.emptySet());
        e.typeParams = m.typeParams;
        e.typeBounds = m.typeBounds;
        if (ownerCls != null) {
            // 类级类型变量也要参与方法体内的类型擦除（如 T -> Object / 上界）。
            java.util.List<String> tp = new java.util.ArrayList<>(ownerCls.typeParams);
            tp.addAll(m.typeParams);
            e.typeParams = tp;
            java.util.Map<String, ZType> tb = new java.util.LinkedHashMap<>(ownerCls.typeBounds);
            tb.putAll(m.typeBounds);
            e.typeBounds = tb;
        }
        e.locals.add("$this");
        for (Ast.Param p : m.params) {
            mc.params.add(p.name);
            mc.paramTypes.add(eraseGeneric(p.type, ownerCls, m));
            mc.genericParamTypes.add(p.type);
            e.locals.add(p.name);
            e.localTypes.put(p.name, eraseGeneric(p.type, ownerCls, m));
            e.scopes.peek().put(p.name, p.name);
        }
        mc.returnType = eraseGeneric(m.returnType, ownerCls, m);
        mc.genericReturnType = m.returnType;
        e.exec(m.body);
        if (m.returnType.isVoid()) e.emit(Bytecode.Instr.of(Bytecode.Op.RETURN));
        else e.emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, m.returnType.zeroValue()), Bytecode.Instr.of(Bytecode.Op.RETURN));
        mc.code.addAll(e.finish());
        mc.handlers.addAll(e.handlers());
        mc.localTypes.putAll(e.localTypes);
        return mc;
    }

    private Bytecode.MethodCode compileFunction(Ast.MethodDecl f) {
        Bytecode.MethodCode mc = new Bytecode.MethodCode(f.name);
        mc.owner = "<global>";
        mc.returnType = eraseGeneric(f.returnType, null, f);
        mc.typeParams.addAll(f.typeParams);
        mc.typeBounds.putAll(f.typeBounds);
        mc.isStatic = true;
        mc.throwsTypes.addAll(f.throwsTypes);
        mc.annotations.putAll(annotationData(f.annotations, sourceRetained));
        Emitter e = new Emitter();
        e.typeParams = f.typeParams;
        e.typeBounds = f.typeBounds;
        for (Ast.Param p : f.params) {
            mc.params.add(p.name);
            mc.paramTypes.add(eraseGeneric(p.type, null, f));
            e.locals.add(p.name);
            e.localTypes.put(p.name, eraseGeneric(p.type, null, f));
            e.scopes.peek().put(p.name, p.name);
        }
        e.exec(f.body);
        if (f.returnType.isVoid()) e.emit(Bytecode.Instr.of(Bytecode.Op.RETURN));
        else e.emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, mc.returnType.zeroValue()), Bytecode.Instr.of(Bytecode.Op.RETURN));
        mc.code.addAll(e.finish());
        mc.handlers.addAll(e.handlers());
        mc.localTypes.putAll(e.localTypes);
        return mc;
    }

    private final class Emitter {
        private final List<Bytecode.Instr> code = new ArrayList<>();
        private final Set<String> locals = new HashSet<>();
        private final Deque<Bytecode.Label[]> loops = new ArrayDeque<>();
        private final List<PendingHandler> pendingHandlers = new ArrayList<>();
        private final Map<String, ZType> localTypes = new LinkedHashMap<>();
        private final Deque<Map<String, String>> scopes = new ArrayDeque<>();
        private int localSeq = 0;
        private String ownerClass;

        private Emitter() {
            scopes.push(new LinkedHashMap<String, String>());
        }

        /** 按当前作用域解析源码变量名对应的字节码槽位。 */
        private String resolveLocal(String name) {
            for (Map<String, String> scope : scopes) {
                String slot = scope.get(name);
                if (slot != null) return slot;
            }
            return name;
        }

        /** 同名局部变量类型冲突时分配独立槽位，避免 localTypes 覆盖导致错误转型。 */
        private String declareLocal(String name, ZType type) {
            String slot = name;
            if (localTypes.containsKey(name) && !localTypes.get(name).equals(type)) {
                slot = name + "$" + (++localSeq);
            }
            locals.add(slot);
            localTypes.put(slot, type);
            scopes.peek().put(name, slot);
            return slot;
        }

        private Set<String> ownerStaticFields = java.util.Collections.emptySet();
        private java.util.List<String> typeParams = java.util.Collections.emptyList();
        private java.util.Map<String, ZType> typeBounds = java.util.Collections.emptyMap();

        private ZType erased(ZType type) {
            return z.runtime.Generics.erase(type, typeParams, typeBounds);
        }

        /** 当前类方法体内无类名引用的静态字段（局部变量优先）。 */
        private boolean isOwnerStatic(String name) {
            return ownerClass != null && !locals.contains(name) && ownerStaticFields.contains(name);
        }

        /** 判断表达式是否为类名（局部变量优先），返回全限定类名。 */
        private String resolveClassName(Ast.Expr expr) {
            String name = Sema.qualifiedNameOf(expr);
            if (name == null) return null;
            if (locals.contains(name)) return null;
            int dot = name.lastIndexOf('.');
            if (dot >= 0 && locals.contains(name.substring(0, dot))) return null;
            return resolveClass(name);
        }

        List<Bytecode.Instr> finish() {
            for (Bytecode.Instr ins : code) {
                if ((ins.op == Bytecode.Op.JMP || ins.op == Bytecode.Op.JMP_IF_FALSE
                        || ins.op == Bytecode.Op.JMP_IF_TRUE || ins.op == Bytecode.Op.MONITOR_ENTER)
                        && ins.a instanceof Bytecode.Label) {
                    ins.a = ((Bytecode.Label) ins.a).target;
                }
            }
            return code;
        }

        List<Bytecode.ExceptionEntry> handlers() {
            List<Bytecode.ExceptionEntry> out = new ArrayList<>();
            for (PendingHandler p : pendingHandlers) {
                Bytecode.ExceptionEntry entry = new Bytecode.ExceptionEntry();
                entry.from = p.from.target;
                entry.to = p.to.target;
                entry.target = p.target.target;
                entry.catchType = p.catchType;
                out.add(entry);
            }
            return out;
        }

        void emit(Bytecode.Instr... ins) {
            for (Bytecode.Instr i : ins) code.add(i);
        }

        Bytecode.Label label() { return new Bytecode.Label(); }

        void mark(Bytecode.Label label) { label.target = code.size(); }

        void expr(Ast.Expr expr) {
            if (expr instanceof Ast.Literal) {
                Ast.Literal lit = (Ast.Literal) expr;
                if (lit.type.isString()) {
                    emit(Bytecode.Instr.of(Bytecode.Op.LDC_STRING, lit.value));
                } else {
                    emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, lit.value));
                }
                return;
            }
            if (expr instanceof Ast.Var) {
                Ast.Var v = (Ast.Var) expr;
                String name = v.name;
                if (v.staticImportOwner != null) {
                    emit(Bytecode.Instr.of(Bytecode.Op.GET_STATIC, v.staticImportOwner + "." + name));
                } else if (isOwnerStatic(name)) {
                    emit(Bytecode.Instr.of(Bytecode.Op.GET_STATIC, ownerClass + "." + name));
                } else {
                    emit(Bytecode.Instr.of(Bytecode.Op.LOAD, resolveLocal(name)));
                }
                return;
            }
            if (expr instanceof Ast.This) {
                emit(Bytecode.Instr.of(Bytecode.Op.LOAD, "$this"));
                return;
            }
            if (expr instanceof Ast.Binary) {
                Ast.Binary b = (Ast.Binary) expr;
                if (b.op.type == TokenType.AND_AND) {
                    Bytecode.Label end = label();
                    expr(b.left);
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP), Bytecode.Instr.of(Bytecode.Op.JMP_IF_FALSE, end));
                    emit(Bytecode.Instr.of(Bytecode.Op.POP));
                    expr(b.right);
                    mark(end);
                    return;
                }
                if (b.op.type == TokenType.OR_OR) {
                    Bytecode.Label end = label();
                    expr(b.left);
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP), Bytecode.Instr.of(Bytecode.Op.JMP_IF_TRUE, end));
                    emit(Bytecode.Instr.of(Bytecode.Op.POP));
                    expr(b.right);
                    mark(end);
                    return;
                }
                expr(b.left);
                expr(b.right);
                emit(Bytecode.Instr.of(binaryOp(b.op.type)));
                return;
            }
            if (expr instanceof Ast.Unary) {
                Ast.Unary u = (Ast.Unary) expr;
                if (u.op.type == TokenType.INCREMENT || u.op.type == TokenType.DECREMENT) {
                    Bytecode.Op op = u.op.type == TokenType.INCREMENT ? Bytecode.Op.ADD : Bytecode.Op.SUB;
                    emitIncrement(u.operand, op, true);
                    return;
                }
                expr(u.operand);
                emit(Bytecode.Instr.of(unaryOp(u.op.type)));
                return;
            }
            if (expr instanceof Ast.Postfix) {
                Ast.Postfix p = (Ast.Postfix) expr;
                Bytecode.Op op = p.op.type == TokenType.INCREMENT ? Bytecode.Op.ADD : Bytecode.Op.SUB;
                emitIncrement(p.target, op, false);
                return;
            }
            if (expr instanceof Ast.Assign) {
                Ast.Assign a = (Ast.Assign) expr;
                if (a.target instanceof Ast.Index) {
                    Ast.Index idx = (Ast.Index) a.target;
                    expr(idx.target);
                    expr(idx.index);
                    if (a.op.type != TokenType.ASSIGN) {
                        emit(Bytecode.Instr.of(Bytecode.Op.DUP2),
                                Bytecode.Instr.of(Bytecode.Op.ARRAY_LOAD));
                        expr(a.value);
                        emit(Bytecode.Instr.of(compoundOp(a.op.type)));
                    } else {
                        expr(a.value);
                    }
                    emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_STORE));
                    return;
                }
                if (a.op.type != TokenType.ASSIGN) {
                    emitLoadTarget(a.target);
                    expr(a.value);
                    emit(Bytecode.Instr.of(compoundOp(a.op.type)));
                } else {
                    if (a.target instanceof Ast.FieldAccess) {
                        Ast.FieldAccess tf = (Ast.FieldAccess) a.target;
                        String owner = resolveClassName(tf.object);
                        if (owner == null || !isStaticField(owner, tf.name)) {
                            expr(tf.object);
                        }
                    }
                    expr(a.value);
                }
                emitStoreTarget(a.target);
                return;
            }
            if (expr instanceof Ast.FieldAccess) {
                Ast.FieldAccess f = (Ast.FieldAccess) expr;
                String owner = resolveClassName(f.object);
                if (owner != null) {
                    if (!isStaticField(owner, f.name)) {
                        throw new IllegalStateException("暂不支持静态字段访问: " + owner + "." + f.name);
                    }
                    emit(Bytecode.Instr.of(Bytecode.Op.GET_STATIC, owner + "." + f.name));
                    return;
                }
                expr(f.object);
                if (f.arrayLength) {
                    emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_LENGTH));
                } else {
                    emit(Bytecode.Instr.of(Bytecode.Op.LOAD_FIELD, f.name));
                }
                return;
            }
            if (expr instanceof Ast.Index) {
                Ast.Index idx = (Ast.Index) expr;
                expr(idx.target);
                expr(idx.index);
                emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_LOAD));
                return;
            }
            if (expr instanceof Ast.ArrayNew) {
                Ast.ArrayNew n = (Ast.ArrayNew) expr;
                expr(n.size);
                emit(Bytecode.Instr.of(Bytecode.Op.NEW_ARRAY, n.elementType.erase()));
                return;
            }
            if (expr instanceof Ast.ArrayInit) {
                Ast.ArrayInit init = (Ast.ArrayInit) expr;
                ZType elem = init.elementType.erase();
                emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, init.elements.size()));
                emit(Bytecode.Instr.of(Bytecode.Op.NEW_ARRAY, elem));
                for (int i = 0; i < init.elements.size(); i++) {
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP),
                            Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, i));
                    expr(init.elements.get(i));
                    emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_STORE),
                            Bytecode.Instr.of(Bytecode.Op.POP));
                }
                return;
            }
            if (expr instanceof Ast.Ternary) {
                Ast.Ternary t = (Ast.Ternary) expr;
                Bytecode.Label elseLabel = label();
                Bytecode.Label end = label();
                expr(t.condition);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP_IF_FALSE, elseLabel));
                expr(t.thenExpr);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, end));
                mark(elseLabel);
                expr(t.elseExpr);
                mark(end);
                return;
            }
            if (expr instanceof Ast.Cast) {
                Ast.Cast c = (Ast.Cast) expr;
                expr(c.value);
                emit(Bytecode.Instr.of(Bytecode.Op.CONVERT, erased(c.type)));
                return;
            }
            if (expr instanceof Ast.Lambda) {
                Ast.Lambda lambda = (Ast.Lambda) expr;
                lambda.functionName = "$$lambda" + LAMBDA_SEQ.incrementAndGet();
                lambda.captured = new ArrayList<>();
                lambda.capturedTypes = new ArrayList<>();
                for (String name : locals) {
                    if (name.startsWith("$block:")) continue;
                    lambda.captured.add(name);
                    emit(Bytecode.Instr.of(Bytecode.Op.LOAD, name));
                    lambda.capturedTypes.add(localTypes.getOrDefault(name, ZType.OBJECT));
                }
                emit(Bytecode.Instr.of(Bytecode.Op.CLOSURE,
                        lambda.interfaceName + "#" + lambda.functionName, lambda.captured));
                lambdas.add(lambda);
                return;
            }
            if (expr instanceof Ast.New) {
                Ast.New n = (Ast.New) expr;
                for (Ast.Expr a : n.args) expr(a);
                emit(Bytecode.Instr.of(Bytecode.Op.NEW, n.className, n.args.size()));
                return;
            }
            if (expr instanceof Ast.Call) {
                Ast.Call call = (Ast.Call) expr;
                List<Ast.Expr> args = packVarargsArgs(call);
                if (call.callee instanceof Ast.Var) {
                    String name = ((Ast.Var) call.callee).name;
                    // count(ClassName)：类名标识符作为操作数，不当作变量求值。
                    if (name.equals("count") && args.size() == 1) {
                        String className = Sema.qualifiedNameOf(args.get(0));
                        if (className != null) {
                            emit(Bytecode.Instr.of(Bytecode.Op.INSTANCES, className));
                            return;
                        }
                    }
                    for (Ast.Expr a : args) expr(a);
                    if (name.equals("print")) {
                        emit(Bytecode.Instr.of(Bytecode.Op.PRINT));
                    } else if (call.staticImportOwner != null) {
                        emit(Bytecode.Instr.of(Bytecode.Op.CALL_STATIC,
                                call.staticImportOwner + "." + name, args.size()));
                    } else if (natives != null && natives.contains(name)) {
                        // 语法降级可能生成带点号的原生调用（如 instanceof -> object.instanceOf）。
                        emit(Bytecode.Instr.of(Bytecode.Op.EXTERN, name, args.size()));
                    } else {
                        emit(Bytecode.Instr.of(Bytecode.Op.CALL, name, args.size()));
                    }
                    return;
                }
                String nativeName = Sema.qualifiedNameOf(call.callee);
                if (nativeName != null && natives != null && natives.contains(nativeName)) {
                    for (Ast.Expr a : args) expr(a);
                    emit(Bytecode.Instr.of(Bytecode.Op.EXTERN, nativeName, args.size()));
                    return;
                }
                if (call.callee instanceof Ast.FieldAccess) {
                    Ast.FieldAccess f = (Ast.FieldAccess) call.callee;
                    if (f.object instanceof Ast.Super) {
                        for (Ast.Expr a : args) expr(a);
                        emit(Bytecode.Instr.of(Bytecode.Op.INVOKE_SUPER,
                                ownerClass + "." + f.name, args.size()));
                        return;
                    }
                    String owner = "String".equals(Sema.qualifiedNameOf(f.object))
                            ? "String" : resolveClassName(f.object);
                    if (owner != null) {
                        for (Ast.Expr a : args) expr(a);
                        emit(Bytecode.Instr.of(Bytecode.Op.CALL_STATIC, owner + "." + f.name, args.size()));
                        return;
                    }
                    expr(f.object);
                    for (Ast.Expr a : args) expr(a);
                    emit(Bytecode.Instr.of(Bytecode.Op.CALL_VIRTUAL, f.name, args.size()));
                    return;
                }
                throw new IllegalStateException("不支持的调用表达式");
            }
            throw new IllegalStateException("不支持的表达式: " + expr);
        }

        private List<Ast.Expr> packVarargsArgs(Ast.Call call) {
            if (!call.varargsPack) return call.args;
            int fixed = call.varargsFixed;
            List<Ast.Expr> out = new ArrayList<>(call.args.subList(0, fixed));
            out.add(new Ast.ArrayInit(call.token, call.varargsElemType,
                    new ArrayList<>(call.args.subList(fixed, call.args.size()))));
            return out;
        }

        private void emitIncrement(Ast.Expr target, Bytecode.Op op, boolean prefix) {
            if (target instanceof Ast.Var) {
                String name = ((Ast.Var) target).name;
                if (isOwnerStatic(name)) {
                    String key = ownerClass + "." + name;
                    emit(Bytecode.Instr.of(Bytecode.Op.GET_STATIC, key),
                            Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, 1),
                            Bytecode.Instr.of(op),
                            Bytecode.Instr.of(Bytecode.Op.PUT_STATIC, key));
                    if (!prefix) emit(Bytecode.Instr.of(Bytecode.Op.SWAP));
                    return;
                }
                emit(Bytecode.Instr.of(Bytecode.Op.LOAD, name));
                emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, 1), Bytecode.Instr.of(op));
                if (prefix) {
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP));
                } else {
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP), Bytecode.Instr.of(Bytecode.Op.SWAP));
                }
                emit(Bytecode.Instr.of(Bytecode.Op.STORE, name));
                return;
            }
            if (target instanceof Ast.FieldAccess) {
                Ast.FieldAccess f = (Ast.FieldAccess) target;
                String owner = resolveClassName(f.object);
                if (owner != null && isStaticField(owner, f.name)) {
                    String key = owner + "." + f.name;
                    if (prefix) {
                        emit(Bytecode.Instr.of(Bytecode.Op.GET_STATIC, key),
                                Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, 1),
                                Bytecode.Instr.of(op),
                                Bytecode.Instr.of(Bytecode.Op.PUT_STATIC, key));
                    } else {
                        emit(Bytecode.Instr.of(Bytecode.Op.GET_STATIC, key),
                                Bytecode.Instr.of(Bytecode.Op.DUP),
                                Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, 1),
                                Bytecode.Instr.of(op),
                                Bytecode.Instr.of(Bytecode.Op.PUT_STATIC, key),
                                Bytecode.Instr.of(Bytecode.Op.SWAP));
                    }
                    return;
                }
                expr(f.object);
                emit(Bytecode.Instr.of(Bytecode.Op.DUP));
                emit(Bytecode.Instr.of(Bytecode.Op.LOAD_FIELD, f.name));
                emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, 1), Bytecode.Instr.of(op));
                emit(Bytecode.Instr.of(Bytecode.Op.STORE_FIELD, f.name));
                if (!prefix) throw new IllegalStateException("字段后置自增暂不支持作为表达式值");
                return;
            }
            if (target instanceof Ast.Index) {
                Ast.Index idx = (Ast.Index) target;
                expr(idx.target);
                expr(idx.index);
                emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_INC,
                        op == Bytecode.Op.ADD ? 1 : -1, prefix));
                return;
            }
            throw new IllegalStateException("非法自增目标");
        }

        private void emitLoadTarget(Ast.Expr target) {
            if (target instanceof Ast.Var) {
                String name = ((Ast.Var) target).name;
                if (isOwnerStatic(name)) emit(Bytecode.Instr.of(Bytecode.Op.GET_STATIC, ownerClass + "." + name));
                else emit(Bytecode.Instr.of(Bytecode.Op.LOAD, resolveLocal(name)));
                return;
            }
            if (target instanceof Ast.FieldAccess) {
                Ast.FieldAccess f = (Ast.FieldAccess) target;
                String owner = resolveClassName(f.object);
                if (owner != null && isStaticField(owner, f.name)) {
                    emit(Bytecode.Instr.of(Bytecode.Op.GET_STATIC, owner + "." + f.name));
                    return;
                }
                expr(f.object);
                emit(Bytecode.Instr.of(Bytecode.Op.DUP));
                emit(Bytecode.Instr.of(Bytecode.Op.LOAD_FIELD, f.name));
                return;
            }
            if (target instanceof Ast.Index) {
                Ast.Index idx = (Ast.Index) target;
                expr(idx.target);
                expr(idx.index);
                emit(Bytecode.Instr.of(Bytecode.Op.DUP2),
                        Bytecode.Instr.of(Bytecode.Op.ARRAY_LOAD));
                return;
            }
            throw new IllegalStateException("非法赋值目标");
        }

        private void emitStoreTarget(Ast.Expr target) {
            if (target instanceof Ast.Var) {
                String name = ((Ast.Var) target).name;
                if (isOwnerStatic(name)) {
                    emit(Bytecode.Instr.of(Bytecode.Op.PUT_STATIC, ownerClass + "." + name));
                } else {
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP),
                            Bytecode.Instr.of(Bytecode.Op.STORE, resolveLocal(name)));
                }
                return;
            }
            if (target instanceof Ast.FieldAccess) {
                Ast.FieldAccess f = (Ast.FieldAccess) target;
                String owner = resolveClassName(f.object);
                if (owner != null && isStaticField(owner, f.name)) {
                    emit(Bytecode.Instr.of(Bytecode.Op.PUT_STATIC, owner + "." + f.name));
                    return;
                }
                emit(Bytecode.Instr.of(Bytecode.Op.STORE_FIELD, f.name));
                return;
            }
            if (target instanceof Ast.Index) {
                emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_STORE));
                return;
            }
            throw new IllegalStateException("非法赋值目标");
        }

        void execSkipSuper(Ast.Stmt stmt, Ast.Stmt skip) {
            if (stmt instanceof Ast.Block) {
                locals.add("$block:" + System.identityHashCode(stmt));
                for (Ast.Stmt s : ((Ast.Block) stmt).statements) {
                    if (s != skip) exec(s);
                }
                return;
            }
            exec(stmt);
        }

        /** 由 Sema 判定的数组 / Iterable 源分别降级为下标循环或 iterator 循环。 */
        private void execForEach(Ast.ForEach f) {
            int seq = FOR_EACH_SEQ.incrementAndGet();
            Token kw = f.token;
            ZType elem = f.elemType.erase();
            if (f.arraySource) {
                String arrName = "zfe_arr" + seq;
                String idxName = "zfe_idx" + seq;
                Ast.Var idx = new Ast.Var(kw, idxName);
                Ast.FieldAccess lengthAccess = new Ast.FieldAccess(new Ast.Var(kw, arrName), "length", kw);
                lengthAccess.arrayLength = true;
                Ast.Expr cond = new Ast.Binary(idx,
                        new Token(TokenType.LT, "<", null, kw.line, kw.column),
                        lengthAccess);
                Ast.Expr update = new Ast.Postfix(idx,
                        new Token(TokenType.INCREMENT, "++", null, kw.line, kw.column));
                Ast.Stmt loopBody = new Ast.Block(kw, Arrays.asList(
                        new Ast.VarDecl(kw, f.name, elem,
                                new Ast.Index(kw, new Ast.Var(kw, arrName), idx)),
                        f.body));
                exec(new Ast.VarDecl(kw, arrName, ZType.array(elem), f.source));
                exec(new Ast.For(kw,
                        new Ast.VarDecl(kw, idxName, ZType.INT, new Ast.Literal(kw, 0, ZType.INT)),
                        cond, update, loopBody));
            } else {
                String itName = "zfe_it" + seq;
                Ast.Var itVar = new Ast.Var(kw, itName);
                Ast.Expr iteratorCall = new Ast.Call(
                        new Ast.FieldAccess(f.source, "iterator", kw), kw, new ArrayList<Ast.Expr>());
                Ast.Expr cond = new Ast.Call(
                        new Ast.FieldAccess(itVar, "hasNext", kw), kw, new ArrayList<Ast.Expr>());
                Ast.Expr nextCall = new Ast.Call(
                        new Ast.FieldAccess(itVar, "next", kw), kw, new ArrayList<Ast.Expr>());
                Ast.Stmt loopBody = new Ast.Block(kw, Arrays.asList(
                        new Ast.VarDecl(kw, f.name, elem, new Ast.Cast(kw, elem, nextCall)),
                        f.body));
                exec(new Ast.VarDecl(kw, itName, ZType.ref("std.util.Iterator"), iteratorCall));
                exec(new Ast.While(kw, cond, loopBody));
            }
        }

        void exec(Ast.Stmt stmt) {
            if (stmt instanceof Ast.ForEach) {
                execForEach((Ast.ForEach) stmt);
                return;
            }
            if (stmt instanceof Ast.Block) {
                locals.add("$block:" + System.identityHashCode(stmt));
                scopes.push(new LinkedHashMap<String, String>());
                for (Ast.Stmt s : ((Ast.Block) stmt).statements) exec(s);
                scopes.pop();
                return;
            }
            if (stmt instanceof Ast.VarDecl) {
                Ast.VarDecl v = (Ast.VarDecl) stmt;
                if (v.initializer == null) emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, v.type.zeroValue()));
                else expr(v.initializer);
                String slot = declareLocal(v.name, erased(v.type));
                emit(Bytecode.Instr.of(Bytecode.Op.STORE, slot));
                return;
            }
            if (stmt instanceof Ast.ExprStmt) {
                expr(((Ast.ExprStmt) stmt).expr);
                emit(Bytecode.Instr.of(Bytecode.Op.POP));
                return;
            }
            if (stmt instanceof Ast.If) {
                Ast.If s = (Ast.If) stmt;
                Bytecode.Label elseLabel = label();
                Bytecode.Label end = label();
                expr(s.condition);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP_IF_FALSE, elseLabel));
                exec(s.thenBranch);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, end));
                mark(elseLabel);
                if (s.elseBranch != null) exec(s.elseBranch);
                mark(end);
                return;
            }
            if (stmt instanceof Ast.While) {
                Ast.While s = (Ast.While) stmt;
                Bytecode.Label start = label();
                Bytecode.Label end = label();
                mark(start);
                expr(s.condition);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP_IF_FALSE, end));
                loops.push(new Bytecode.Label[]{start, end, start});
                exec(s.body);
                loops.pop();
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, start));
                mark(end);
                return;
            }
            if (stmt instanceof Ast.For) {
                Ast.For s = (Ast.For) stmt;
                scopes.push(new LinkedHashMap<String, String>());
                if (s.init != null) exec(s.init);
                Bytecode.Label start = label();
                Bytecode.Label end = label();
                mark(start);
                if (s.condition != null) {
                    expr(s.condition);
                    emit(Bytecode.Instr.of(Bytecode.Op.JMP_IF_FALSE, end));
                }
                loops.push(new Bytecode.Label[]{start, end, start});
                exec(s.body);
                loops.pop();
                if (s.update != null) {
                    expr(s.update);
                    emit(Bytecode.Instr.of(Bytecode.Op.POP));
                }
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, start));
                mark(end);
                scopes.pop();
                return;
            }
            if (stmt instanceof Ast.DoWhile) {
                Ast.DoWhile s = (Ast.DoWhile) stmt;
                Bytecode.Label start = label();
                Bytecode.Label end = label();
                Bytecode.Label cond = label();
                mark(start);
                loops.push(new Bytecode.Label[]{start, end, start});
                exec(s.body);
                loops.pop();
                mark(cond);
                expr(s.condition);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP_IF_TRUE, start), Bytecode.Instr.of(Bytecode.Op.POP));
                mark(end);
                return;
            }
            if (stmt instanceof Ast.Try) {
                Ast.Try s = (Ast.Try) stmt;
                Bytecode.Label tryStart = label();
                Bytecode.Label tryEnd = label();
                Bytecode.Label afterTry = label();
                Bytecode.Label unhandled = label();
                mark(tryStart);
                exec(s.body);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, afterTry));
                mark(tryEnd);
                for (Ast.Catch c : s.catches) {
                    Bytecode.Label handler = label();
                    for (int ci = 0; ci < c.types.size(); ci++) {
                        String typeName = c.resolvedNames != null && ci < c.resolvedNames.size()
                                ? c.resolvedNames.get(ci) : c.types.get(ci).className;
                        pendingHandlers.add(new PendingHandler(tryStart, tryEnd, handler, typeName));
                    }
                    mark(handler);
                    ZType catchType = c.types.isEmpty() ? ZType.OBJECT : erased(c.types.get(0));
                    String slot = declareLocal(c.name, catchType);
                    emit(Bytecode.Instr.of(Bytecode.Op.STORE, slot));
                    scopes.push(new LinkedHashMap<String, String>());
                    exec(c.body);
                    scopes.pop();
                    emit(Bytecode.Instr.of(Bytecode.Op.JMP, afterTry));
                }
                pendingHandlers.add(new PendingHandler(tryStart, tryEnd, unhandled, null));
                mark(unhandled);
                if (s.finallyBlock != null) exec(s.finallyBlock);
                emit(Bytecode.Instr.of(Bytecode.Op.RETHROW));
                mark(afterTry);
                if (s.finallyBlock != null) exec(s.finallyBlock);
                return;
            }
            if (stmt instanceof Ast.Synchronized) {
                Ast.Synchronized s = (Ast.Synchronized) stmt;
                Bytecode.Label tryStart = label();
                Bytecode.Label tryEnd = label();
                Bytecode.Label handler = label();
                Bytecode.Label done = label();
                expr(s.lock);
                emit(Bytecode.Instr.of(Bytecode.Op.MONITOR_ENTER, done));
                mark(tryStart);
                exec(s.body);
                emit(Bytecode.Instr.of(Bytecode.Op.MONITOR_EXIT));
                mark(tryEnd);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, done));
                mark(handler);
                emit(Bytecode.Instr.of(Bytecode.Op.MONITOR_EXIT), Bytecode.Instr.of(Bytecode.Op.RETHROW));
                mark(done);
                pendingHandlers.add(new PendingHandler(tryStart, tryEnd, handler, null));
                return;
            }
            if (stmt instanceof Ast.Throw) {
                expr(((Ast.Throw) stmt).value);
                emit(Bytecode.Instr.of(Bytecode.Op.THROW));
                return;
            }
            if (stmt instanceof Ast.Assert) {
                Ast.Assert s = (Ast.Assert) stmt;
                expr(s.message == null ? new Ast.Literal(s.token, "Assertion failed", ZType.STRING) : s.message);
                expr(s.condition);
                emit(Bytecode.Instr.of(Bytecode.Op.ASSERT));
                return;
            }
            if (stmt instanceof Ast.Break) {
                if (loops.isEmpty()) throw new IllegalStateException("break 不在循环中");
                Bytecode.Label[] loop = loops.peek();
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, loop[1]));
                return;
            }
            if (stmt instanceof Ast.Continue) {
                if (loops.isEmpty()) throw new IllegalStateException("continue 不在循环中");
                Bytecode.Label[] loop = loops.peek();
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, loop[2] == null ? loop[0] : loop[2]));
                return;
            }
            if (stmt instanceof Ast.Return) {
                Ast.Return r = (Ast.Return) stmt;
                if (r.value == null) emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, null));
                else expr(r.value);
                emit(Bytecode.Instr.of(Bytecode.Op.RETURN));
                return;
            }
            throw new IllegalStateException("不支持的语句: " + stmt);
        }
    }

    private static final class PendingHandler {
        final Bytecode.Label from;
        final Bytecode.Label to;
        final Bytecode.Label target;
        final String catchType;

        PendingHandler(Bytecode.Label from, Bytecode.Label to, Bytecode.Label target, String catchType) {
            this.from = from;
            this.to = to;
            this.target = target;
            this.catchType = catchType;
        }
    }

    /** 把源码注解常量化为可写入 ZBC3 的元数据。 */
    public static Map<String, Map<String, Object>> annotationData(List<Ast.Annotation> annotations) {
        return annotationData(annotations, java.util.Collections.emptySet());
    }

    /** 把形参注解写入方法元数据，键为形参下标（0 起）。 */
    public static void fillParamAnnotations(Bytecode.MethodCode mc, List<Ast.Param> params) {
        for (int i = 0; i < params.size(); i++) {
            Map<String, Map<String, Object>> data = annotationData(params.get(i).annotations);
            if (!data.isEmpty()) mc.parameterAnnotations.put(Integer.toString(i), data);
        }
    }

    /** 过滤 @Retention("SOURCE") 注解后写出注解元数据。 */
    public static Map<String, Map<String, Object>> annotationData(List<Ast.Annotation> annotations,
                                                                  Set<String> sourceRetained) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Ast.Annotation a : annotations) {
            if (sourceRetained.contains(a.name)) continue;
            Map<String, Object> values = new LinkedHashMap<>();
            for (Map.Entry<String, Ast.Expr> e : a.values.entrySet()) {
                values.put(e.getKey(), annotationValue(e.getValue()));
            }
            out.put(a.name, values);
        }
        return out;
    }

    public static Object annotationValue(Ast.Expr expr) {
        if (expr instanceof Ast.Literal) return ((Ast.Literal) expr).value;
        if (expr instanceof Ast.ArrayInit) {
            List<Ast.Expr> items = ((Ast.ArrayInit) expr).elements;
            Object[] values = new Object[items.size()];
            for (int i = 0; i < items.size(); i++) values[i] = annotationValue(items.get(i));
            return values;
        }
        // 注解中的字符串常量拼接："SELECT ..." + "WHERE ..." 折为单一字符串。
        if (expr instanceof Ast.Binary && ((Ast.Binary) expr).op.type == TokenType.PLUS) {
            Ast.Binary b = (Ast.Binary) expr;
            Object left = annotationValue(b.left);
            Object right = annotationValue(b.right);
            if (left instanceof String && right instanceof String) {
                return (String) left + (String) right;
            }
        }
        String qualified = Sema.qualifiedNameOf(expr);
        return qualified == null ? expr.toString() : qualified;
    }

    private static Bytecode.Op binaryOp(TokenType t) {
        switch (t) {
            case PLUS: return Bytecode.Op.ADD;
            case MINUS: return Bytecode.Op.SUB;
            case STAR: return Bytecode.Op.MUL;
            case SLASH: return Bytecode.Op.DIV;
            case PERCENT: return Bytecode.Op.REM;
            case EQ: return Bytecode.Op.EQ;
            case NE: return Bytecode.Op.NE;
            case LT: return Bytecode.Op.LT;
            case LE: return Bytecode.Op.LE;
            case GT: return Bytecode.Op.GT;
            case GE: return Bytecode.Op.GE;
            case BIT_AND: return Bytecode.Op.BIT_AND;
            case BIT_OR: return Bytecode.Op.BIT_OR;
            case BIT_XOR: return Bytecode.Op.BIT_XOR;
            case SHL: return Bytecode.Op.SHL;
            case SHR: return Bytecode.Op.SHR;
            case USHR: return Bytecode.Op.USHR;
            default: throw new IllegalArgumentException("不支持的二元运算: " + t);
        }
    }

    private static Bytecode.Op unaryOp(TokenType t) {
        switch (t) {
            case PLUS: return Bytecode.Op.NOP;
            case MINUS: return Bytecode.Op.NEG;
            case BANG: return Bytecode.Op.BANG;
            case BIT_NOT: return Bytecode.Op.BIT_NOT;
            default: throw new IllegalArgumentException("不支持的一元运算: " + t);
        }
    }

    private static Bytecode.Op compoundOp(TokenType t) {
        switch (t) {
            case PLUS_ASSIGN: return Bytecode.Op.ADD;
            case MINUS_ASSIGN: return Bytecode.Op.SUB;
            case STAR_ASSIGN: return Bytecode.Op.MUL;
            case SLASH_ASSIGN: return Bytecode.Op.DIV;
            case PERCENT_ASSIGN: return Bytecode.Op.REM;
            case AND_ASSIGN: return Bytecode.Op.BIT_AND;
            case OR_ASSIGN: return Bytecode.Op.BIT_OR;
            case XOR_ASSIGN: return Bytecode.Op.BIT_XOR;
            case SHL_ASSIGN: return Bytecode.Op.SHL;
            case SHR_ASSIGN: return Bytecode.Op.SHR;
            case USHR_ASSIGN: return Bytecode.Op.USHR;
            default: throw new IllegalArgumentException("不支持的复合赋值: " + t);
        }
    }
}
