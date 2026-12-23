package z.lang;

import z.lang.ast.Ast;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 内部类 / 匿名类语法降级：在语义分析与字节码生成之前将嵌套类展平为普通类，
 * 由解释器与虚拟机共享同一套降级结果，保证双模式一致。
 *
 * <p>嵌套类保留 Outer.Inner 限定名；非静态成员类注入 {@code this$0} 外部实例字段与构造参数；
 * 匿名类 {@code new Target(args) { ... }} 生成 {@code Outer$1} 合成类并捕获可见局部变量。</p>
 */
public final class Desugar {
    private Desugar() {}

    public static final String OUTER_FIELD = "this$0";
    /** 匿名类合成元信息，在 Sema 建立类表后解析目标类型（接口或父类）。 */
    public static final class AnonMeta {
        public String target;
        public List<Ast.Expr> superArgs;
        public String enclosingClass;
    }
    private static final Map<Ast.ClassDecl, AnonMeta> ANON_META = new java.util.IdentityHashMap<>();

    public static AnonMeta anonMeta(Ast.ClassDecl cls) { return ANON_META.get(cls); }

    /** 解析阶段执行：展平嵌套类、生成匿名类骨架并改写新建表达式。 */
    public static Ast.Program before(Ast.Program program) {
        Map<String, String> nestedOwner = new HashMap<>();
        Map<String, Boolean> nestedStatic = new HashMap<>();
        List<Ast.ClassDecl> flat = new ArrayList<>();
        for (Ast.ClassDecl c : program.classes) {
            flatten(c, null, flat, nestedOwner, nestedStatic);
        }
        program.classes.clear();
        program.classes.addAll(flat);

        // 计算每个嵌套类可见的短名映射（当前类及其外层类的成员类）
        Map<String, String> shortToQualified = new HashMap<>();
        for (String q : nestedOwner.keySet()) {
            String simple = q.substring(q.lastIndexOf('.') + 1);
            shortToQualified.putIfAbsent(simple, q);
        }
        Map<String, String> outerOf = new HashMap<>(nestedOwner);

        Map<String, Integer> anonSeq = new HashMap<>();
        List<Ast.ClassDecl> roots = new ArrayList<>(program.classes);
        for (Ast.ClassDecl c : roots) {
            String top = c.qualifiedName;
            int dot = top.indexOf('.');
            if (dot > 0 && program.packageName != null
                    && top.startsWith(program.packageName + ".")) {
                top = top.substring(program.packageName.length() + 1);
                dot = top.indexOf('.');
                if (dot > 0) top = top.substring(0, dot);
            }
            String topName = dot > 0 ? top.substring(0, dot) : top;
        Context ctx = new Context(c, shortToQualified, outerOf, nestedStatic,
                anonSeq, topName, program.packageName == null ? "" : program.packageName);
            ctx.processClass(c);
            program.classes.addAll(ctx.generated);
        }
        // 顶层函数中的 new / 匿名类同样需要降级
        String anonPrefix = program.classes.isEmpty() ? "Functions"
                : program.classes.get(0).qualifiedName.substring(program.classes.get(0).qualifiedName.lastIndexOf('.') + 1);
        Context fnCtx = new Context(null, shortToQualified, outerOf, nestedStatic,
                anonSeq, anonPrefix, program.packageName == null ? "" : program.packageName);
        for (int i = 0; i < program.functions.size(); i++) {
            program.functions.set(i, fnCtx.processFunction(program.functions.get(i)));
        }
        program.classes.addAll(fnCtx.generated);
        // 非静态成员类：将对外围类实例成员的未限定引用改写为 this$0.member
        Map<String, Ast.ClassDecl> byName = new HashMap<>();
        for (Ast.ClassDecl c : program.classes) byName.put(c.qualifiedName, c);
        for (Ast.ClassDecl c : program.classes) {
            String outerName = nestedOwner.get(c.qualifiedName);
            if (outerName == null || Boolean.TRUE.equals(nestedStatic.get(c.qualifiedName))) continue;
            Ast.ClassDecl outer = byName.get(outerName);
            if (outer == null) continue;
            Set<String> outerMembers = new LinkedHashSet<>();
            for (Ast.FieldDecl f : outer.fields) if (!f.isStatic) outerMembers.add(f.name);
            for (Ast.MethodDecl m : outer.methods) if (!m.isStatic) outerMembers.add(m.name);
            Set<String> own = new HashSet<>();
            for (Ast.FieldDecl f : c.fields) own.add(f.name);
            for (Ast.MethodDecl m : c.methods) own.add(m.name);
            for (Ast.ConstructorDecl ctor : c.constructors) if (ctor.params.size() > 0
                    && OUTER_FIELD.equals(ctor.params.get(0).name)) own.add(OUTER_FIELD);
            outerMembers.removeAll(own);
            new OuterRefRewriter(Collections.emptySet(), outerMembers, own).clazzDeep(c);
        }
        return program;
    }

    private static void flatten(Ast.ClassDecl c, String outer, List<Ast.ClassDecl> out,
                                Map<String, String> nestedOwner, Map<String, Boolean> nestedStatic) {
        if (outer != null) {
            nestedOwner.put(c.qualifiedName, outer);
            // 接口、注解、枚举的成员声明在 Java 中隐式 static
            nestedStatic.put(c.qualifiedName, c.isStaticNested || c.isInterface || c.isAnnotation);
        }
        List<Ast.ClassDecl> children = new ArrayList<>(c.nested);
        c.nested.clear();
        out.add(c);
        for (Ast.ClassDecl child : children) flatten(child, c.qualifiedName, out, nestedOwner, nestedStatic);
    }

    private static final class Context {
        final Ast.ClassDecl current;
        final Map<String, String> shortToQualified;
        final Map<String, String> outerOf;
        final Map<String, Boolean> nestedStatic;
        final Map<String, Integer> anonSeq;
        final String topName;
        final String packageName;
        final Deque<Ast.ClassDecl> enclosing = new ArrayDeque<>();
        final List<Ast.ClassDecl> generated = new ArrayList<>();

        Context(Ast.ClassDecl current, Map<String, String> shortToQualified,
                Map<String, String> outerOf, Map<String, Boolean> nestedStatic,
                Map<String, Integer> anonSeq, String topName, String packageName) {
            this.current = current;
            this.shortToQualified = shortToQualified;
            this.outerOf = outerOf;
            this.nestedStatic = nestedStatic;
            this.anonSeq = anonSeq;
            this.topName = topName;
            this.packageName = packageName;
        }

        void processClass(Ast.ClassDecl c) {
            enclosing.push(c);
            try {
                Rewriter r = new Rewriter();
                r.clazz(c);
                java.util.List<Ast.FieldDecl> fields = new ArrayList<>();
                for (Ast.FieldDecl f : c.fields) fields.add(r.field(f));
                c.fields.clear(); c.fields.addAll(fields);
                java.util.List<Ast.MethodDecl> methods = new ArrayList<>();
                for (Ast.MethodDecl m : c.methods) methods.add(r.method(m));
                c.methods.clear(); c.methods.addAll(methods);
                java.util.List<Ast.ConstructorDecl> ctors = new ArrayList<>();
                for (Ast.ConstructorDecl ctor : c.constructors) ctors.add(r.constructor(ctor));
                c.constructors.clear(); c.constructors.addAll(ctors);
                // 非静态成员类：注入 this$0 字段与构造参数
                if (outerOf.containsKey(c.qualifiedName) && !Boolean.TRUE.equals(nestedStatic.get(c.qualifiedName))) {
                    injectOuterInstance(c, outerOf.get(c.qualifiedName));
                }
            } finally {
                enclosing.pop();
            }
        }

        Ast.MethodDecl processFunction(Ast.MethodDecl f) {
            Rewriter r = new Rewriter();
            r.inStaticContext = true;
            Map<String, ZType> scope = new LinkedHashMap<>();
            for (Ast.Param p : f.params) scope.put(p.name, p.type);
            r.locals.push(scope);
            Ast.MethodDecl out = r.method(f);
            r.locals.pop();
            return out;
        }

        private String resolveName(String raw) {
            if (raw == null || raw.contains(".") || !shortToQualified.containsKey(raw)) return raw;
            for (Ast.ClassDecl e : enclosing) {
                String q = e.qualifiedName;
                if (shortToQualified.get(raw).equals(q)
                        || shortToQualified.get(raw).startsWith(q + ".")) return shortToQualified.get(raw);
                String outer = outerOf.get(q);
                if (outer != null && shortToQualified.get(raw).startsWith(outer + ".")) return shortToQualified.get(raw);
            }
            return shortToQualified.get(raw);
        }

        private boolean isEnclosing(String cls) {
            for (Ast.ClassDecl e : enclosing) {
                if (e.qualifiedName.equals(cls)) return true;
                String p = outerOf.get(e.qualifiedName);
                while (p != null) {
                    if (p.equals(cls)) return true;
                    p = outerOf.get(p);
                }
            }
            return false;
        }

        private void injectOuterInstance(Ast.ClassDecl c, String outer) {
            Token at = new Token(TokenType.IDENT, OUTER_FIELD, null, 0, 0);
            c.fields.add(0, new Ast.FieldDecl(OUTER_FIELD, ZType.ref(outer), null,
                    true, false, true));
            if (c.constructors.isEmpty()) {
                List<Ast.Param> params = new ArrayList<>();
                params.add(new Ast.Param(OUTER_FIELD, ZType.ref(outer), false));
                List<Ast.Stmt> body = new ArrayList<>();
                body.add(assignField(at, OUTER_FIELD, new Ast.Var(at, OUTER_FIELD)));
                c.constructors.add(new Ast.ConstructorDecl(params, new Ast.Block(at, body), at));
            } else {
                for (Ast.ConstructorDecl ctor : c.constructors) {
                    List<Ast.Param> params = new ArrayList<>();
                    params.add(new Ast.Param(OUTER_FIELD, ZType.ref(outer), false));
                    params.addAll(ctor.params);
                    ctor.params.clear(); ctor.params.addAll(params);
                    Ast.Stmt assign = assignField(at, OUTER_FIELD, new Ast.Var(at, OUTER_FIELD));
                    List<Ast.Stmt> body = ctor.body.statements;
                    int insert = (!body.isEmpty() && (body.get(0) instanceof Ast.SuperCall
                            || body.get(0) instanceof Ast.ThisCall)) ? 1 : 0;
                    body.add(insert, assign);
                }
            }
        }

        private static Ast.Stmt assignField(Token at, String field, Ast.Expr value) {
            Token eq = new Token(TokenType.ASSIGN, "=", null, at.line, at.column);
            Ast.Expr target = new Ast.FieldAccess(new Ast.This(at), field, at);
            return new Ast.ExprStmt(at, new Ast.Assign(target, eq, value));
        }

        /** 作用域感知重写：类名短名展开、内部实例创建改写、匿名类生成。 */
        private final class Rewriter extends AstRewriter {
            private final Deque<Map<String, ZType>> locals = new ArrayDeque<>();
            private boolean inStaticContext;

            @Override public String className(String raw) { return resolveName(raw); }

            @Override public Ast.MethodDecl method(Ast.MethodDecl m) {
                boolean prevStatic = inStaticContext;
                inStaticContext = prevStatic || m.isStatic;
                Map<String, ZType> scope = new LinkedHashMap<>();
                for (Ast.Param p : m.params) scope.put(p.name, p.type);
                locals.push(scope);
                try { return super.method(m); }
                finally { locals.pop(); inStaticContext = prevStatic; }
            }

            @Override public Ast.ConstructorDecl constructor(Ast.ConstructorDecl ctor) {
                boolean prevStatic = inStaticContext;
                inStaticContext = false;
                Map<String, ZType> scope = new LinkedHashMap<>();
                for (Ast.Param p : ctor.params) scope.put(p.name, p.type);
                locals.push(scope);
                try { return super.constructor(ctor); }
                finally { locals.pop(); inStaticContext = prevStatic; }
            }

            @Override public Ast.Stmt stmt(Ast.Stmt s) {
                if (s instanceof Ast.Block) {
                    locals.push(new LinkedHashMap<String, ZType>());
                    try { return super.stmt(s); } finally { locals.pop(); }
                }
                if (s instanceof Ast.VarDecl) {
                    Ast.VarDecl v = (Ast.VarDecl) s;
                    Ast.Stmt out = super.stmt(s);
                    if (!locals.isEmpty()) locals.peek().put(v.name, v.type);
                    return out;
                }
                if (s instanceof Ast.For) {
                    locals.push(new LinkedHashMap<String, ZType>());
                    try { return super.stmt(s); } finally { locals.pop(); }
                }
                if (s instanceof Ast.Catch) {
                    locals.push(new LinkedHashMap<String, ZType>());
                    try {
                        Ast.Catch out = (Ast.Catch) super.stmt(s);
                        return out;
                    } finally { locals.pop(); }
                }
                if (s instanceof Ast.ForEach) {
                    locals.push(new LinkedHashMap<String, ZType>());
                    try { return super.stmt(s); } finally { locals.pop(); }
                }
                return super.stmt(s);
            }

            private Map<String, ZType> visibleLocals() {
                Map<String, ZType> all = new LinkedHashMap<>();
                for (Map<String, ZType> scope : locals) all.putAll(scope);
                return all;
            }

            @Override public Ast.Expr expr(Ast.Expr e) {
                if (e instanceof Ast.New) return rewriteNew((Ast.New) super.expr(e));
                if (e instanceof Ast.Lambda) {
                    Map<String, ZType> scope = new LinkedHashMap<>();
                    for (Ast.Param p : ((Ast.Lambda) e).params) scope.put(p.name, p.type);
                    locals.push(scope);
                    try { return super.expr(e); } finally { locals.pop(); }
                }
                return super.expr(e);
            }

            private Ast.Expr rewriteNew(Ast.New n) {
                String target = resolveName(n.className);
                n.className = target;
                // 非静态内部类的隐式外部实例参数
                if (outerOf.containsKey(target) && !Boolean.TRUE.equals(nestedStatic.get(target))) {
                    String outer = outerOf.get(target);
                    Ast.Expr outerInstance = n.enclosingInstance;
                    if (outerInstance == null && isEnclosing(outer)) {
                        outerInstance = new Ast.This(n.token);
                    }
                    if (outerInstance != null) {
                        List<Ast.Expr> args = new ArrayList<>();
                        args.add(outerInstance);
                        args.addAll(n.args);
                        n.args.clear(); n.args.addAll(args);
                    }
                    n.enclosingInstance = null;
                    n.className = target;
                }
                if (n.anonymousBody == null) return n;
                Ast.ClassDecl anonCls = generateAnonymous(n, target);
                generated.add(anonCls);
                n.enclosingInstance = null;
                n.className = anonCls.qualifiedName;
                return n;
            }

            private Ast.ClassDecl generateAnonymous(Ast.New n, String target) {
                int seq = anonSeq.merge(topName, 0, Integer::sum) + 1;
                anonSeq.put(topName, seq);
                String genName = (packageName.isEmpty() ? topName : packageName + "." + topName) + "$" + seq;
                Ast.ClassDecl body = n.anonymousBody;
                Token at = n.token;
                Map<String, ZType> visible = visibleLocals();
                Set<String> free = freeVars(body);
                List<Ast.FieldDecl> fields = new ArrayList<>();
                List<Ast.Param> ctorParams = new ArrayList<>();
                List<Ast.Expr> captureArgs = new ArrayList<>();
                List<Ast.Stmt> ctorBody = new ArrayList<>();
                Set<String> capturedNames = new LinkedHashSet<>();
                for (Map.Entry<String, ZType> entry : visible.entrySet()) {
                    if (!free.contains(entry.getKey())) continue;
                    String name = entry.getKey();
                    capturedNames.add(name);
                    fields.add(new Ast.FieldDecl(name, entry.getValue(), null, true, false, true));
                    ctorParams.add(new Ast.Param(name, entry.getValue(), false));
                    captureArgs.add(new Ast.Var(at, name));
                    ctorBody.add(assignField(at, name, new Ast.Var(at, name)));
                }
                // 若处于实例上下文，捕获外部 this 以便访问外围字段与方法
                Ast.ClassDecl encl = enclosing.peek();
                boolean hasOuter = !inStaticContext && encl != null;
                if (hasOuter) {
                    String outerType = encl.qualifiedName;
                    fields.add(new Ast.FieldDecl(OUTER_FIELD, ZType.ref(outerType), null, true, false, true));
                    ctorParams.add(new Ast.Param(OUTER_FIELD, ZType.ref(outerType), false));
                    captureArgs.add(new Ast.This(at));
                    ctorBody.add(assignField(at, OUTER_FIELD, new Ast.Var(at, OUTER_FIELD)));
                }
                List<Ast.Expr> superArgs = new ArrayList<>(n.args);
                for (Ast.Expr arg : superArgs) ctorParams.add(new Ast.Param("$arg" + ctorParams.size(), ZType.OBJECT));
                Ast.ClassDecl anon = new Ast.ClassDecl(genName.substring(genName.lastIndexOf('.') + 1),
                        genName, fields, new ArrayList<Ast.MethodDecl>(),
                        new ArrayList<>(Collections.singletonList(new Ast.ConstructorDecl(
                                ctorParams, new Ast.Block(at, ctorBody), at))),
                        false, false, false, null, new ArrayList<String>(),
                        new ArrayList<String>(), new java.util.LinkedHashMap<String, ZType>(),
                        new ArrayList<Ast.Annotation>(), false);
                anon.isAnonymous = true;
                AnonMeta meta = new AnonMeta();
                meta.target = target;
                meta.superArgs = superArgs;
                meta.enclosingClass = hasOuter ? encl.qualifiedName : null;
                ANON_META.put(anon, meta);

                // 将捕获的局部变量引用改为 this.<name>
                Set<String> ownMembers = new HashSet<>(capturedNames);
                for (Ast.FieldDecl f : body.fields) ownMembers.add(f.name);
                for (Ast.MethodDecl m : body.methods) ownMembers.add(m.name);
                new OuterRefRewriter(capturedNames, Collections.emptySet(), ownMembers).clazzDeep(body);
                // 匿名体中的构造器（若有）需保留；一般为空
                if (!body.constructors.isEmpty()) anon.constructors.addAll(body.constructors);
                anon.fields.addAll(body.fields);
                anon.methods.addAll(body.methods);

                // 改写 new 表达式实参：捕获参数 + 原构造参数
                List<Ast.Expr> allArgs = new ArrayList<>(captureArgs);
                allArgs.addAll(n.args);
                n.args.clear(); n.args.addAll(allArgs);
                return anon;
            }
        }
    }

    /** 收集匿名类体中未在本地声明的自由变量。 */
    private static Set<String> freeVars(Ast.ClassDecl body) {
        Set<String> free = new LinkedHashSet<>();
        Set<String> members = new HashSet<>();
        for (Ast.FieldDecl f : body.fields) members.add(f.name);
        for (Ast.MethodDecl m : body.methods) members.add(m.name);
        Collector c = new Collector(free, members);
        for (Ast.FieldDecl f : body.fields) if (f.initializer != null) c.expr(f.initializer);
        for (Ast.MethodDecl m : body.methods) c.method(m);
        for (Ast.ConstructorDecl ctor : body.constructors) c.constructor(ctor);
        return free;
    }

    private static final class Collector extends AstRewriter {
        final Set<String> free;
        final Set<String> members;
        final Deque<Set<String>> scopes = new ArrayDeque<>();
        Collector(Set<String> free, Set<String> members) { this.free = free; this.members = members; }

        @Override public Ast.Expr expr(Ast.Expr e) {
            if (e instanceof Ast.Var) {
                String name = ((Ast.Var) e).name;
                boolean declared = members.contains(name);
                for (Set<String> scope : scopes) if (scope.contains(name)) declared = true;
                if (!declared) free.add(name);
                return e;
            }
            if (e instanceof Ast.Lambda) {
                Set<String> scope = new HashSet<>();
                for (Ast.Param p : ((Ast.Lambda) e).params) scope.add(p.name);
                scopes.push(scope);
                try { return super.expr(e); } finally { scopes.pop(); }
            }
            return super.expr(e);
        }
        @Override public Ast.MethodDecl method(Ast.MethodDecl m) {
            Set<String> scope = new HashSet<>();
            for (Ast.Param p : m.params) scope.add(p.name);
            scopes.push(scope);
            try { return super.method(m); } finally { scopes.pop(); }
        }
        @Override public Ast.ConstructorDecl constructor(Ast.ConstructorDecl c) {
            Set<String> scope = new HashSet<>();
            for (Ast.Param p : c.params) scope.add(p.name);
            scopes.push(scope);
            try { return super.constructor(c); } finally { scopes.pop(); }
        }
        @Override public Ast.Stmt stmt(Ast.Stmt s) {
            if (s instanceof Ast.Block || s instanceof Ast.For || s instanceof Ast.Catch
                    || s instanceof Ast.ForEach) {
                scopes.push(new HashSet<String>());
                try { return super.stmt(s); } finally { scopes.pop(); }
            }
            if (s instanceof Ast.VarDecl) {
                Ast.Stmt out = super.stmt(s);
                if (!scopes.isEmpty()) scopes.peek().add(((Ast.VarDecl) s).name);
                return out;
            }
            return super.stmt(s);
        }
    }

    /** 将匿名类体中对外围成员与捕获局部变量的引用改写为字段访问。 */
    private static final class OuterRefRewriter extends AstRewriter {
        final Set<String> captured;
        final Set<String> outerMembers;
        final Set<String> ownMembers;
        final Deque<Set<String>> scopes = new ArrayDeque<>();

        OuterRefRewriter(Set<String> captured, Set<String> outerMembers, Set<String> ownMembers) {
            this.captured = captured;
            this.outerMembers = outerMembers;
            this.ownMembers = ownMembers;
        }

        private boolean locallyDeclared(String name) {
            for (Set<String> scope : scopes) if (scope.contains(name)) return true;
            return false;
        }

        private boolean declaredHere(String name) {
            if (ownMembers.contains(name)) return true;
            return locallyDeclared(name);
        }

        @Override public Ast.Expr expr(Ast.Expr e) {
            if (e instanceof Ast.Var) {
                String name = ((Ast.Var) e).name;
                Token at = e.token;
                if (captured.contains(name) && !locallyDeclared(name)) {
                    return new Ast.FieldAccess(new Ast.This(at), name, at);
                }
                if (!declaredHere(name) && outerMembers.contains(name)) {
                    return new Ast.FieldAccess(
                            new Ast.FieldAccess(new Ast.This(at), OUTER_FIELD, at), name, at);
                }
            }
            if (e instanceof Ast.Call) {
                Ast.Call c = (Ast.Call) e;
                if (c.callee instanceof Ast.Var && !declaredHere(((Ast.Var) c.callee).name)) {
                    String name = ((Ast.Var) c.callee).name;
                    if (outerMembers.contains(name)) {
                        Token at = e.token;
                        Ast.Expr target = new Ast.FieldAccess(
                                new Ast.FieldAccess(new Ast.This(at), OUTER_FIELD, at), name, at);
                        List<Ast.Expr> args = new ArrayList<>();
                        for (Ast.Expr a : c.args) args.add(expr(a));
                        Ast.Call out = new Ast.Call(target, c.token, args, c.typeArgs);
                        out.varargsPack = c.varargsPack;
                        out.varargsElemType = c.varargsElemType;
                        out.varargsFixed = c.varargsFixed;
                        out.staticImportOwner = c.staticImportOwner;
                        return out;
                    }
                }
            }
            if (e instanceof Ast.Lambda) {
                Set<String> scope = new HashSet<>();
                for (Ast.Param p : ((Ast.Lambda) e).params) scope.add(p.name);
                scopes.push(scope);
                try { return super.expr(e); } finally { scopes.pop(); }
            }
            return super.expr(e);
        }
        @Override public Ast.MethodDecl method(Ast.MethodDecl m) {
            Set<String> scope = new HashSet<>();
            for (Ast.Param p : m.params) scope.add(p.name);
            scopes.push(scope);
            try { return super.method(m); } finally { scopes.pop(); }
        }
        @Override public Ast.ConstructorDecl constructor(Ast.ConstructorDecl c) {
            Set<String> scope = new HashSet<>();
            for (Ast.Param p : c.params) scope.add(p.name);
            scopes.push(scope);
            try { return super.constructor(c); } finally { scopes.pop(); }
        }
        @Override public Ast.Stmt stmt(Ast.Stmt s) {
            if (s instanceof Ast.Block || s instanceof Ast.For || s instanceof Ast.Catch
                    || s instanceof Ast.ForEach) {
                scopes.push(new HashSet<String>());
                try { return super.stmt(s); } finally { scopes.pop(); }
            }
            if (s instanceof Ast.VarDecl) {
                Ast.Stmt out = super.stmt(s);
                if (!scopes.isEmpty()) scopes.peek().add(((Ast.VarDecl) s).name);
                return out;
            }
            return super.stmt(s);
        }
    }

    /**
     * 语义分析建立类表后执行：确定匿名类的父类/接口关系，注入 super(args) 调用，
     * 并将匿名体里对外围类成员的未限定引用重写为 this$0.member。
     */
    public static void after(Ast.Program program, Map<String, Ast.ClassDecl> classes,
                             Function<String, String> resolver) {
        for (Ast.ClassDecl c : program.classes) {
            AnonMeta meta = anonMeta(c);
            if (meta == null) continue;
            String target = resolver.apply(meta.target);
            if (target == null) target = meta.target;
            Ast.ClassDecl targetDecl = classes.get(target);
            boolean isInterface = targetDecl != null && targetDecl.isInterface;
            if (isInterface) c.interfaces.add(target);
            else c.superClass = target;
            if (!isInterface && targetDecl != null && !c.constructors.isEmpty()
                    && meta.superArgs != null && !meta.superArgs.isEmpty()) {
                Ast.ConstructorDecl ctor = c.constructors.get(0);
                ctor.body.statements.add(0, new Ast.SuperCall(
                        meta.superArgs.get(0).token, new ArrayList<>(meta.superArgs)));
            }
            if (meta.enclosingClass != null) {
                Ast.ClassDecl outer = classes.get(meta.enclosingClass);
                if (outer != null) {
                    Set<String> outerMembers = new LinkedHashSet<>();
                    for (Ast.FieldDecl f : outer.fields) outerMembers.add(f.name);
                    for (Ast.MethodDecl m : outer.methods) if (!m.isStatic) outerMembers.add(m.name);
                    Set<String> own = new HashSet<>();
                    for (Ast.FieldDecl f : c.fields) own.add(f.name);
                    for (Ast.MethodDecl m : c.methods) own.add(m.name);
                    if (targetDecl != null) {
                        for (Ast.FieldDecl f : targetDecl.fields) own.add(f.name);
                        for (Ast.MethodDecl m : targetDecl.methods) own.add(m.name);
                    }
                    outerMembers.removeAll(own);
                    new OuterRefRewriter(Collections.emptySet(), outerMembers, own).clazzDeep(c);
                }
            }
        }
    }
}
