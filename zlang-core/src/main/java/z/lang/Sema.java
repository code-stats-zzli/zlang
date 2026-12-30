package z.lang;

import z.lang.ast.Ast;
import z.runtime.Generics;
import z.runtime.NativeRegistry;
import z.runtime.TypeHierarchy;
import z.runtime.Values;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public final class Sema {
    private final Ast.Program program;
    private final Map<String, Ast.ClassDecl> classes = new HashMap<>();
    private final Map<String, List<String>> parentMap = new HashMap<>();
    private final Map<String, List<String>> shortNames = new HashMap<>();
    private final Map<String, Ast.MethodDecl> functions = new HashMap<>();
    private final NativeRegistry natives;
    private Ast.ClassDecl currentOwner;
    private boolean currentStatic;
    /** 当前作用域可见的类型变量上界（类级 + 方法级），用于把类型变量解析到上界类。 */
    private Map<String, ZType> currentTypeBounds = Collections.emptyMap();
    private boolean inInitializer;
    private boolean sessionMode;
    private TypeEnv currentEnv = new TypeEnv(null);
    /** 最近一次泛型方法调用解析出的返回类型与类型变量推断结果。 */
    private ZType lastGenericReturn;
    private Map<String, ZType> lastInferredTypes = Collections.emptyMap();
    /** 最近一次方法匹配时，接收者类级类型变量 → 具体实参的替换（如 T -> String）。 */
    private Map<String, ZType> lastReceiverSubst = Collections.emptyMap();
    /** 最近一次 varargs 调用匹配结果：是否需要打包尾部实参及其元素类型。 */
    private boolean lastVarargsPack;
    private ZType lastVarargsElemType;
    /** 受检异常分析栈：记录当前方法体/try 块中尚未被捕获或声明的受检异常。 */
    private final java.util.Deque<Set<String>> thrownFrames = new java.util.ArrayDeque<>();

    private Sema(Ast.Program program, List<Ast.ClassDecl> externalClasses, NativeRegistry natives) {
        this.program = program;
        this.natives = natives;
        if (externalClasses != null) {
            for (Ast.ClassDecl c : externalClasses) registerClass(c);
        }
    }

    public static void check(Ast.Program program) {
        new Sema(program, Collections.emptyList(), NativeRegistry.standard()).checkAll(true);
    }

    public static void check(Ast.Program program, List<Ast.ClassDecl> externalClasses, NativeRegistry natives) {
        new Sema(program, externalClasses, natives).checkAll(true);
    }

    /** 校验独立类库单元：允许不含 main 入口，外部类签名通过 externalClasses 提供。 */
    public static void checkLibrary(Ast.Program program, List<Ast.ClassDecl> externalClasses,
                                    NativeRegistry natives) {
        new Sema(program, externalClasses, natives).checkAll(false);
    }

    private void registerClass(Ast.ClassDecl c) {
        String full = c.qualifiedName();
        if (classes.put(full, c) != null) throw typeError(null, "类重复定义: " + full);
        parentMap.put(full, c.directParents());
        String shortName = full.contains(".") ? full.substring(full.lastIndexOf('.') + 1) : full;
        shortNames.computeIfAbsent(shortName, k -> new ArrayList<>()).add(full);
    }

    private void checkAll(boolean requireMain) {
        // 内置 String 标准库类：以 ZObject 承载，占 oid、进关系图、可被 count(String) 统计。
        registerClass(builtinStringClass());
        for (Ast.ClassDecl builtin : builtinClasses()) registerClass(builtin);
        for (Ast.ClassDecl builtin : builtinAnnotations()) registerClass(builtin);
        for (Ast.ClassDecl c : program.classes) {
            if ("String".equals(c.qualifiedName()) || classes.containsKey(c.qualifiedName())) {
                throw typeError(null, "内置类 " + c.qualifiedName() + " 不可重定义");
            }
            registerClass(c);
        }
        // 匿名类在类表建立后才能确定目标是接口还是父类，并注入 super(args) 与外围成员引用。
        Desugar.after(program, classes, this::resolve);
        for (Ast.ClassDecl c : program.classes) parentMap.put(c.qualifiedName(), c.directParents());
        canonicalizeParents();
        for (Ast.MethodDecl f : program.functions) {
            if (functions.put(f.name, f) != null) throw typeError(f.token, "函数重复定义: " + f.name);
        }
        for (Ast.ExternDecl e : program.externs) checkExtern(e);
        Ast.MethodDecl main = functions.get("main");
        if (requireMain) {
            if (main == null) throw typeError(null, "缺少 main 入口");
            if (!main.isStatic || !main.returnType.isVoid() || !main.params.isEmpty()) {
                throw typeError(main.token, "main 必须是 public static void main()");
            }
        } else if (main != null) {
            throw typeError(main.token, "类库单元不能包含 main 入口");
        }

        for (Ast.ClassDecl c : program.classes) checkClass(c);
        for (Ast.MethodDecl f : program.functions) checkMethod(f, null, true);
        for (Ast.ClassDecl c : program.classes) {
            String typeKind = c.isAnnotation ? "ANNOTATION_TYPE" : "TYPE";
            checkAnnotations(c.annotations, c, false, null, typeKind);
            for (Ast.FieldDecl f : c.fields) checkAnnotations(f.annotations, c, false, null, "FIELD");
            for (Ast.MethodDecl m : c.methods) {
                if ("<clinit>".equals(m.name)) continue;
                checkAnnotations(m.annotations, c, true, m, "METHOD");
            }
        }
        for (Ast.MethodDecl f : program.functions) checkAnnotations(f.annotations, null, true, f, "METHOD");
    }

    /** 统一把继承/实现关系中的短名解析为全限定名，保证类型层级闭包一致。 */
    private void canonicalizeParents() {
        // 同步回写源 AST 的父类/接口：解释器与编译器直接读取 ClassDecl，若只改 parentMap
        // 会出现 extends RuntimeException 指向内核引导类而 catch (Exception) 指向 std.lang.Exception 的分裂。
        for (Ast.ClassDecl c : program.classes) {
            if (c.superClass != null) {
                String full = resolve(c.superClass);
                if (full != null) c.superClass = full;
            }
            if (!c.interfaces.isEmpty()) {
                List<String> resolvedIfaces = new ArrayList<>(c.interfaces.size());
                for (String raw : c.interfaces) {
                    String full = resolve(raw);
                    resolvedIfaces.add(full == null ? raw : full);
                }
                for (int i = 0; i < c.interfaces.size(); i++) c.interfaces.set(i, resolvedIfaces.get(i));
            }
        }
        for (Map.Entry<String, List<String>> entry : parentMap.entrySet()) {
            List<String> canonical = new ArrayList<>();
            for (String parent : entry.getValue()) {
                String full = resolve(parent);
                canonical.add(full == null ? parent : full);
            }
            entry.setValue(canonical);
        }
    }

    /** 内置编译期注解：@Override 与 @Deprecated。 */
    private static List<Ast.ClassDecl> builtinAnnotations() {
        List<Ast.ClassDecl> out = new ArrayList<>();
        for (String name : new String[]{"Override", "Deprecated"}) {
            out.add(new Ast.ClassDecl(name, name, new ArrayList<Ast.FieldDecl>(),
                    new ArrayList<Ast.MethodDecl>(), null, false, true, null,
                    new ArrayList<String>(), new ArrayList<String>(),
                    new ArrayList<Ast.Annotation>(), true));
        }
        return out;
    }

    private void checkAnnotations(List<Ast.Annotation> annotations, Ast.ClassDecl owner,
                                  boolean onMethod, Ast.MethodDecl method, String targetKind) {
        if (annotations == null) return;
        for (Ast.Annotation a : annotations) {
            String full = resolve(a.name);
            Ast.ClassDecl target = full == null ? null : classes.get(full);
            if (target == null) throw typeError(a.token, "注解类型未定义: " + a.name);
            if (!target.isAnnotation) throw typeError(a.token, "不是 @interface 注解类型: " + a.name);
            checkMetaAnnotations(a, target, targetKind);
            if ("Override".equals(target.name) && "Override".equals(full)) {
                if (!onMethod || owner == null || method == null) {
                    throw typeError(a.token, "@Override 只能标注类方法");
                }
                if (!overridesSomething(owner, method)) {
                    throw typeError(a.token, "@Override 未重写父类或接口方法: " + method.name);
                }
            }
            Map<String, Ast.MethodDecl> elements = new HashMap<>();
            for (Ast.MethodDecl e : target.methods) elements.put(e.name, e);
            for (Map.Entry<String, Ast.Expr> kv : a.values.entrySet()) {
                Ast.MethodDecl e = elements.get(kv.getKey());
                if (e == null) throw typeError(a.token, "@" + target.name + " 没有元素 " + kv.getKey());
                if (!isAnnotationStringValue(e.returnType, kv.getValue())) {
                    ZType actual = typeOf(kv.getValue(), new TypeEnv(null), null, true);
                    requireAssignable(e.returnType, actual, a.token, "注解元素 " + kv.getKey());
                }
            }
            for (Ast.MethodDecl e : target.methods) {
                if (e.annotationDefault == null && !a.values.containsKey(e.name)) {
                    throw typeError(a.token, "@" + target.name + " 缺少必填元素 " + e.name);
                }
            }
        }
    }

    /** 校验注解声明上的 @Target / @Retention / @Repeatable 元注解。 */
    private void checkMetaAnnotations(Ast.Annotation use, Ast.ClassDecl annotationType, String targetKind) {
        for (Ast.Annotation meta : annotationType.annotations) {
            String metaName = meta.name.contains(".") ? meta.name.substring(meta.name.lastIndexOf('.') + 1) : meta.name;
            if ("Target".equals(metaName)) {
                Set<String> allowed = annotationEnumNames(meta.values.get("value"));
                if (!allowed.isEmpty() && !allowed.contains(targetKind)) {
                    throw typeError(use.token, "@" + annotationType.name + " 不允许标注 " + targetKind
                            + "（@Target 限定 " + allowed + "）");
                }
            } else if ("Retention".equals(metaName)) {
                Set<String> policies = annotationEnumNames(meta.values.get("value"));
                for (String p : policies) {
                    if (!"SOURCE".equals(p) && !"CLASS".equals(p) && !"RUNTIME".equals(p)) {
                        throw typeError(meta.token, "非法 @Retention 策略: " + p);
                    }
                }
            } else if ("Repeatable".equals(metaName)) {
                Set<String> containers = annotationStringValues(meta.values.get("value"));
                for (String container : containers) {
                    Ast.ClassDecl holder = classes.get(resolve(container));
                    if (holder == null || !holder.isAnnotation) {
                        throw typeError(meta.token, "@Repeatable 指定的容器注解未定义: " + container);
                    }
                }
            }
        }
    }

    /** 字符串/枚举常量可统一作为注解值（含数组形式）；注解数组元素的语法类型由解析器统一置为 String，故按元素形状校验。 */
    private boolean isAnnotationStringValue(ZType expected, Ast.Expr expr) {
        boolean scalar = expected.isString() || expected.isReference();
        boolean array = expected.isArray()
                && (expected.elementType.isString() || expected.elementType.isReference());
        if (!scalar && !array) return false;
        if (expr instanceof Ast.Literal) return !array;
        if (expr instanceof Ast.ArrayInit) {
            if (!array) return false;
            for (Ast.Expr item : ((Ast.ArrayInit) expr).elements) {
                if (!isAnnotationStringValue(expected.elementType, item)) return false;
            }
            return true;
        }
        return expr instanceof Ast.FieldAccess;
    }

    /** 从注解元素表达式提取字符串值（字面量、数组或枚举常量名）。 */
    private static Set<String> annotationStringValues(Ast.Expr expr) {
        Set<String> out = new java.util.LinkedHashSet<>();
        collectAnnotationStrings(expr, out);
        return out;
    }

    /** 元注解枚举名归一：源码为 RUNTIME，而外部 .zbc 签名还原为 RetentionPolicy.RUNTIME。 */
    private static Set<String> annotationEnumNames(Ast.Expr expr) {
        Set<String> out = new java.util.LinkedHashSet<>();
        for (String v : annotationStringValues(expr)) {
            int dot = v.lastIndexOf('.');
            out.add(dot < 0 ? v : v.substring(dot + 1));
        }
        return out;
    }

    private static void collectAnnotationStrings(Ast.Expr expr, Set<String> out) {
        if (expr == null) return;
        if (expr instanceof Ast.Literal) {
            Object v = ((Ast.Literal) expr).value;
            if (v instanceof String) out.add((String) v);
        } else if (expr instanceof Ast.ArrayInit) {
            for (Ast.Expr item : ((Ast.ArrayInit) expr).elements) collectAnnotationStrings(item, out);
        } else {
            String q = qualifiedNameOf(expr);
            if (q != null) {
                int dot = q.lastIndexOf('.');
                out.add(dot < 0 ? q : q.substring(dot + 1));
            }
        }
    }

    private boolean overridesSomething(Ast.ClassDecl owner, Ast.MethodDecl method) {
        List<ZType> params = new ArrayList<>();
        for (Ast.Param p : method.params) params.add(Generics.erase(p.type, owner.typeParams, owner.typeBounds).erase());
        if (owner.superClass != null) {
            String full = resolve(owner.superClass);
            Ast.ClassDecl parent = full == null ? null : classes.get(full);
            if (parent != null) {
                Ast.MethodDecl hit = findInheritedMethod(parent, method.name, params, false);
                if (hit != null && !hit.isPrivate) return true;
            }
        }
        for (String iface : owner.interfaces) {
            String full = resolve(iface);
            Ast.ClassDecl target = full == null ? null : classes.get(full);
            if (target != null) {
                for (Ast.MethodDecl im : target.methods) {
                    if (!im.name.equals(method.name) || im.params.size() != params.size()) continue;
                    boolean match = true;
                    for (int i = 0; i < params.size(); i++) {
                        if (!Generics.erase(im.params.get(i).type, target.typeParams, target.typeBounds).erase().equals(params.get(i))) {
                            match = false;
                            break;
                        }
                    }
                    if (match) return true;
                }
            }
        }
        return false;
    }

    private void checkExtern(Ast.ExternDecl e) {
        if (natives == null) throw typeError(e.token, "未配置原生函数注册表，不能使用 extern " + e.fullName());
        NativeRegistry.Entry entry = natives.find(e.fullName());
        if (entry == null) throw typeError(e.token, "未注册的原生函数: " + e.fullName());
        if (!entry.returnType.equals(e.returnType.erase())) {
            throw typeError(e.token, "原生函数 " + e.fullName() + " 返回类型不匹配: 期望 " + entry.returnType + "，实际 " + e.returnType);
        }
        if (entry.paramTypes.size() != e.params.size()) {
            throw typeError(e.token, "原生函数 " + e.fullName() + " 参数数量不匹配");
        }
        for (int i = 0; i < e.params.size(); i++) {
            if (!entry.paramTypes.get(i).equals(e.params.get(i).type.erase())) {
                throw typeError(e.token, "原生函数 " + e.fullName() + " 第 " + (i + 1) + " 个参数类型不匹配: "
                        + entry.paramTypes.get(i) + " vs " + e.params.get(i).type);
            }
        }
    }

    /** 同一嵌套类家族（外层类与其任意层级内部类之间）允许互相访问私有成员。 */
    private static boolean sameNest(String rawA, String rawB) {
        if (rawA == null || rawB == null) return false;
        String a = rawA.replace('$', '.');
        String b = rawB.replace('$', '.');
        if (a.equals(b)) return true;
        if (a.startsWith(b + ".") || b.startsWith(a + ".")) return true;
        int da = a.lastIndexOf('.'), db = b.lastIndexOf('.');
        if (da < 0 || db < 0) return false;
        String pa = a.substring(0, da), pb = b.substring(0, db);
        return pa.equals(pb) || pa.startsWith(pb + ".") || pb.startsWith(pa + ".");
    }

    // ---------- 受检异常强制检查 ----------

    private void pushThrows() { thrownFrames.push(new java.util.LinkedHashSet<String>()); }
    private Set<String> popThrows() { return thrownFrames.pop(); }

    private void noteThrows(List<String> declared) {
        if (thrownFrames.isEmpty() || declared == null) return;
        Set<String> frame = thrownFrames.peek();
        for (String raw : declared) {
            String full = resolve(raw);
            if (full == null) full = raw;
            if (isCheckedException(full)) frame.add(full);
        }
    }

    private void noteThrownType(ZType type) {
        if (thrownFrames.isEmpty() || type == null || !type.isReference() || type.className == null) return;
        String full = resolve(type.className);
        if (full == null) full = type.className;
        if (isCheckedException(full)) thrownFrames.peek().add(full);
    }

    private boolean isCheckedException(String full) {
        if (full == null) return false;
        if (isSubtypeOf(full, "RuntimeException") || isSubtypeOf(full, "Error")) return false;
        return isSubtypeOf(full, "Exception") || isSubtypeOf(full, "Throwable");
    }

    private boolean isSubtypeOf(String full, String target) {
        if (full == null) return false;
        if (full.equals(target) || full.endsWith("." + target)) return true;
        Set<String> seen = new HashSet<>();
        java.util.Deque<String> queue = new java.util.ArrayDeque<>();
        queue.add(full);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            if (!seen.add(cur)) continue;
            List<String> parents = parentMap.get(cur);
            if (parents == null) {
                Ast.ClassDecl c = classes.get(cur);
                if (c != null) parents = c.directParents();
            }
            if (parents == null) continue;
            for (String p : parents) {
                String rp = resolve(p);
                if (rp == null) rp = p;
                if (rp.equals(target) || rp.endsWith("." + target)) return true;
                queue.add(rp);
            }
        }
        return false;
    }

    /** 检查方法体中未捕获的受检异常是否全部在 throws 声明中。 */
    private void verifyCheckedThrows(List<String> declared, Token token) {
        if (thrownFrames.isEmpty()) return;
        Set<String> remaining = popThrows();
        Set<String> allowed = new HashSet<>();
        if (declared != null) {
            for (String raw : declared) {
                String full = resolve(raw);
                allowed.add(full == null ? raw : full);
            }
        }
        for (String thrown : remaining) {
            boolean covered = false;
            for (String decl : allowed) {
                if (isSubtypeOf(thrown, decl)) { covered = true; break; }
            }
            if (!covered) throw typeError(token, "未处理的受检异常: " + thrown + "（需要 throws 声明或 catch）");
        }
    }

    /** 解析短名 / 全限定名到类表中的键。当前包优先，其次显式 import，最后唯一短名。 */
    private String resolve(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        if (raw.contains(".")) return classes.containsKey(raw) ? raw : null;
        String pkg = program.packageName == null ? "" : program.packageName;
        if (!pkg.isEmpty() && classes.containsKey(pkg + "." + raw)) return pkg + "." + raw;
        if (program.imports != null) {
            for (String imp : program.imports) {
                if (imp.startsWith("static ")) continue;
                if (imp.endsWith(".*")) {
                    String candidate = imp.substring(0, imp.length() - 1) + raw;
                    if (classes.containsKey(candidate)) return candidate;
                } else if (imp.endsWith("." + raw) && classes.containsKey(imp)) {
                    return imp;
                }
            }
        }
        List<String> hits = shortNames.get(raw);
        if (hits != null) {
            // 当前源程序或 REPL 会话自己声明的无包类，优先于带包名的标准库同名类。
            if (hits.contains(raw) && (sessionMode || declaresLocalClass(raw))) return raw;
            // 名字冲突时优先标准库中的带包类，内核兼容引导类仅作裸程序兜底。
            for (String hit : hits) if (hit.contains(".")) return hit;
            if (hits.size() == 1) return hits.get(0);
        }
        return classes.containsKey(raw) ? raw : null;
    }

    private boolean declaresLocalClass(String raw) {
        for (Ast.ClassDecl c : program.classes) {
            if (c.qualifiedName().equals(raw)) return true;
        }
        return false;
    }

    /** 静态导入短名展开：返回所属类全名；非静态导入或未命中返回 null。 */
    private String staticImportOwner(String name) {
        if (program.imports == null) return null;
        for (String imp : program.imports) {
            if (!imp.startsWith("static ")) continue;
            String target = imp.substring(7);
            if (target.endsWith(".*")) {
                String clsFull = resolve(target.substring(0, target.length() - 1));
                Ast.ClassDecl cls = clsFull == null ? null : classes.get(clsFull);
                if (cls == null) continue;
                for (Ast.MethodDecl m : cls.methods) {
                    if (m.isStatic && m.name.equals(name)) return clsFull;
                }
                for (Ast.FieldDecl f : cls.fields) {
                    if (f.isStatic && f.name.equals(name)) return clsFull;
                }
            } else {
                int dot = target.lastIndexOf('.');
                if (dot > 0 && target.substring(dot + 1).equals(name)) {
                    String clsFull = resolve(target.substring(0, dot));
                    if (clsFull != null && classes.containsKey(clsFull)) return clsFull;
                }
            }
        }
        return null;
    }

    private Ast.ClassDecl classOf(ZType type) {
        if (type == null || type.className == null) return null;
        ZType bound = currentTypeBounds.get(type.className);
        if (bound != null) return classOf(bound);
        if (currentTypeBounds.containsKey(type.className)) return classes.get(resolve("Object"));
        return classes.get(resolve(type.className));
    }

    /** 若表达式为类名（而非变量），返回对应的类声明，用于静态成员访问。 */
    private Ast.ClassDecl classRef(Ast.Expr expr, TypeEnv env) {
        String raw = qualifiedNameOf(expr);
        if (raw == null || env.get(raw) != null) return null;
        int dot = raw.lastIndexOf('.');
        if (dot >= 0 && env.get(raw.substring(0, dot)) != null) return null;
        String full = resolve(raw);
        return full == null ? null : classes.get(full);
    }

    private static Ast.ClassDecl builtinStringClass() {
        java.util.List<Ast.MethodDecl> methods = new ArrayList<>();
        methods.add(builtinMethod("length", ZType.INT));
        methods.add(builtinMethod("charAt", ZType.CHAR, new Ast.Param("index", ZType.INT)));
        methods.add(builtinMethod("substring", ZType.STRING, new Ast.Param("begin", ZType.INT)));
        methods.add(builtinMethod("substring", ZType.STRING,
                new Ast.Param("begin", ZType.INT), new Ast.Param("end", ZType.INT)));
        methods.add(builtinMethod("equals", ZType.BOOLEAN, new Ast.Param("other", ZType.STRING)));
        methods.add(builtinMethod("equalsIgnoreCase", ZType.BOOLEAN, new Ast.Param("other", ZType.STRING)));
        methods.add(builtinMethod("isEmpty", ZType.BOOLEAN));
        methods.add(builtinMethod("indexOf", ZType.INT, new Ast.Param("needle", ZType.STRING)));
        methods.add(builtinMethod("lastIndexOf", ZType.INT, new Ast.Param("needle", ZType.STRING)));
        methods.add(builtinMethod("startsWith", ZType.BOOLEAN, new Ast.Param("prefix", ZType.STRING)));
        methods.add(builtinMethod("endsWith", ZType.BOOLEAN, new Ast.Param("suffix", ZType.STRING)));
        methods.add(builtinMethod("contains", ZType.BOOLEAN, new Ast.Param("needle", ZType.STRING)));
        methods.add(builtinMethod("compareTo", ZType.INT, new Ast.Param("other", ZType.STRING)));
        methods.add(builtinMethod("trim", ZType.STRING));
        methods.add(builtinMethod("toUpper", ZType.STRING));
        methods.add(builtinMethod("toLower", ZType.STRING));
        methods.add(builtinMethod("replace", ZType.STRING,
                new Ast.Param("from", ZType.STRING), new Ast.Param("to", ZType.STRING)));
        methods.add(builtinMethod("repeat", ZType.STRING, new Ast.Param("count", ZType.INT)));
        methods.add(builtinMethod("split", ZType.array(ZType.STRING), new Ast.Param("separator", ZType.STRING)));
        methods.add(builtinMethod("concat", ZType.STRING, new Ast.Param("other", ZType.STRING)));
        methods.add(builtinMethod("parseInt", ZType.INT));
        methods.add(builtinMethod("toString", ZType.STRING));
        methods.add(new Ast.MethodDecl("join", ZType.STRING,
                java.util.Arrays.asList(new Ast.Param("sep", ZType.STRING),
                        new Ast.Param("parts", ZType.array(ZType.STRING))),
                new Ast.Block(null, new ArrayList<>()), true, false, null));
        methods.add(new Ast.MethodDecl("format", ZType.STRING,
                java.util.Arrays.asList(new Ast.Param("pattern", ZType.STRING),
                        new Ast.Param("args", ZType.OBJECT)),
                new Ast.Block(null, new ArrayList<>()), true, false, null));
        methods.add(new Ast.MethodDecl("valueOf", ZType.STRING,
                java.util.Arrays.asList(new Ast.Param("value", ZType.OBJECT)),
                new Ast.Block(null, new ArrayList<>()), true, false, null));
        return new Ast.ClassDecl("String", "String", new ArrayList<>(), methods, null,
                false, new ArrayList<>(), new ArrayList<>());
    }

    /** 兼容引导异常类（标准实现在 stdlib/std/lang/*.z）：Throwable → Exception → RuntimeException → 具体异常。 */
    private static final String[][] BUILTIN_EXCEPTIONS = {
            {"Throwable", null},
            {"Exception", "Throwable"},
            {"RuntimeException", "Exception"},
            {"IllegalArgumentException", "RuntimeException"},
            {"IndexOutOfBoundsException", "RuntimeException"},
            {"NullPointerException", "RuntimeException"},
            {"IllegalStateException", "RuntimeException"},
            {"ArithmeticException", "RuntimeException"},
            {"UnsupportedOperationException", "RuntimeException"},
            {"Error", "Throwable"},
            {"AssertionError", "Error"}
    };

    /** 供 Sema、解释器与编译器共享的内置异常类声明。 */
    public static List<Ast.ClassDecl> builtinClasses() {
        List<Ast.ClassDecl> out = new ArrayList<>();
        for (String[] spec : BUILTIN_EXCEPTIONS) {
            String name = spec[0];
            Token at = new Token(TokenType.IDENT, name, null, 0, 0);
            List<Ast.FieldDecl> fields = new ArrayList<>();
            fields.add(new Ast.FieldDecl("message", ZType.STRING, null, false, false, false));
            List<Ast.MethodDecl> methods = new ArrayList<>();
            if ("Throwable".equals(name)) {
                Token nameTok = new Token(TokenType.IDENT, "getMessage", null, 0, 0);
                List<Ast.Stmt> body = new ArrayList<>();
                body.add(new Ast.Return(new Token(TokenType.RETURN, "return", null, 0, 0),
                        new Ast.FieldAccess(new Ast.This(at), "message", at)));
                methods.add(new Ast.MethodDecl("getMessage", ZType.STRING,
                        new ArrayList<Ast.Param>(), new Ast.Block(at, body), false, false, nameTok));
            }
            List<Ast.Param> params = new ArrayList<>();
            params.add(new Ast.Param("message", ZType.STRING));
            List<Ast.Stmt> ctorBody = new ArrayList<>();
            if (spec[1] != null) {
                List<Ast.Expr> superArgs = new ArrayList<>();
                superArgs.add(new Ast.Var(new Token(TokenType.IDENT, "message", null, 0, 0), "message"));
                ctorBody.add(new Ast.SuperCall(at, superArgs));
            }
            ctorBody.add(new Ast.ExprStmt(at, new Ast.Assign(
                    new Ast.FieldAccess(new Ast.This(at), "message", at),
                    new Token(TokenType.ASSIGN, "=", null, 0, 0),
                    new Ast.Var(new Token(TokenType.IDENT, "message", null, 0, 0), "message"))));
            Ast.ConstructorDecl ctor = new Ast.ConstructorDecl(params, new Ast.Block(at, ctorBody));
            out.add(new Ast.ClassDecl(name, name, fields, methods, ctor,
                    false, spec[1], new ArrayList<String>(), new ArrayList<String>()));
        }
        return out;
    }

    private static Ast.MethodDecl builtinMethod(String name, ZType returnType, Ast.Param... params) {
        return new Ast.MethodDecl(name, returnType, java.util.Arrays.asList(params),
                new Ast.Block(null, new ArrayList<>()), false, false, null);
    }

    private void checkClass(Ast.ClassDecl c) {
        if (c.isAnnotation) {
            for (Ast.MethodDecl m : c.methods) {
                if (m.annotationDefault != null) {
                    ZType actual = typeOf(m.annotationDefault, new TypeEnv(null), null, true);
                    requireAssignable(m.returnType, actual, m.token, "注解元素默认值");
                }
            }
            return;
        }
        if (c.isInterface) {
            Set<String> methods = new HashSet<>();
            Ast.ClassDecl prevOwner = currentOwner;
            boolean prevStatic = currentStatic;
            Map<String, ZType> prevTypeBounds = currentTypeBounds;
            currentOwner = c;
            currentStatic = false;
            currentTypeBounds = c.typeBounds;
            try {
                for (Ast.MethodDecl m : c.methods) {
                    if (!methods.add(signature(m))) throw typeError(m.token, c.name + " 方法重复: " + signature(m));
                    if (m.isPrivate) throw typeError(m.token, "接口方法不能是 private: " + m.name);
                    if (m.isDefault || m.isStatic || m.body != null) {
                        if (m.body == null) throw typeError(m.token, "接口 default/static 方法必须有方法体: " + m.name);
                        if (m.isDefault && m.isStatic) throw typeError(m.token, "接口方法不能同时是 default 和 static: " + m.name);
                        checkMethod(m, c, m.isStatic);
                    } else if (m.isAbstract) {
                        throw typeError(m.token, "接口抽象方法不能声明 abstract: " + m.name);
                    }
                }
            } finally {
                currentOwner = prevOwner;
                currentStatic = prevStatic;
                currentTypeBounds = prevTypeBounds;
            }
            return;
        }
        Ast.ClassDecl prevOwner = currentOwner;
        boolean prevStatic = currentStatic;
        boolean prevInit = inInitializer;
        Map<String, ZType> prevTypeBounds = currentTypeBounds;
        currentOwner = c;
        currentStatic = false;
        inInitializer = false;
        currentTypeBounds = c.typeBounds;
        try {
        Ast.ClassDecl superCls = null;
        if (c.superClass != null) {
            String full = resolve(c.superClass);
            superCls = full == null ? null : classes.get(full);
            if (superCls == null) throw typeError(null, c.name + " 的父类未定义: " + c.superClass);
            if (superCls.isInterface) throw typeError(null, c.name + " 不能继承接口: " + c.superClass);
            if (superCls.isFinal) throw typeError(null, c.name + " 不能继承 final 类: " + c.superClass);
            if (TypeHierarchy.collect(parentMap, c.qualifiedName()).contains(c.qualifiedName())) {
                throw typeError(null, c.name + " 存在循环继承");
            }
        }
        Set<String> fields = new HashSet<>();
        for (Ast.FieldDecl f : c.fields) {
            if (!fields.add(f.name)) throw typeError(null, c.name + " 字段重复: " + f.name);
            if (f.initializer != null) {
                currentEnv = new TypeEnv(null);
                currentOwner = c;
                currentStatic = f.isStatic;
                ZType actual = typeOf(f.initializer, currentEnv, c, f.isStatic);
                requireAssignable(Generics.erase(f.type, c.typeParams, c.typeBounds), actual, null,
                        "字段 " + f.name, f.initializer);
            }
        }
        boolean hasStaticInit = false;
        if (c.isAbstract && c.isFinal) throw typeError(null, c.name + " abstract 类不能同时声明 final");
        Set<String> methods = new HashSet<>();
        for (Ast.MethodDecl m : c.methods) {
            if ("<clinit>".equals(m.name)) {
                if (hasStaticInit) throw typeError(m.token, c.name + " static 初始化块重复");
                if (!m.isStatic) throw typeError(m.token, "static 初始化块必须是 static");
                hasStaticInit = true;
                continue;
            }
            boolean implicitAbstract = c.isInterface && !m.isStatic && !m.isExtern && m.body == null;
            if (m.isAbstract || implicitAbstract) {
                if (!c.isAbstract && !c.isInterface) {
                    throw typeError(m.token, c.name + " 不是 abstract 类，不能声明抽象方法 " + m.name);
                }
                if (m.isStatic || m.isPrivate || m.isFinal || m.isExtern) {
                    throw typeError(m.token, "抽象方法 " + m.name + " 不能是 static/private/final/extern");
                }
                if (m.body != null) throw typeError(m.token, "抽象方法 " + m.name + " 不能有方法体");
            } else if (m.body == null && !m.isExtern) {
                throw typeError(m.token, "方法 " + m.name + " 缺少方法体（请声明 abstract）");
            }
            if (!methods.add(signature(m))) throw typeError(m.token, c.name + " 方法重复: " + signature(m));
            checkOverride(m, superCls, c);
            if (!m.isAbstract && !m.isExtern) checkMethod(m, c, m.isStatic);
        }
        for (Ast.MethodDecl m : c.methods) {
            if ("<clinit>".equals(m.name)) {
                inInitializer = true;
                checkMethod(m, c, true);
                inInitializer = false;
            }
        }
        // 接口契约校验：实现类或其父类必须提供接口声明的全部方法签名（擦除型变量后比较）。
        Set<String> inheritedMethods = new HashSet<>();
        for (Ast.MethodDecl m : c.methods) inheritedMethods.add(erasedSignature(m, c.typeParams));
        for (Ast.ClassDecl p = superCls; p != null; ) {
            for (Ast.MethodDecl pm : p.methods) inheritedMethods.add(erasedSignature(pm, p.typeParams));
            String next = p.superClass == null ? null : resolve(p.superClass);
            p = next == null ? null : classes.get(next);
        }
        for (String iface : c.interfaces) {
            String full = resolve(iface);
            Ast.ClassDecl target = full == null ? null : classes.get(full);
            if (target == null) throw typeError(null, c.name + " 的接口未定义: " + iface);
            if (!target.isInterface) throw typeError(null, iface + " 不是接口");
        }
        if (!c.isInterface) {
            Set<String> ifaceMethods = new HashSet<>();
            for (String iface : c.interfaces) collectInterfaceAbstracts(resolve(iface), ifaceMethods);
            for (String sig : ifaceMethods) {
                if (!inheritedMethods.contains(sig)) {
                    throw typeError(null, c.name + " 未实现接口方法 " + sig);
                }
            }
        }
        // abstract 契约校验：非抽象类必须实现父类链与接口链上的全部抽象方法。
        if (!c.isAbstract && !c.isInterface) {
            Set<String> implemented = new HashSet<>();
            for (Ast.ClassDecl p = c; p != null; ) {
                for (Ast.MethodDecl pm : p.methods) {
                    if (!pm.isAbstract && pm.body != null) implemented.add(erasedSignature(pm, p.typeParams));
                }
                String next = p.superClass == null ? null : resolve(p.superClass);
                p = next == null ? null : classes.get(next);
            }
            Set<String> required = new HashSet<>();
            for (Ast.ClassDecl p = superCls; p != null; ) {
                for (Ast.MethodDecl pm : p.methods) {
                    if (pm.isAbstract) required.add(erasedSignature(pm, p.typeParams));
                }
                String next = p.superClass == null ? null : resolve(p.superClass);
                p = next == null ? null : classes.get(next);
            }
            for (String iface : c.interfaces) collectInterfaceAbstracts(resolve(iface), required);
            for (String sig : required) {
                if (!implemented.contains(sig)) {
                    throw typeError(null, c.name + " 未实现抽象方法: " + sig);
                }
            }
        }
        for (Ast.ConstructorDecl ctor : c.constructors) {
            TypeEnv env = new TypeEnv(null);
            env.define("this", thisType(c));
            for (Ast.Param p : ctor.params) {
                env.define(p.name, p.type, p.isFinal);
            }
            pushThrows();
            try {
            for (String thrown : ctor.throwsTypes) {
                if (resolve(thrown) == null) throw typeError(ctor.token, "throws 类型未定义: " + thrown);
            }
            Ast.ThisCall delegated = firstThisCall(ctor);
            if (delegated != null) {
                List<ZType> argTypes = new ArrayList<>();
                for (Ast.Expr a : delegated.args) argTypes.add(typeOf(a, env, c, false));
                Ast.ConstructorDecl target = findConstructor(c, argTypes);
                if (target == null) {
                    throw typeError(delegated.token, "没有匹配的构造器: " + c.name);
                }
                noteThrows(target.throwsTypes);
                if (target == ctor || firstThisCall(target) != null) {
                    throw typeError(delegated.token, "构造器 this(...) 委托不允许循环或链式调用");
                }
                inInitializer = true;
                for (Ast.Expr a : delegated.args) typeOf(a, env, c, false);
                inInitializer = false;
            } else {
                inInitializer = true;
                exec(ctor.body, env, c, false, ZType.VOID);
                inInitializer = false;
            }
            } finally {
                verifyCheckedThrows(ctor.throwsTypes, ctor.token);
            }
        }
        } finally {
            currentOwner = prevOwner;
            currentStatic = prevStatic;
            inInitializer = prevInit;
            currentTypeBounds = prevTypeBounds;
        }
    }

    private void checkMethod(Ast.MethodDecl m, Ast.ClassDecl owner, boolean isStatic) {
        Ast.ClassDecl prevOwner = currentOwner;
        boolean prevStatic = currentStatic;
        Map<String, ZType> prevTypeBounds = currentTypeBounds;
        currentOwner = owner;
        currentStatic = isStatic;
        try {
        TypeEnv env = new TypeEnv(null);
        java.util.List<String> typeParams = new java.util.ArrayList<>();
        java.util.Map<String, ZType> typeBounds = new java.util.LinkedHashMap<>();
        if (owner != null) { typeParams.addAll(owner.typeParams); typeBounds.putAll(owner.typeBounds); }
        typeParams.addAll(m.typeParams);
        typeBounds.putAll(m.typeBounds);
        currentTypeBounds = typeBounds;
        for (String tp : m.typeParams) {
            ZType bound = m.typeBounds.get(tp);
            if (bound != null && resolve(bound.className) == null) {
                throw typeError(m.token, "泛型上界未定义: " + bound);
            }
        }
        if (!isStatic && owner != null) env.define("this", thisType(owner));
        for (Ast.Param p : m.params) {
            // 方法体内保留类型变量（T/E），仅编译器在生成字节码时擦除，以支持泛型类型流动。
            env.define(p.name, p.type, p.isFinal);
        }
        for (String thrown : m.throwsTypes) {
            if (resolve(thrown) == null) throw typeError(m.token, "throws 类型未定义: " + thrown);
        }
        if (m.body != null) {
            pushThrows();
            try {
                exec(m.body, env, owner, isStatic, m.returnType);
            } finally {
                verifyCheckedThrows(m.throwsTypes, m.token);
            }
        }
        } finally {
            currentOwner = prevOwner;
            currentStatic = prevStatic;
            currentTypeBounds = prevTypeBounds;
        }
    }

    /** 校验子类方法对父类方法的重写是否合法。 */
    private void checkOverride(Ast.MethodDecl m, Ast.ClassDecl superCls, Ast.ClassDecl owner) {
        if (superCls == null || m.isStatic || m.isExtern || "<clinit>".equals(m.name)) return;
        List<ZType> params = new ArrayList<>();
        for (Ast.Param p : m.params) params.add(p.type.erase());
        Ast.MethodDecl parent = findInheritedMethod(superCls, m.name, params, false);
        if (parent == null || parent.isPrivate) return;
        if (parent.isFinal) throw typeError(m.token, "不能重写 final 方法: " + parent.name);
        ZType expected = Generics.erase(parent.returnType, superCls.typeParams, superCls.typeBounds);
        ZType actual = Generics.erase(m.returnType, owner.typeParams, owner.typeBounds);
        if (!expected.equals(actual)) {
            throw typeError(m.token, "重写方法 " + m.name + " 返回类型不匹配: 期望 " + expected + "，实际 " + actual);
        }
        for (String thrown : m.throwsTypes) {
            String full = resolve(thrown);
            if (full == null) full = thrown;
            if (!isCheckedException(full)) continue;
            boolean allowed = false;
            for (String parentThrown : parent.throwsTypes) {
                String pf = resolve(parentThrown);
                if (pf == null) pf = parentThrown;
                if (isSubtypeOf(full, pf)) { allowed = true; break; }
            }
            if (!allowed) throw typeError(m.token, "重写方法 " + m.name + " 抛出了父类未声明的受检异常: " + thrown);
        }
    }

    /** 沿父类链查找同签名方法；要求静态性与调用方式一致。 */
    private Ast.MethodDecl findInheritedMethod(Ast.ClassDecl cls, String name,
                                               List<ZType> paramTypes, boolean isStatic) {
        for (Ast.ClassDecl p = cls; p != null; ) {
            for (Ast.MethodDecl m : p.methods) {
                if (!m.name.equals(name) || m.isStatic != isStatic || m.params.size() != paramTypes.size()) continue;
                boolean match = true;
                for (int i = 0; i < paramTypes.size(); i++) {
                    if (!Generics.erase(m.params.get(i).type, p.typeParams, p.typeBounds).erase().equals(paramTypes.get(i).erase())) {
                        match = false;
                        break;
                    }
                }
                if (match) return m;
            }
            String next = p.superClass == null ? null : resolve(p.superClass);
            p = next == null ? null : classes.get(next);
        }
        return null;
    }

    private void exec(Ast.Stmt stmt, TypeEnv env, Ast.ClassDecl owner, boolean isStatic, ZType returnType) {
        this.currentEnv = env;
        this.currentOwner = owner;
        this.currentStatic = isStatic;
        if (stmt instanceof Ast.Block) {
            TypeEnv block = new TypeEnv(env);
            for (Ast.Stmt s : ((Ast.Block) stmt).statements) exec(s, block, owner, isStatic, returnType);
            return;
        }
        if (stmt instanceof Ast.VarDecl) {
            Ast.VarDecl v = (Ast.VarDecl) stmt;
            if (v.initializer != null) {
                ZType actual = typeOf(v.initializer, env, owner, isStatic);
                requireAssignable(v.type, actual, v.token, "变量 " + v.name, v.initializer);
            }
            env.define(v.name, v.type, v.isFinal);
            return;
        }
        if (stmt instanceof Ast.ExprStmt) {
            typeOf(((Ast.ExprStmt) stmt).expr, env, owner, isStatic);
            return;
        }
        if (stmt instanceof Ast.If) {
            Ast.If s = (Ast.If) stmt;
            requireBoolean(typeOf(s.condition, env, owner, isStatic), s.token);
            exec(s.thenBranch, new TypeEnv(env), owner, isStatic, returnType);
            if (s.elseBranch != null) exec(s.elseBranch, new TypeEnv(env), owner, isStatic, returnType);
            return;
        }
        if (stmt instanceof Ast.While) {
            Ast.While s = (Ast.While) stmt;
            requireBoolean(typeOf(s.condition, env, owner, isStatic), s.token);
            exec(s.body, new TypeEnv(env), owner, isStatic, returnType);
            return;
        }
        if (stmt instanceof Ast.For) {
            Ast.For s = (Ast.For) stmt;
            TypeEnv loop = new TypeEnv(env);
            if (s.init != null) exec(s.init, loop, owner, isStatic, returnType);
            if (s.condition != null) requireBoolean(typeOf(s.condition, loop, owner, isStatic), s.token);
            if (s.update != null) typeOf(s.update, loop, owner, isStatic);
            exec(s.body, new TypeEnv(loop), owner, isStatic, returnType);
            return;
        }
        if (stmt instanceof Ast.DoWhile) {
            Ast.DoWhile s = (Ast.DoWhile) stmt;
            exec(s.body, new TypeEnv(env), owner, isStatic, returnType);
            requireBoolean(typeOf(s.condition, env, owner, isStatic), s.token);
            return;
        }
        if (stmt instanceof Ast.Try) {
            Ast.Try s = (Ast.Try) stmt;
            pushThrows();
            exec(s.body, new TypeEnv(env), owner, isStatic, returnType);
            Set<String> unhandled = popThrows();
            if (!thrownFrames.isEmpty()) {
                Set<String> frame = thrownFrames.peek();
                for (String thrown : unhandled) {
                    boolean caught = false;
                    for (Ast.Catch c : s.catches) {
                        for (ZType ct : c.types) {
                            String full = resolve(ct.className);
                            if (full != null && isSubtypeOf(thrown, full)) { caught = true; break; }
                        }
                        if (caught) break;
                    }
                    if (!caught) frame.add(thrown);
                }
            }
            for (Ast.Catch c : s.catches) {
                List<String> resolvedNames = new java.util.ArrayList<>();
                for (ZType ct : c.types) {
                    String full = resolve(ct.className);
                    if (full == null) throw typeError(c.token, "catch 类型未定义: " + ct);
                    resolvedNames.add(full);
                }
                // 传递全限定名给编译器，避免短名 Exception 指向内核引导类而漏捕 std.lang.* 异常链。
                c.resolvedNames = resolvedNames;
                TypeEnv catchEnv = new TypeEnv(env);
                catchEnv.define(c.name, commonCatchType(c.types), true);
                exec(c.body, catchEnv, owner, isStatic, returnType);
            }
            if (s.finallyBlock != null) exec(s.finallyBlock, new TypeEnv(env), owner, isStatic, returnType);
            return;
        }
        if (stmt instanceof Ast.Synchronized) {
            Ast.Synchronized s = (Ast.Synchronized) stmt;
            ZType lockType = typeOf(s.lock, env, owner, isStatic);
            if (!lockType.isReference() && !lockType.isArray()) {
                throw typeError(s.token, "synchronized 需要对象或数组作为锁");
            }
            exec(s.body, new TypeEnv(env), owner, isStatic, returnType);
            return;
        }
        if (stmt instanceof Ast.Throw) {
            Ast.Throw s = (Ast.Throw) stmt;
            ZType value = typeOf(s.value, env, owner, isStatic);
            if (!value.isReference()) throw typeError(s.token, "throw 需要引用类型或异常对象");
            noteThrownType(value);
            return;
        }
        if (stmt instanceof Ast.Assert) {
            Ast.Assert s = (Ast.Assert) stmt;
            requireBoolean(typeOf(s.condition, env, owner, isStatic), s.token);
            if (s.message != null) {
                ZType msg = typeOf(s.message, env, owner, isStatic);
                if (!msg.isString() && !msg.isReference()) {
                    throw typeError(s.token, "assert 消息必须是 String 或引用类型");
                }
            }
            return;
        }
        if (stmt instanceof Ast.SuperCall) {
            Ast.SuperCall s = (Ast.SuperCall) stmt;
            if (owner == null || owner.superClass == null || isStatic) {
                throw typeError(s.token, "super(...) 只能在有父类的构造器中使用");
            }
            String full = resolve(owner.superClass);
            Ast.ClassDecl parent = full == null ? null : classes.get(full);
            if (parent == null) throw typeError(s.token, "父类未定义: " + owner.superClass);
            List<ZType> argTypes = new ArrayList<>();
            for (Ast.Expr a : s.args) argTypes.add(typeOf(a, env, owner, false));
            if (parent.constructors.isEmpty()) {
                if (!argTypes.isEmpty()) throw typeError(s.token, parent.name + " 没有构造器");
            } else {
                Ast.ConstructorDecl target = findConstructor(parent, argTypes);
                if (target == null) throw typeError(s.token, parent.name + " 没有匹配的构造器");
                noteThrows(target.throwsTypes);
            }
            return;
        }
        if (stmt instanceof Ast.ForEach) {
            Ast.ForEach f = (Ast.ForEach) stmt;
            ZType src = typeOf(f.source, env, owner, isStatic);
            if (src.isArray()) {
                f.arraySource = true;
                if (!isAssignable(f.elemType, src.elementType.erase(), null)) {
                    throw typeError(f.token, "增强 for 元素类型不匹配: " + src.elementType + " -> " + f.elemType);
                }
            } else if (src.isReference()) {
                f.arraySource = false;
                String full = resolve(src.className);
                Ast.MethodDecl iterator = full == null ? null : findAnyMethod(full, "iterator", 0);
                if (iterator == null) {
                    throw typeError(f.token, "增强 for 需要数组或实现 Iterable（缺少 iterator()）: " + src);
                }
                String iterFull = resolve(iterator.returnType.className);
                Ast.MethodDecl hasNext = iterFull == null ? null : findAnyMethod(iterFull, "hasNext", 0);
                Ast.MethodDecl next = iterFull == null ? null : findAnyMethod(iterFull, "next", 0);
                if (hasNext == null || next == null) {
                    throw typeError(f.token, "iterator() 返回值缺少 hasNext()/next(): " + iterator.returnType);
                }
            } else {
                throw typeError(f.token, "增强 for 需要数组或 Iterable，实际类型: " + src);
            }
            TypeEnv loop = new TypeEnv(env);
            loop.define(f.name, f.elemType, true);
            exec(f.body, loop, owner, isStatic, returnType);
            return;
        }
        if (stmt instanceof Ast.ThisCall) {
            Ast.ThisCall s = (Ast.ThisCall) stmt;
            if (owner == null || isStatic) throw typeError(s.token, "this(...) 只能在构造器中使用");
            List<ZType> argTypes = new ArrayList<>();
            for (Ast.Expr a : s.args) argTypes.add(typeOf(a, env, owner, false));
            if (findConstructor(owner, argTypes) == null) {
                throw typeError(s.token, owner.name + " 没有匹配的构造器");
            }
            return;
        }
        if (stmt instanceof Ast.Return) {
            Ast.Return r = (Ast.Return) stmt;
            if (returnType.isVoid()) {
                if (r.value != null) throw typeError(r.token, "void 方法不能返回值");
            } else {
                if (r.value == null) throw typeError(r.token, "非 void 方法必须返回值");
                ZType actual = typeOf(r.value, env, owner, isStatic);
                requireAssignable(returnType, actual, r.token, "return", r.value);
            }
            return;
        }
        if (stmt instanceof Ast.Break || stmt instanceof Ast.Continue) return;
        throw typeError(stmt.token, "未知语句");
    }

    private ZType typeOf(Ast.Expr expr, TypeEnv env, Ast.ClassDecl owner, boolean isStatic) {
        if (expr instanceof Ast.Lambda) return ZType.OBJECT;
        if (expr instanceof Ast.Literal) return ((Ast.Literal) expr).type;
        if (expr instanceof Ast.Var) {
            String name = ((Ast.Var) expr).name;
            if (name.equals("print")) return ZType.VOID;
            ZType type = env.get(name);
            if (type != null) return type;
            if (functions.containsKey(name)) return ZType.VOID;
            if (owner != null) {
                Ast.FieldDecl sf = findField(owner, name);
                if (sf != null && sf.isStatic) {
                    return substitute(sf.type, owner, ZType.ref(owner.qualifiedName()));
                }
                for (Ast.MethodDecl m : owner.methods) {
                    if (m.name.equals(name)) return m.returnType;
                }
            }
            String siOwner = staticImportOwner(name);
            if (siOwner != null) {
                Ast.ClassDecl cls = classes.get(siOwner);
                Ast.FieldDecl sf = findField(cls, name);
                if (sf != null && sf.isStatic) {
                    ((Ast.Var) expr).staticImportOwner = siOwner;
                    return substitute(sf.type, cls, ZType.ref(cls.qualifiedName()));
                }
            }
            throw typeError(expr.token, "未定义符号: " + name);
        }
        if (expr instanceof Ast.This) {
            if (isStatic || owner == null) throw typeError(expr.token, "static 上下文不能使用 this");
            return thisType(owner);
        }
        if (expr instanceof Ast.Binary) {
            Ast.Binary b = (Ast.Binary) expr;
            ZType rawLeft = typeOf(b.left, env, owner, isStatic);
            ZType rawRight = typeOf(b.right, env, owner, isStatic);
            ZType left = unboxType(rawLeft);
            ZType right = unboxType(rawRight);
            if (b.op.type == TokenType.AND_AND || b.op.type == TokenType.OR_OR) {
                requireBoolean(left, b.op);
                requireBoolean(right, b.op);
                return ZType.BOOLEAN;
            }
            if (b.op.type == TokenType.EQ || b.op.type == TokenType.NE) {
                if (rawLeft == ZType.NULL || rawRight == ZType.NULL) {
                    ZType other = rawLeft == ZType.NULL ? rawRight : rawLeft;
                    if (!other.isReference()) {
                        throw typeError(b.op, "不可比较的类型: " + rawLeft + " 与 " + rawRight);
                    }
                    return ZType.BOOLEAN;
                }
                if (!compatibleForEquality(left, right)) throw typeError(b.op, "不可比较的类型: " + left + " 与 " + right);
                return ZType.BOOLEAN;
            }
            if (b.op.type == TokenType.PLUS && (left.isString() || right.isString())) {
                return ZType.STRING;
            }
            if (!left.isNumeric() || !right.isNumeric()) throw typeError(b.op, "算术运算要求数值类型");
            if (b.op.type == TokenType.LT || b.op.type == TokenType.LE
                    || b.op.type == TokenType.GT || b.op.type == TokenType.GE) return ZType.BOOLEAN;
            return promote(left, right);
        }
        if (expr instanceof Ast.Unary) {
            Ast.Unary u = (Ast.Unary) expr;
            ZType t = unboxType(typeOf(u.operand, env, owner, isStatic));
            if (u.op.type == TokenType.BANG) {
                requireBoolean(t, u.op);
                return ZType.BOOLEAN;
            }
            if (u.op.type == TokenType.INCREMENT || u.op.type == TokenType.DECREMENT) {
                checkNotFinal(u.operand, env, owner, isStatic);
                return requireNumeric(t, u.op);
            }
            if (u.op.type == TokenType.BIT_NOT) return ZType.INT;
            return promote(t, ZType.INT);
        }
        if (expr instanceof Ast.Postfix) {
            Ast.Postfix p = (Ast.Postfix) expr;
            checkNotFinal(p.target, env, owner, isStatic);
            return requireNumeric(unboxType(typeOf(p.target, env, owner, isStatic)), p.op);
        }
        if (expr instanceof Ast.Assign) {
            Ast.Assign a = (Ast.Assign) expr;
            checkNotFinal(a.target, env, owner, isStatic);
            ZType targetType = typeOf(a.target, env, owner, isStatic);
            ZType valueType = typeOf(a.value, env, owner, isStatic);
            requireAssignable(targetType, valueType, a.op, "赋值", a.value);
            return targetType;
        }
        if (expr instanceof Ast.Index) {
            Ast.Index idx = (Ast.Index) expr;
            ZType target = typeOf(idx.target, env, owner, isStatic);
            if (!ZType.INT.equals(typeOf(idx.index, env, owner, isStatic))) {
                throw typeError(idx.token, "数组下标必须是 int");
            }
            if (!target.isArray()) throw typeError(idx.token, "下标运算要求数组类型，实际为 " + target);
            return target.elementType;
        }
        if (expr instanceof Ast.ArrayNew) {
            Ast.ArrayNew n = (Ast.ArrayNew) expr;
            requireNumeric(typeOf(n.size, env, owner, isStatic), n.token);
            return ZType.array(n.elementType.erase());
        }
        if (expr instanceof Ast.ArrayInit) {
            Ast.ArrayInit init = (Ast.ArrayInit) expr;
            ZType elem = init.elementType.erase();
            for (Ast.Expr e : init.elements) {
                requireAssignable(elem, typeOf(e, env, owner, isStatic), e.token, "数组元素", e);
            }
            return ZType.array(elem);
        }
        if (expr instanceof Ast.FieldAccess) {
            Ast.FieldAccess f = (Ast.FieldAccess) expr;
            Ast.ClassDecl ref = classRef(f.object, env);
            if (ref != null) {
                Ast.FieldDecl field = findField(ref, f.name);
                if (field == null) throw typeError(f.token, ref.name + " 没有字段 " + f.name);
                if (field.isPrivate && owner != null && !sameNest(owner.qualifiedName(), ref.qualifiedName())) {
                    throw typeError(f.token, "不能访问私有字段 " + ref.name + "." + f.name);
                }
                if (!field.isStatic) throw typeError(f.token, "非静态字段不能通过类名访问: " + ref.name + "." + f.name);
                return substitute(field.type, ref, ZType.ref(ref.qualifiedName()));
            }
            ZType objectType = typeOf(f.object, env, owner, isStatic);
            if (objectType.isArray()) {
                if ("length".equals(f.name)) {
                    f.arrayLength = true;
                    return ZType.INT;
                }
                throw typeError(f.token, "数组没有字段 " + f.name);
            }
            Ast.ClassDecl cls = classOf(objectType);
            if (cls == null) throw typeError(f.token, "未知类型: " + objectType);
            Ast.FieldDecl field = findField(cls, f.name);
            if (field == null) throw typeError(f.token, cls.name + " 没有字段 " + f.name);
            if (field.isStatic) throw typeError(f.token, "静态字段应通过类名访问: " + cls.name + "." + f.name);
            // 顶层脚本/宿主函数不受 private 限制，仅类方法之间拦截跨类私有访问。
            if (field.isPrivate && owner != null && !sameNest(owner.qualifiedName(), cls.qualifiedName())) {
                throw typeError(f.token, "不能访问私有字段 " + cls.name + "." + f.name);
            }
            return substitute(field.type, cls, objectType);
        }
        if (expr instanceof Ast.New) {
            Ast.New n = (Ast.New) expr;
            if ("String".equals(n.className) || "String".equals(resolve(n.className))) {
                throw typeError(n.token, "String 是内置类，请使用字符串字面量创建");
            }
            String full = resolve(n.className);
            Ast.ClassDecl cls = full == null ? null : classes.get(full);
            if (cls == null) throw typeError(n.token, "未知类: " + n.className);
            // 固化为全限定名，避免编译产物以短名实例化时与标准库同名类（如 Logger）冲突。
            n.className = full;
            if (cls.isInterface) throw typeError(n.token, "不能实例化接口: " + cls.name);
            if (cls.isAbstract) throw typeError(n.token, "不能实例化 abstract 类: " + cls.name);
            List<ZType> argTypes = new ArrayList<>();
            for (Ast.Expr a : n.args) argTypes.add(typeOf(a, env, owner, isStatic));
            // diamond <>：优先从构造器实参推断类型实参，无法推断则回退 Object。
            List<ZType> effectiveTypeArgs = n.typeArgs;
            if (n.diamond) {
                effectiveTypeArgs = new ArrayList<>();
                for (int i = 0; i < cls.typeParams.size(); i++) effectiveTypeArgs.add(ZType.OBJECT);
                if (!argTypes.isEmpty()) {
                    List<ZType> inferred = inferFromConstructorArgs(cls, argTypes);
                    if (inferred != null) effectiveTypeArgs = inferred;
                }
            }
            if (!effectiveTypeArgs.isEmpty()) {
                if (cls.typeParams.isEmpty() || effectiveTypeArgs.size() != cls.typeParams.size()) {
                    throw typeError(n.token, cls.name + " 泛型实参数量不匹配: 期望 "
                            + cls.typeParams.size() + "，实际 " + effectiveTypeArgs.size());
                }
            }
            if (cls.constructors.isEmpty()) {
                if (!argTypes.isEmpty()) throw typeError(n.token, cls.name + " 没有构造器");
            } else {
                Ast.ConstructorDecl target = findConstructor(cls, argTypes);
                if (target == null) throw typeError(n.token, cls.name + " 没有匹配的构造器");
                noteThrows(target.throwsTypes);
                checkArgs(n.token, target.params, n.args, env, owner, isStatic, cls.typeParams);
            }
            return effectiveTypeArgs.isEmpty() ? ZType.ref(cls.qualifiedName())
                    : ZType.generic(cls.qualifiedName(), effectiveTypeArgs);
        }
        if (expr instanceof Ast.Cast) {
            Ast.Cast c = (Ast.Cast) expr;
            ZType source = typeOf(c.value, env, owner, isStatic);
            if (!c.type.isNumeric() || !source.isNumeric()) {
                if (!c.type.equals(source) && !(c.type.isReference() && source.isReference())) {
                    // Object 拆箱强转：供泛型与增强 for 的 iterator().next() 使用。
                    boolean unboxFromObject = source.equals(ZType.OBJECT)
                            && (c.type.isNumeric() || c.type.equals(ZType.BOOLEAN));
                    if (!unboxFromObject) {
                        throw typeError(c.token, "非法强转: " + source + " -> " + c.type);
                    }
                }
            }
            return c.type;
        }
        if (expr instanceof Ast.Ternary) {
            Ast.Ternary t = (Ast.Ternary) expr;
            requireBoolean(typeOf(t.condition, env, owner, isStatic), t.token);
            ZType a = typeOf(t.thenExpr, env, owner, isStatic);
            ZType b = typeOf(t.elseExpr, env, owner, isStatic);
            if (a.isNumeric() && b.isNumeric()) return promote(a, b);
            // Java 三元语义：null 与引用类型分支的公共类型是另一分支。
            if (a == ZType.NULL) return b;
            if (b == ZType.NULL) return a;
            return a;
        }
        if (expr instanceof Ast.Call) return typeCall((Ast.Call) expr, env, owner, isStatic);
        throw typeError(expr.token, "未知表达式");
    }

    private static ZType substitute(ZType type, Ast.ClassDecl cls, ZType receiver) {
        if (cls.typeParams.isEmpty()) return type.erase();
        if (type.isArray()) return ZType.array(substitute(type.elementType, cls, receiver));
        if (type.className != null && cls.typeParams.contains(type.className)) {
            int i = cls.typeParams.indexOf(type.className);
            if (!receiver.typeArgs.isEmpty() && i < receiver.typeArgs.size()) {
                ZType arg = receiver.typeArgs.get(i);
                // 通配符接收者按捕获转换取上界：? extends T -> T，? super T / ? -> Object。
                if (arg.kind == ZType.Kind.WILDCARD) {
                    return arg.wildUpper == null ? ZType.OBJECT : arg.wildUpper;
                }
                return arg;
            }
            ZType bound = cls.typeBounds.get(type.className);
            return bound == null ? ZType.OBJECT : bound.erase();
        }
        if (!type.typeArgs.isEmpty()) {
            List<ZType> args = new ArrayList<>();
            for (ZType a : type.typeArgs) args.add(substitute(a, cls, receiver));
            return ZType.generic(type.className, args);
        }
        return Generics.erase(type, cls.typeParams, cls.typeBounds);
    }

    private Ast.FieldDecl findField(Ast.ClassDecl cls, String name) {
        for (Ast.FieldDecl field : cls.fields) if (field.name.equals(name)) return field;
        if (cls.superClass != null) {
            String full = resolve(cls.superClass);
            Ast.ClassDecl parent = full == null ? null : classes.get(full);
            if (parent != null) {
                Ast.FieldDecl hit = findField(parent, name);
                if (hit != null) return hit;
            }
        }
        for (String iface : cls.interfaces) {
            String full = resolve(iface);
            Ast.ClassDecl parent = full == null ? null : classes.get(full);
            if (parent != null) {
                Ast.FieldDecl hit = findField(parent, name);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    /** final 字段只能在所属类的构造器或 static 初始化块中赋值。 */
    private void checkNotFinal(Ast.Expr target, TypeEnv env, Ast.ClassDecl owner, boolean isStatic) {
        if (target instanceof Ast.Var) {
            String name = ((Ast.Var) target).name;
            if (env.isFinal(name)) throw typeError(target.token, "final 变量不能重新赋值: " + name);
            if (inInitializer || owner == null) return;
            Ast.FieldDecl local = findField(owner, name);
            if (local != null && local.isStatic && local.isFinal) {
                throw typeError(target.token, "final 字段不能重新赋值: " + owner.name + "." + local.name);
            }
            return;
        }
        if (inInitializer) return;
        if (!(target instanceof Ast.FieldAccess)) return;
        Ast.FieldAccess f = (Ast.FieldAccess) target;
        Ast.ClassDecl cls = classRef(f.object, env);
        if (cls == null) cls = classOf(typeOf(f.object, env, owner, isStatic));
        if (cls == null) return;
        Ast.FieldDecl field = findField(cls, f.name);
        if (field != null && field.isFinal) {
            throw typeError(f.token, "final 字段不能重新赋值: " + cls.name + "." + f.name);
        }
    }

    private boolean isVarargsPackCall(List<Ast.Param> params, List<ZType> argTypes, Token token) {
        if (params.isEmpty() || !params.get(params.size() - 1).isVarargs) return false;
        int fixed = params.size() - 1;
        if (argTypes.size() < fixed) return false;
        ZType arrType = Generics.erase(params.get(fixed).type,
                currentOwner == null ? Collections.emptyList() : currentOwner.typeParams,
                currentOwner == null ? Collections.emptyMap() : currentOwner.typeBounds).erase();
        return !(argTypes.size() == fixed + 1
                && isAssignable(arrType, argTypes.get(fixed).erase(), null));
    }

    private void annotateVarargs(Ast.Call call, int fixedParams) {
        call.varargsPack = lastVarargsPack;
        call.varargsElemType = lastVarargsElemType == null ? null : lastVarargsElemType.erase();
        call.varargsFixed = fixedParams;
    }

    private ZType typeCall(Ast.Call call, TypeEnv env, Ast.ClassDecl owner, boolean isStatic) {
        call.varargsPack = false;
        call.varargsElemType = null;
        if (call.callee instanceof Ast.Var
                && "count".equals(((Ast.Var) call.callee).name)) {
            // 内置 count(ClassName)：参数是类名标识符或全限定名，返回该类当前实例数。
            if (call.args.size() != 1) {
                throw typeError(call.token, "count 需要 1 个类名参数，如 count(Sensor)");
            }
            String className = qualifiedNameOf(call.args.get(0));
            if (className == null || resolve(className) == null) {
                throw typeError(call.token, "count 的类名未定义");
            }
            return ZType.INT;
        }
        String nativeName = qualifiedNameOf(call.callee);
        if (nativeName != null && natives != null && natives.find(nativeName) != null) {
            List<ZType> argTypes = new ArrayList<>();
            for (Ast.Expr a : call.args) argTypes.add(typeOf(a, env, owner, isStatic).erase());
            NativeRegistry.Entry entry = natives.find(nativeName);
            if (argTypes.size() != entry.paramTypes.size()) {
                throw typeError(call.token, "原生函数 " + nativeName + " 参数数量不匹配");
            }
            for (int i = 0; i < argTypes.size(); i++) {
                requireAssignable(entry.paramTypes.get(i), argTypes.get(i), call.token, "原生函数参数");
            }
            return entry.returnType;
        }
        List<ZType> argTypes = new ArrayList<>();
        for (Ast.Expr a : call.args) argTypes.add(typeOf(a, env, owner, isStatic));

        if (call.callee instanceof Ast.Var) {
            String name = ((Ast.Var) call.callee).name;
            if (name.equals("print")) {
                ZType arg = argTypes.size() == 1 ? unboxType(argTypes.get(0)) : null;
                if (arg == null || (!arg.isNumeric()
                        && !arg.equals(ZType.BOOLEAN)
                        && !arg.equals(ZType.CHAR)
                        && !arg.isString()
                        && !arg.equals(ZType.OBJECT))) {
                    throw typeError(call.token, "print 参数必须是八种基本类型、包装类或 String");
                }
                return ZType.VOID;
            }
            Ast.MethodDecl fn = functions.get(name);
            if (fn != null) {
                Map<String, ZType> inferred = inferMethodTypes(fn, argTypes, call.args,
                        call.typeArgs, call.token);
                if (inferred == null) {
                    throw typeError(call.token, "泛型函数 " + name + " 类型参数不满足上界");
                }
                lastGenericReturn = fn.typeParams.isEmpty() ? null
                        : Generics.substitute(fn.returnType, inferred);
                lastInferredTypes = inferred;
                lastVarargsPack = isVarargsPackCall(fn.params, argTypes, call.token);
                lastVarargsElemType = lastVarargsPack
                        ? fn.params.get(fn.params.size() - 1).type.elementType : null;
                noteThrows(fn.throwsTypes);
                annotateVarargs(call, fn.params.size() - 1);
                checkArgExprs(call.token, fn.params, call.args, env, owner, isStatic);
                return resolvedReturn(fn.returnType);
            }
            if (owner != null) {
                Ast.MethodDecl m = findMethodInClass(owner, name, argTypes, isStatic, call.token,
                        owner.typeParams, call.args, call.typeArgs);
                noteThrows(m.throwsTypes);
                annotateVarargs(call, m.params.size() - 1);
                checkArgExprs(call.token, m.params, call.args, env, owner, isStatic);
                return resolvedReturn(m.returnType);
            }
            String siOwner = staticImportOwner(name);
            if (siOwner != null) {
                Ast.ClassDecl cls = classes.get(siOwner);
                Ast.MethodDecl m = findMethodInClass(cls, name, argTypes, true, call.token,
                        cls.typeParams, call.args, call.typeArgs);
                call.staticImportOwner = siOwner;
                noteThrows(m.throwsTypes);
                annotateVarargs(call, m.params.size() - 1);
                checkArgExprs(call.token, m.params, call.args, env, owner, isStatic, cls);
                return resolvedReturn(substitute(m.returnType, cls, ZType.ref(cls.qualifiedName())));
            }
            throw typeError(call.token, "未定义函数或方法: " + name);
        }
        if (call.callee instanceof Ast.FieldAccess) {
            Ast.FieldAccess f = (Ast.FieldAccess) call.callee;
            if (f.object instanceof Ast.Super) {
                if (owner == null || owner.superClass == null || isStatic) {
                    throw typeError(f.token, "super 只能在有父类的实例方法中使用");
                }
                String full = resolve(owner.superClass);
                Ast.ClassDecl parent = full == null ? null : classes.get(full);
                if (parent == null) throw typeError(f.token, "父类未定义: " + owner.superClass);
                List<ZType> erased = new ArrayList<>();
                for (ZType t : argTypes) erased.add(t.erase());
                Ast.MethodDecl m = findInheritedMethod(parent, f.name, erased, false);
                if (m == null) {
                    throw typeError(f.token, "父类 " + parent.name + " 没有匹配的方法 " + f.name);
                }
                if (m.isPrivate) throw typeError(f.token, "不能访问父类私有方法 " + parent.name + "." + f.name);
                noteThrows(m.throwsTypes);
                lastVarargsPack = isVarargsPackCall(m.params, erased, call.token);
                lastVarargsElemType = lastVarargsPack ? m.params.get(m.params.size() - 1).type.elementType : null;
                annotateVarargs(call, m.params.size() - 1);
                checkArgExprs(call.token, m.params, call.args, env, owner, isStatic);
                return resolvedReturn(m.returnType);
            }
            Ast.ClassDecl ref = classRef(f.object, env);
            if (ref != null) {
                Ast.MethodDecl m = findMethodInClass(ref, f.name, argTypes, true, f.token,
                        ref.typeParams, call.args, call.typeArgs);
                if (m.isPrivate && owner != null && !sameNest(owner.qualifiedName(), ref.qualifiedName())) {
                    throw typeError(f.token, "不能访问私有方法 " + ref.name + "." + f.name);
                }
                noteThrows(m.throwsTypes);
                annotateVarargs(call, m.params.size() - 1);
                checkArgExprs(call.token, m.params, call.args, env, owner, isStatic, ref);
                return resolvedReturn(substitute(m.returnType, ref, ZType.ref(ref.qualifiedName())));
            }
            ZType objectType = typeOf(f.object, env, owner, isStatic);
            Ast.ClassDecl cls = classOf(objectType);
            if (cls == null) throw typeError(f.token, "未知类型: " + objectType);
            Ast.MethodDecl m = findMethodInClass(cls, f.name, argTypes, false, f.token,
                    cls.typeParams, call.args, call.typeArgs, objectType);
            if (m.isPrivate && owner != null && !sameNest(owner.qualifiedName(), cls.qualifiedName())) {
                throw typeError(f.token, "不能访问私有方法 " + cls.name + "." + f.name);
            }
            noteThrows(m.throwsTypes);
            annotateVarargs(call, m.params.size() - 1);
            checkArgExprs(call.token, m.params, call.args, env, owner, isStatic, cls);
            return resolvedReturn(substitute(m.returnType, cls, objectType));
        }
        throw typeError(call.token, "不可调用的表达式");
    }

    /** 把 a.b.C 形式的链式表达式还原为全名；非链式返回 null。 */
    public static String qualifiedNameOf(Ast.Expr expr) {
        if (expr instanceof Ast.Var) return ((Ast.Var) expr).name;
        if (expr instanceof Ast.FieldAccess) {
            Ast.FieldAccess f = (Ast.FieldAccess) expr;
            String prefix = qualifiedNameOf(f.object);
            return prefix == null ? null : prefix + "." + f.name;
        }
        return null;
    }

    /** 沿类继承链收集方法并按重载规则选出最佳匹配（子类优先）。 */
    private Ast.MethodDecl findMethodInClass(Ast.ClassDecl cls, String name,
                                             List<ZType> argTypes, boolean requireStatic,
                                             Token token, List<String> typeParams) {
        return findMethodInClass(cls, name, argTypes, requireStatic, token, typeParams, null, null, null);
    }

    private Ast.MethodDecl findMethodInClass(Ast.ClassDecl cls, String name,
                                             List<ZType> argTypes, boolean requireStatic,
                                             Token token, List<String> typeParams,
                                             List<Ast.Expr> callArgs, List<ZType> explicitTypeArgs) {
        return findMethodInClass(cls, name, argTypes, requireStatic, token, typeParams, callArgs, explicitTypeArgs, null);
    }

    private Ast.MethodDecl findMethodInClass(Ast.ClassDecl cls, String name,
                                             List<ZType> argTypes, boolean requireStatic,
                                             Token token, List<String> typeParams,
                                             List<Ast.Expr> callArgs, List<ZType> explicitTypeArgs,
                                             ZType receiver) {
        List<Ast.MethodDecl> all = new ArrayList<>();
        collectMethods(cls, all, new HashSet<String>());
        return findMethod(all, name, argTypes, requireStatic, token, typeParams, callArgs, explicitTypeArgs, receiver);
    }

    /** 沿父类链与接口链收集方法（子类优先，去重防菱形继承）。 */
    private void collectMethods(Ast.ClassDecl cls, List<Ast.MethodDecl> all, Set<String> visited) {
        if (cls == null || !visited.add(cls.qualifiedName())) return;
        all.addAll(cls.methods);
        if (cls.superClass != null) {
            String full = resolve(cls.superClass);
            if (full != null) collectMethods(classes.get(full), all, visited);
        }
        for (String iface : cls.interfaces) {
            String full = resolve(iface);
            if (full != null) collectMethods(classes.get(full), all, visited);
        }
    }

    /** 按方法名与实参类型选择重载；参数不匹配时给出明确诊断。 */
    private Ast.MethodDecl findMethod(List<Ast.MethodDecl> methods, String name,
                                      List<ZType> argTypes, boolean requireStatic, Token token,
                                      List<String> typeParams) {
        return findMethod(methods, name, argTypes, requireStatic, token, typeParams, null, null);
    }

    private ZType resolvedReturn(ZType fallback) {
        return lastGenericReturn != null ? lastGenericReturn : fallback;
    }

    private Ast.MethodDecl findMethod(List<Ast.MethodDecl> methods, String name,
                                      List<ZType> argTypes, boolean requireStatic, Token token,
                                      List<String> typeParams, List<Ast.Expr> callArgs,
                                      List<ZType> explicitTypeArgs) {
        return findMethod(methods, name, argTypes, requireStatic, token, typeParams, callArgs,
                explicitTypeArgs, null);
    }

    private Ast.MethodDecl findMethod(List<Ast.MethodDecl> methods, String name,
                                      List<ZType> argTypes, boolean requireStatic, Token token,
                                      List<String> typeParams, List<Ast.Expr> callArgs,
                                      List<ZType> explicitTypeArgs, ZType receiver) {
        lastGenericReturn = null;
        lastInferredTypes = Collections.emptyMap();
        lastReceiverSubst = Collections.emptyMap();
        lastVarargsPack = false;
        lastVarargsElemType = null;
        Map<String, ZType> receiverSubst = new java.util.LinkedHashMap<>();
        if (receiver != null && !receiver.typeArgs.isEmpty()) {
            Ast.ClassDecl rc = classOf(receiver);
            if (rc != null) {
                List<String> tps = rc.typeParams;
                for (int i = 0; i < tps.size() && i < receiver.typeArgs.size(); i++) {
                    receiverSubst.put(tps.get(i), receiver.typeArgs.get(i));
                }
            }
        }
        List<Ast.MethodDecl> candidates = new ArrayList<>();
        Ast.MethodDecl best = null;
        ZType bestReturn = null;
        Map<String, ZType> bestInferred = Collections.emptyMap();
        Map<String, ZType> bestReceiverSubst = receiverSubst;
        boolean bestVarargsPack = false;
        ZType bestVarargsElemType = null;
        for (Ast.MethodDecl m : methods) {
            if (!m.name.equals(name)) continue;
            if (requireStatic && !m.isStatic) continue;
            boolean isVarargs = !m.params.isEmpty() && m.params.get(m.params.size() - 1).isVarargs;
            int fixed = m.params.size() - (isVarargs ? 1 : 0);
            if (argTypes.size() < fixed || (!isVarargs && argTypes.size() != m.params.size())) continue;
            if (explicitTypeArgs != null && !explicitTypeArgs.isEmpty()
                    && m.typeParams.size() != explicitTypeArgs.size()) continue;
            Map<String, ZType> inferred = inferMethodTypes(m, argTypes, callArgs, explicitTypeArgs, token);
            if (inferred == null) continue;
            boolean directArray = false;
            if (isVarargs) {
                ZType arrType = Generics.erase(Generics.substitute(
                        Generics.substitute(m.params.get(fixed).type, receiverSubst), inferred), typeParams).erase();
                directArray = argTypes.size() == fixed + 1
                        && isAssignable(arrType, argTypes.get(fixed).erase(), null);
            }
            boolean match = true;
            for (int i = 0; i < argTypes.size(); i++) {
                ZType paramType = (isVarargs && i >= fixed && !directArray)
                        ? m.params.get(fixed).type.elementType
                        : m.params.get(Math.min(i, fixed)).type;
                if (paramType == null) { match = false; break; }
                ZType substituted = Generics.substitute(paramType, receiverSubst);
                ZType expected = Generics.substitute(
                        Generics.erase(substituted, typeParams), inferred).erase();
                if (callArgs != null && callArgs.get(i) instanceof Ast.Lambda) {
                    if (!isLambdaCompatible(expected, (Ast.Lambda) callArgs.get(i))) {
                        match = false;
                        break;
                    }
                } else if (!isAssignable(expected, argTypes.get(i).erase(), null)) {
                    match = false;
                    break;
                }
            }
            if (!match) continue;
            candidates.add(m);
            ZType returnType = Generics.substitute(
                    Generics.substitute(m.returnType, receiverSubst), inferred);
            if (best == null || rank(m.params) < rank(best.params)) {
                best = m;
                bestReturn = returnType;
                bestInferred = inferred;
                bestReceiverSubst = receiverSubst;
                bestVarargsPack = isVarargs && !directArray;
                bestVarargsElemType = isVarargs ? m.params.get(fixed).type.elementType : null;
            }
        }
        if (best == null) {
            throw typeError(token, "没有匹配的方法 " + name + "(" + joinTypes(argTypes) + ")");
        }
        if (!best.typeParams.isEmpty()) {
            lastGenericReturn = bestReturn;
            lastInferredTypes = bestInferred;
        }
        lastReceiverSubst = bestReceiverSubst;
        lastVarargsPack = bestVarargsPack;
        lastVarargsElemType = bestVarargsElemType;
        return best;
    }

    /** 显式类型实参优先，否则从实参推导方法类型变量，并校验其上界。 */
    private Map<String, ZType> inferMethodTypes(Ast.MethodDecl m, List<ZType> argTypes,
                                                List<Ast.Expr> callArgs, List<ZType> explicit,
                                                Token token) {
        Map<String, ZType> inferred = new java.util.LinkedHashMap<>();
        if (m.typeParams.isEmpty()) return inferred;
        if (explicit != null && !explicit.isEmpty()) {
            for (int i = 0; i < m.typeParams.size(); i++) {
                inferred.put(m.typeParams.get(i), resolveTypeName(explicit.get(i)));
            }
        } else {
            for (int i = 0; i < argTypes.size(); i++) {
                ZType actual = argTypes.get(i);
                if (actual == null || ZType.OBJECT.equals(actual)
                        || (callArgs != null && callArgs.get(i) instanceof Ast.Lambda)) continue;
                collectTypeVars(m.params.get(i).type, m.typeParams, actual, inferred);
            }
        }
        for (String tp : m.typeParams) {
            ZType bound = m.typeBounds.get(tp);
            ZType actual = inferred.get(tp);
            if (actual == null) actual = bound == null ? ZType.OBJECT : bound;
            if (bound != null) {
                ZType expected = Generics.erase(bound, currentOwner == null
                        ? Collections.emptyList() : currentOwner.typeParams);
                if (!isAssignable(expected, actual, null)) return null;
            }
            inferred.put(tp, actual);
        }
        return inferred;
    }

    private ZType resolveTypeName(ZType type) {
        if (type == null) return type;
        if (type.isArray()) return ZType.array(resolveTypeName(type.elementType));
        if (type.kind == ZType.Kind.REF && type.className != null) {
            String full = resolve(type.className);
            if (full == null) throw typeError(null, "未知类型: " + type.className);
            List<ZType> args = new ArrayList<>();
            for (ZType arg : type.typeArgs) args.add(resolveTypeName(arg));
            return ZType.generic(full, args);
        }
        return type;
    }

    private static void collectTypeVars(ZType pattern, List<String> vars, ZType actual,
                                        Map<String, ZType> out) {
        if (pattern == null || actual == null) return;
        if (pattern.isArray()) {
            if (actual.isArray()) collectTypeVars(pattern.elementType, vars, actual.elementType, out);
            return;
        }
        if (pattern.kind == ZType.Kind.REF) {
            if (pattern.className != null && vars.contains(pattern.className)) {
                out.putIfAbsent(pattern.className, actual);
                return;
            }
            if (!pattern.typeArgs.isEmpty() && actual.kind == ZType.Kind.REF
                    && actual.typeArgs.size() == pattern.typeArgs.size()) {
                for (int i = 0; i < pattern.typeArgs.size(); i++) {
                    collectTypeVars(pattern.typeArgs.get(i), vars, actual.typeArgs.get(i), out);
                }
            }
        }
    }

    private static int rank(List<Ast.Param> params) {
        int sum = 0;
        for (Ast.Param p : params) sum += Math.max(0, p.type.rank());
        return sum;
    }

    private static String joinTypes(List<ZType> types) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < types.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(types.get(i));
        }
        return sb.toString();
    }

    private void checkArgs(Token token, List<Ast.Param> params, List<Ast.Expr> args,
                           TypeEnv env, Ast.ClassDecl owner, boolean isStatic, List<String> typeParams) {
        if (params.size() != args.size()) throw typeError(token, "参数数量不匹配");
        for (int i = 0; i < params.size(); i++) {
            ZType actual = typeOf(args.get(i), env, owner, isStatic);
            requireAssignable(Generics.erase(params.get(i).type, typeParams), actual,
                    token, "参数 " + params.get(i).name, args.get(i));
        }
    }

    private void checkArgTypes(Token token, List<Ast.Param> params, List<ZType> args) {
        if (params.size() != args.size()) throw typeError(token, "参数数量不匹配");
        for (int i = 0; i < params.size(); i++) {
            requireAssignable(params.get(i).type, args.get(i), token, "参数 " + params.get(i).name);
        }
    }

    /** 方法调用实参校验：Lambda 实参在此完成目标函数式接口推断与闭包签名绑定。 */
    private void checkArgExprs(Token token, List<Ast.Param> params, List<Ast.Expr> args,
                               TypeEnv env, Ast.ClassDecl owner, boolean isStatic) {
        checkArgExprs(token, params, args, env, owner, isStatic, owner);
    }

    private void checkArgExprs(Token token, List<Ast.Param> params, List<Ast.Expr> args,
                               TypeEnv env, Ast.ClassDecl owner, boolean isStatic,
                               Ast.ClassDecl declaring) {
        boolean isVarargs = !params.isEmpty() && params.get(params.size() - 1).isVarargs;
        int fixed = params.size() - (isVarargs ? 1 : 0);
        if (args.size() < fixed || (!isVarargs && args.size() != params.size())) {
            throw typeError(token, "参数数量不匹配");
        }
        for (int i = 0; i < args.size(); i++) {
            Ast.Expr arg = args.get(i);
            Ast.Param p = params.get(Math.min(i, fixed));
            ZType actual = typeOf(arg, env, owner, isStatic);
            ZType substituted = Generics.substitute(p.type, lastReceiverSubst);
            ZType declared = Generics.erase(substituted,
                    declaring == null ? Collections.emptyList() : declaring.typeParams,
                    declaring == null ? Collections.emptyMap() : declaring.typeBounds);
            ZType expected = Generics.substitute(declared, lastInferredTypes);
            if (isVarargs && i >= fixed
                    && !(args.size() == fixed + 1 && isAssignable(expected, actual.erase(), null))) {
                expected = expected.elementType;
            }
            requireAssignable(expected, actual, token, "参数 " + p.name, arg);
        }
    }

    private static ZType promote(ZType a, ZType b) {
        return a.rank() >= b.rank() ? a : b;
    }

    private boolean compatibleForEquality(ZType a, ZType b) {
        if (a.isNumeric() && b.isNumeric()) return true;
        if (a.isReference() && b.isReference()) {
            if (a.isArray() && b.isArray()) return true;
            if (a.className == null || b.className == null) return true;
            return a.className.equals(b.className) || isSubtype(a.className, b.className)
                    || isSubtype(b.className, a.className);
        }
        if (a.kind == ZType.Kind.REF && a.className == null && b.isNumeric()) return true;
        if (b.kind == ZType.Kind.REF && b.className == null && a.isNumeric()) return true;
        return isBoxingCompatible(a, b) || a.equals(b);
    }

    /** 目标类型是否为源类型的同类型、接口或父类。 */
    private boolean isSubtype(String targetRaw, String sourceRaw) {
        String target = resolve(targetRaw);
        String source = resolve(sourceRaw);
        if (target == null || source == null) return false;
        if (target.equals(source)) return true;
        return TypeHierarchy.collect(parentMap, source).contains(target);
    }

    private boolean isAssignable(ZType target, ZType source, Ast.Expr expr) {
        if (expr instanceof Ast.Literal && ((Ast.Literal) expr).value == null && target.isReference()) return true;
        if (source == ZType.NULL && target.isReference()) return true;
        if (target.equals(source)) return true;
        if (target.isNumeric() && source.isNumeric() && target.rank() >= source.rank()) return true;
        if (target.isReference() && source.kind == ZType.Kind.REF && target.className == null) return true;
        if (target.kind == ZType.Kind.REF && target.className == null && source.kind != ZType.Kind.REF) return true;
        if (target.kind == ZType.Kind.REF && source.kind == ZType.Kind.REF
                && isSubtype(target.className, source.className)) return true;
        // 泛型/通配符兼容：raw 与具体参数、协变/逆变通配符。
        if (target.kind == ZType.Kind.REF && source.kind == ZType.Kind.REF
                && target.className != null && target.className.equals(source.className)) {
            return typeArgsAssignable(target.typeArgs, source.typeArgs);
        }
        if (expr instanceof Ast.Literal && source.equals(ZType.INT)) {
            int v = (Integer) ((Ast.Literal) expr).value;
            if (target.equals(ZType.BYTE)) return v >= Byte.MIN_VALUE && v <= Byte.MAX_VALUE;
            if (target.equals(ZType.SHORT)) return v >= Short.MIN_VALUE && v <= Short.MAX_VALUE;
            if (target.equals(ZType.CHAR)) return v >= Character.MIN_VALUE && v <= Character.MAX_VALUE;
        }
        return isBoxingCompatible(target, source);
    }

    /**
     * 判定两组类型实参的赋值兼容（同名的引用类型之间）：
     * 位置逐对比较；目标位置为通配符时按其上/下界约束 source；否则要求两者可互转。
     */
    private boolean typeArgsAssignable(List<ZType> targetArgs, List<ZType> sourceArgs) {
        if (targetArgs.isEmpty()) return true; // raw 目标接受一切
        if (sourceArgs.isEmpty()) return true; // raw 源可赋给任意参数化目标（未检查警告）
        if (targetArgs.size() != sourceArgs.size()) return false;
        for (int i = 0; i < targetArgs.size(); i++) {
            ZType t = targetArgs.get(i);
            ZType s = sourceArgs.get(i);
            if (t.kind == ZType.Kind.WILDCARD) {
                if (t.wildLower != null) {
                    // ? super X：要求 X 是 s 的父类（即 s 可赋给 X）
                    if (!isAssignable(t.wildLower, s, null)) return false;
                } else if (t.wildUpper != null) {
                    if (!isAssignable(t.wildUpper, s, null)) return false;
                }
                // 无界 ? 接受一切
                continue;
            }
            if (s.kind == ZType.Kind.WILDCARD) {
                // 源是通配符：用其上界（或 Object）判断可赋性
                ZType sUpper = s.wildUpper != null ? s.wildUpper
                        : (s.wildLower != null ? s.wildLower : ZType.OBJECT);
                if (!isAssignable(t, sUpper, null)) return false;
                continue;
            }
            if (!t.equals(s)) return false;
        }
        return true;
    }

    private ZType unboxType(ZType type) {
        if (type != null && type.kind == ZType.Kind.REF && type.typeArgs.isEmpty()) {
            ZType primitive = primitiveOfWrapper(type.className);
            return primitive == null ? type : primitive;
        }
        return type;
    }

    private ZType primitiveOfWrapper(String className) {
        if (className == null) return null;
        String full = resolve(className);
        ZType p = Values.primitiveOfWrapper(full == null ? className : full);
        return p == null ? Values.primitiveOfWrapper(className) : p;
    }

    /** 8 个包装类与基本类型之间的自动装箱/拆箱兼容。 */
    /** multi-catch 变量类型：各捕获类型的最近公共父类。 */
    private ZType commonCatchType(List<ZType> types) {
        if (types == null || types.isEmpty()) return ZType.OBJECT;
        if (types.size() == 1) return types.get(0);
        List<String> common = null;
        for (ZType t : types) {
            String full = resolve(t.className);
            if (full == null) return ZType.OBJECT;
            List<String> chain = new ArrayList<>();
            chain.add(full);
            chain.addAll(TypeHierarchy.collect(parentMap, full));
            if (common == null) common = chain;
            else common.retainAll(chain);
        }
        return common == null || common.isEmpty() ? ZType.OBJECT : ZType.ref(common.get(0));
    }

    private boolean isBoxingCompatible(ZType target, ZType source) {
        ZType tp = target.kind == ZType.Kind.REF && target.typeArgs.isEmpty()
                ? primitiveOfWrapper(target.className) : null;
        ZType sp = source.kind == ZType.Kind.REF && source.typeArgs.isEmpty()
                ? primitiveOfWrapper(source.className) : null;
        if (tp != null && sp != null) return (tp.isNumeric() && sp.isNumeric()) || tp.equals(sp);
        if (tp != null && !source.isReference()) return (tp.isNumeric() && source.isNumeric()) || tp.equals(source);
        if (sp != null && !target.isReference()) return (sp.isNumeric() && target.isNumeric()) || sp.equals(target);
        return false;
    }

    /** 函数式接口的 SAM 及其声明类的类型实参替换（沿继承链传播）。 */
    private static final class FunctionalSam {
        final Ast.MethodDecl method;
        final Ast.ClassDecl owner;
        final Map<String, ZType> ownerSubst;

        FunctionalSam(Ast.MethodDecl method, Ast.ClassDecl owner, Map<String, ZType> ownerSubst) {
            this.method = method;
            this.owner = owner;
            this.ownerSubst = ownerSubst;
        }
    }

    /** 函数式接口判定：继承闭包内恰有一个非静态、非默认抽象方法，并解析其类型实参替换。 */
    private FunctionalSam functionalMethod(ZType target) {
        if (target.kind != ZType.Kind.REF || target.className == null) return null;
        String fullName = resolve(target.className);
        Ast.ClassDecl cls = fullName == null ? null : classes.get(fullName);
        if (cls == null || !cls.isInterface) return null;
        List<FunctionalSam> found = new ArrayList<>();
        Set<String> seenClasses = new HashSet<>();
        Set<String> seenSignatures = new HashSet<>();
        java.util.ArrayDeque<java.util.Map.Entry<String, Map<String, ZType>>> queue = new java.util.ArrayDeque<>();
        Map<String, ZType> rootSubst = new java.util.LinkedHashMap<>();
        for (int i = 0; i < cls.typeParams.size() && i < target.typeArgs.size(); i++) {
            rootSubst.put(cls.typeParams.get(i), target.typeArgs.get(i));
        }
        queue.add(new java.util.AbstractMap.SimpleEntry<>(fullName, rootSubst));
        while (!queue.isEmpty()) {
            java.util.Map.Entry<String, Map<String, ZType>> item = queue.poll();
            String full = item.getKey();
            Map<String, ZType> subst = item.getValue();
            if (!seenClasses.add(full)) continue;
            Ast.ClassDecl c = classes.get(full);
            if (c == null) continue;
            if (c.isInterface) {
                for (int idx = 0; idx < c.interfaces.size(); idx++) {
                    String rawParent = c.interfaces.get(idx);
                    String fullParent = resolve(rawParent);
                    if (fullParent == null) fullParent = rawParent;
                    Ast.ClassDecl parentDecl = classes.get(fullParent);
                    List<ZType> parentArgs = idx < c.interfaceTypeArgs.size()
                            ? c.interfaceTypeArgs.get(idx) : java.util.Collections.emptyList();
                    Map<String, ZType> next = new java.util.LinkedHashMap<>();
                    if (parentDecl != null) {
                        for (int i = 0; i < parentDecl.typeParams.size(); i++) {
                            ZType arg = i < parentArgs.size() ? parentArgs.get(i) : ZType.OBJECT;
                            next.put(parentDecl.typeParams.get(i), Generics.substitute(arg, subst));
                        }
                    }
                    queue.add(new java.util.AbstractMap.SimpleEntry<>(fullParent, next));
                }
            }
            for (Ast.MethodDecl m : c.methods) {
                if (m.isStatic || m.isExtern || m.isDefault || m.body != null || "<clinit>".equals(m.name)) continue;
                StringBuilder key = new StringBuilder(m.name).append('(');
                for (Ast.Param p : m.params) key.append(Generics.substitute(p.type, subst).erase().descriptor()).append(',');
                if (seenSignatures.add(key.toString())) found.add(new FunctionalSam(m, c, subst));
            }
        }
        return found.size() == 1 ? found.get(0) : null;
    }

    private boolean isLambdaCompatible(ZType target, Ast.Lambda lambda) {
        FunctionalSam sam = functionalMethod(target);
        return sam != null && sam.method.params.size() == lambda.params.size();
    }

    private void resolveLambda(Ast.Lambda lambda, ZType target, Token token, String context) {
        FunctionalSam found = functionalMethod(target);
        if (found == null) throw typeError(token, context + " 需要函数式接口，实际为 " + target);
        Ast.MethodDecl sam = found.method;
        if (lambda.params.size() != sam.params.size()) {
            throw typeError(token, "Lambda 参数数量不匹配: 期望 " + sam.params.size()
                    + "，实际 " + lambda.params.size());
        }
        // 收集函数式接口继承链与方法级类型变量，并应用沿继承链传播的类型实参替换。
        Ast.ClassDecl iface = classes.get(resolve(target.className));
        List<String> samTypeParams = new java.util.ArrayList<>();
        Map<String, ZType> samTypeBounds = new java.util.LinkedHashMap<>();
        Map<String, ZType> targetSubst = new java.util.LinkedHashMap<>(found.ownerSubst);
        if (iface != null) {
            samTypeParams.addAll(iface.typeParams);
            samTypeBounds.putAll(iface.typeBounds);
        }
        if (found.owner != null) {
            for (String tp : found.owner.typeParams) if (!samTypeParams.contains(tp)) samTypeParams.add(tp);
            samTypeBounds.putAll(found.owner.typeBounds);
        }
        samTypeParams.addAll(sam.typeParams);
        samTypeBounds.putAll(sam.typeBounds);
        List<ZType> samParams = new ArrayList<>();
        TypeEnv bodyEnv = new TypeEnv(currentEnv);
        for (int i = 0; i < sam.params.size(); i++) {
            ZType expected = Generics.erase(
                    Generics.substitute(sam.params.get(i).type, targetSubst),
                    samTypeParams, samTypeBounds);
            samParams.add(expected);
            ZType declared = genericsErase(lambda.params.get(i).type, null);
            ZType paramType = ZType.OBJECT.equals(declared) ? expected : declared;
            bodyEnv.define(lambda.params.get(i).name, paramType, false);
        }
        ZType samReturn = Generics.erase(
                Generics.substitute(sam.returnType, targetSubst),
                samTypeParams, samTypeBounds);
        lambda.interfaceName = target.className;
        lambda.samName = sam.name;
        lambda.samParamTypes = samParams;
        lambda.returnType = samReturn;
        if (lambda.body != null) {
            ZType actual = typeOf(lambda.body, bodyEnv, currentOwner, currentStatic);
            requireAssignable(samReturn, actual, lambda.token, "Lambda 返回值", lambda.body);
        } else {
            exec(lambda.block, bodyEnv, currentOwner, currentStatic, samReturn);
        }
    }

    private ZType genericsErase(ZType type, List<String> typeParams) {
        return Generics.erase(type, typeParams == null ? Collections.emptyList() : typeParams);
    }

    /** this 的类型：泛型类带其类型变量（ArrayDeque<T>），非泛型类为裸引用。 */
    private static ZType thisType(Ast.ClassDecl owner) {
        if (owner == null || owner.typeParams.isEmpty()) {
            return ZType.ref(owner == null ? null : owner.qualifiedName());
        }
        List<ZType> args = new ArrayList<>();
        for (String tp : owner.typeParams) args.add(ZType.ref(tp));
        return ZType.generic(owner.qualifiedName(), args);
    }

    /** 擦除当前类的方法级/类级类型变量（如局部变量 T x、V old 声明）。 */
    private ZType eraseOwnTypeVars(ZType type, Ast.ClassDecl owner) {
        if (owner == null) return type;
        return Generics.erase(type, owner.typeParams, owner.typeBounds);
    }

    private void requireAssignable(ZType target, ZType source, Token token, String context) {
        requireAssignable(target, source, token, context, null);
    }

    /** null 字面量可赋值给任意引用类型；其余按赋值兼容规则检查。 */
    private void requireAssignable(ZType target, ZType source, Token token, String context, Ast.Expr expr) {
        if (expr instanceof Ast.Lambda) {
            resolveLambda((Ast.Lambda) expr, target, token, context);
            return;
        }
        if (expr instanceof Ast.Literal && ((Ast.Literal) expr).value == null && target.isReference()) return;
        if (source == ZType.NULL && target.isReference()) return;
        if (target.equals(source)) return;
        if (target.isNumeric() && source.isNumeric() && target.rank() >= source.rank()) return;
        if (target.isReference() && source.kind == ZType.Kind.REF && target.className == null) return;
        if (target.kind == ZType.Kind.REF && target.className == null && source.kind != ZType.Kind.REF) return;
        if (target.kind == ZType.Kind.REF && source.kind == ZType.Kind.REF
                && isSubtype(target.className, source.className)) return;
        if (target.isNumeric() && source.kind == ZType.Kind.REF && target.className == null && source.className == null) return;
        if (expr instanceof Ast.Literal && source.equals(ZType.INT)) {
            int v = (Integer) ((Ast.Literal) expr).value;
            if (target.equals(ZType.BYTE) && v >= Byte.MIN_VALUE && v <= Byte.MAX_VALUE) return;
            if (target.equals(ZType.SHORT) && v >= Short.MIN_VALUE && v <= Short.MAX_VALUE) return;
            if (target.equals(ZType.CHAR) && v >= Character.MIN_VALUE && v <= Character.MAX_VALUE) return;
        }
        if (isBoxingCompatible(target, source)) return;
        throw typeError(token, context + " 类型不匹配: 期望 " + target + "，实际 " + source);
    }

    private static void requireBoolean(ZType type, Token token) {
        if (!type.equals(ZType.BOOLEAN)) throw typeError(token, "需要 boolean，实际为 " + type);
    }

    private static ZType requireNumeric(ZType type, Token token) {
        if (!type.isNumeric()) throw typeError(token, "需要数值类型，实际为 " + type);
        return type;
    }

    private Ast.MethodDecl findAnyMethod(String clsFull, String name, int arity) {
        if (clsFull == null) return null;
        List<String> chain = new ArrayList<>();
        chain.add(clsFull);
        chain.addAll(TypeHierarchy.collect(parentMap, clsFull));
        for (String cur : chain) {
            Ast.ClassDecl cls = classes.get(cur);
            if (cls == null) continue;
            for (Ast.MethodDecl m : cls.methods) {
                if (m.name.equals(name) && m.params.size() == arity) return m;
            }
        }
        return null;
    }

    private static Ast.ThisCall firstThisCall(Ast.ConstructorDecl ctor) {
        if (ctor == null || ctor.body == null || ctor.body.statements.isEmpty()) return null;
        Ast.Stmt first = ctor.body.statements.get(0);
        return first instanceof Ast.ThisCall ? (Ast.ThisCall) first : null;
    }

    private Ast.ConstructorDecl findConstructor(Ast.ClassDecl cls, List<ZType> argTypes) {
        for (Ast.ConstructorDecl ctor : cls.constructors) {
            if (ctor.params.size() != argTypes.size()) continue;
            boolean match = true;
            for (int i = 0; i < argTypes.size(); i++) {
                ZType param = Generics.erase(ctor.params.get(i).type, cls.typeParams, cls.typeBounds).erase();
                if (!isAssignable(param, argTypes.get(i).erase(), null)) {
                    match = false;
                    break;
                }
            }
            if (match) return ctor;
        }
        return null;
    }

    /**
     * diamond 推断：从构造器形参中的类型变量，结合实参类型，反推出类的类型实参。
     * 返回与 typeParams 等长的列表；无法唯一确定时返回 null（回退 Object）。
     */
    private List<ZType> inferFromConstructorArgs(Ast.ClassDecl cls, List<ZType> argTypes) {
        if (cls.typeParams.isEmpty()) return null;
        List<ZType> result = new ArrayList<>();
        for (int i = 0; i < cls.typeParams.size(); i++) result.add(null);
        for (Ast.ConstructorDecl ctor : cls.constructors) {
            if (ctor.params.size() != argTypes.size()) continue;
            boolean matched = true;
            for (int i = 0; i < argTypes.size(); i++) {
                ZType p = ctor.params.get(i).type;
                if (p.kind == ZType.Kind.REF && p.className != null && cls.typeParams.contains(p.className)) {
                    int idx = cls.typeParams.indexOf(p.className);
                    ZType arg = argTypes.get(i).erase();
                    if (result.get(idx) == null) result.set(idx, arg);
                    else if (!result.get(idx).equals(arg)) { matched = false; break; }
                }
            }
            if (matched && !result.contains(null)) return result;
        }
        return result.contains(null) ? null : result;
    }

    private void collectInterfaceAbstracts(String full, Set<String> out) {
        if (full == null) return;
        Ast.ClassDecl iface = classes.get(full);
        if (iface == null) return;
        for (Ast.MethodDecl m : iface.methods) {
            if (m.isStatic || m.isDefault || m.body != null) continue;
            out.add(erasedSignature(m, iface.typeParams));
        }
        for (String parent : iface.interfaces) collectInterfaceAbstracts(resolve(parent), out);
    }

    private static String signature(Ast.MethodDecl m) {
        StringBuilder sb = new StringBuilder(m.name).append('(');
        for (int i = 0; i < m.params.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(m.params.get(i).type.descriptor());
        }
        return sb.append(')').toString();
    }

    /** 擦除型变量后的方法签名：用于接口实现/抽象方法契约匹配（不同类的同名型变量视为等价）。 */
    private static String erasedSignature(Ast.MethodDecl m, List<String> typeParams) {
        StringBuilder sb = new StringBuilder(m.name).append('(');
        for (int i = 0; i < m.params.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(Generics.erase(m.params.get(i).type, typeParams).descriptor());
        }
        return sb.append(')').toString();
    }

    private static IllegalArgumentException typeError(Token token, String message) {
        String prefix = token == null ? "TYPE" : "TYPE " + token.line + ":" + token.column;
        return new IllegalArgumentException(prefix + " " + message);
    }

    private static final class TypeEnv {
        private final Map<String, ZType> types = new HashMap<>();
        private final Set<String> finals = new HashSet<>();
        private final TypeEnv parent;

        TypeEnv(TypeEnv parent) { this.parent = parent; }

        void define(String name, ZType type) { define(name, type, false); }

        void define(String name, ZType type, boolean isFinal) {
            types.put(name, type);
            if (isFinal) finals.add(name);
        }

        ZType get(String name) {
            if (types.containsKey(name)) return types.get(name);
            return parent == null ? null : parent.get(name);
        }

        boolean isFinal(String name) {
            if (finals.contains(name)) return true;
            return parent != null && parent.isFinal(name);
        }
    }

    /**
     * 交互式会话的增量类型检查器：跨语句保留类表、函数表与全局变量符号表。
     * 语句先以试检作用域检查，执行成功后由 {@link #commitStatements} 纳入全局符号表。
     */
    public static final class Session {
        private final Sema sema;
        private final TypeEnv globalEnv = new TypeEnv(null);

        public Session(List<Ast.ClassDecl> externalClasses, NativeRegistry natives) {
            sema = new Sema(new Ast.Program("", Collections.emptyList(),
                    Collections.emptyList(), Collections.emptyList(), Collections.emptyList()),
                    externalClasses, natives);
            sema.sessionMode = true;
            sema.registerClass(builtinStringClass());
            for (Ast.ClassDecl builtin : builtinClasses()) sema.registerClass(builtin);
            for (Ast.ClassDecl builtin : builtinAnnotations()) sema.registerClass(builtin);
            sema.canonicalizeParents();
        }

        /** 增量注册并检查类/函数声明；失败时回滚符号表。 */
        public void checkDeclarations(Ast.Program decl) {
            Map<String, Ast.ClassDecl> classesCopy = new HashMap<>(sema.classes);
            Map<String, List<String>> parentsCopy = new HashMap<>(sema.parentMap);
            Map<String, List<String>> shortsCopy = new HashMap<>();
            for (Map.Entry<String, List<String>> e : sema.shortNames.entrySet()) {
                shortsCopy.put(e.getKey(), new ArrayList<>(e.getValue()));
            }
            Map<String, Ast.MethodDecl> funcsCopy = new HashMap<>(sema.functions);
            try {
                for (Ast.ClassDecl c : decl.classes) {
                    if ("String".equals(c.qualifiedName()) || sema.classes.containsKey(c.qualifiedName())) {
                        throw typeError(null, "内置类 " + c.qualifiedName() + " 不可重定义");
                    }
                    sema.registerClass(c);
                }
                Desugar.after(decl, sema.classes, sema::resolve);
                for (Ast.ClassDecl c : decl.classes) sema.parentMap.put(c.qualifiedName(), c.directParents());
                sema.canonicalizeParents();
                for (Ast.MethodDecl f : decl.functions) {
                    if (sema.functions.put(f.name, f) != null) throw typeError(f.token, "函数重复定义: " + f.name);
                }
                for (Ast.ExternDecl e : decl.externs) sema.checkExtern(e);
                for (Ast.ClassDecl c : decl.classes) sema.checkClass(c);
                for (Ast.MethodDecl f : decl.functions) sema.checkMethod(f, null, true);
            } catch (RuntimeException e) {
                sema.classes.clear(); sema.classes.putAll(classesCopy);
                sema.parentMap.clear(); sema.parentMap.putAll(parentsCopy);
                sema.shortNames.clear(); sema.shortNames.putAll(shortsCopy);
                sema.functions.clear(); sema.functions.putAll(funcsCopy);
                throw e;
            }
        }

        /** 用最新类定义替换动态类（如 SQL Catalog 变更），保留全局变量与函数。 */
        public void replaceClasses(List<Ast.ClassDecl> replacements) {
            Map<String, Ast.ClassDecl> classesCopy = new HashMap<>(sema.classes);
            Map<String, List<String>> parentsCopy = new HashMap<>(sema.parentMap);
            Map<String, List<String>> shortsCopy = new HashMap<>();
            for (Map.Entry<String, List<String>> e : sema.shortNames.entrySet()) {
                shortsCopy.put(e.getKey(), new ArrayList<>(e.getValue()));
            }
            try {
                for (Ast.ClassDecl c : replacements) {
                    String full = c.qualifiedName();
                    Ast.ClassDecl old = sema.classes.remove(full);
                    sema.parentMap.remove(full);
                    if (old != null) {
                        String shortName = full.contains(".") ? full.substring(full.lastIndexOf('.') + 1) : full;
                        List<String> list = sema.shortNames.get(shortName);
                        if (list != null) {
                            list.remove(full);
                            if (list.isEmpty()) sema.shortNames.remove(shortName);
                        }
                    }
                    sema.registerClass(c);
                }
                for (Ast.ClassDecl c : replacements) sema.parentMap.put(c.qualifiedName(), c.directParents());
                sema.canonicalizeParents();
                for (Ast.ClassDecl c : replacements) sema.checkClass(c);
            } catch (RuntimeException e) {
                sema.classes.clear(); sema.classes.putAll(classesCopy);
                sema.parentMap.clear(); sema.parentMap.putAll(parentsCopy);
                sema.shortNames.clear(); sema.shortNames.putAll(shortsCopy);
                throw e;
            }
        }

        /** 删除动态类及其父类/短名索引。 */
        public void removeClass(String qualifiedName) {
            sema.classes.remove(qualifiedName);
            sema.parentMap.remove(qualifiedName);
            String shortName = qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
            List<String> shorts = sema.shortNames.get(shortName);
            if (shorts != null) {
                shorts.remove(qualifiedName);
                if (shorts.isEmpty()) sema.shortNames.remove(shortName);
            }
        }

        /** 为宿主绑定的对象声明会话全局变量类型。 */
        public void defineGlobal(String name, ZType type) {
            globalEnv.define(name, type);
        }

        /** 当前会话全局变量的类型快照，供宿主展示运行态环境。 */
        public Map<String, String> globalVariableTypes() {
            Map<String, String> snapshot = new TreeMap<>();
            for (Map.Entry<String, ZType> e : globalEnv.types.entrySet()) {
                snapshot.put(e.getKey(), String.valueOf(e.getValue()));
            }
            return snapshot;
        }

        /** 试检语句，不改变全局符号表。 */
        public void checkStatements(List<Ast.Stmt> stmts) {
            runStatements(stmts, new TypeEnv(globalEnv));
        }

        /** 运行时成功后把本次语句声明的变量纳入全局符号表。 */
        public void commitStatements(List<Ast.Stmt> stmts) {
            runStatements(stmts, globalEnv);
        }

        private void runStatements(List<Ast.Stmt> stmts, TypeEnv env) {
            sema.currentEnv = env;
            sema.currentOwner = null;
            sema.currentStatic = true;
            sema.currentTypeBounds = Collections.emptyMap();
            sema.pushThrows();
            try {
                for (Ast.Stmt s : stmts) sema.exec(s, env, null, true, ZType.VOID);
                sema.verifyCheckedThrows(null, null);
            } catch (RuntimeException e) {
                if (!sema.thrownFrames.isEmpty()) sema.popThrows();
                throw e;
            }
        }
    }
}
