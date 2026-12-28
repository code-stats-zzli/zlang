package z.lang;

import z.lang.ast.Ast;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 纯 AST 类持有结构树分析器：以字段持有（组合）为主边，
 * 可选展开方法实现里的 new / 局部变量 / 字段调用作为附加边。
 *
 * <p>只依赖 z.lang / z.lang.ast，不依赖 runtime / compiler / engine / db。
 * 同一路径上重复出现目标类时标记 cycle 并停止展开，避免递归环。</p>
 */
public final class AstHoldingTree {
    private AstHoldingTree() {}

    public static final class Options {
        /** 最大展开深度；根为 0。 */
        public int maxDepth = 6;
        /** 是否展开方法体里的 new / local / call 附加边。 */
        public boolean includeMethods;
        /** 是否包含 extends / implements 边。 */
        public boolean includeInherited;
    }

    /** 提取类型中出现的全部引用类名（含数组元素、泛型实参、通配符上下界）。 */
    public static List<String> referenceTypes(ZType type) {
        List<String> out = new ArrayList<>();
        collectRefs(type, out);
        return out;
    }

    private static void collectRefs(ZType type, List<String> out) {
        if (type == null) return;
        switch (type.kind) {
            case REF:
                if (type.className != null && !type.className.isEmpty() && !out.contains(type.className)) {
                    out.add(type.className);
                }
                for (ZType arg : type.typeArgs) collectRefs(arg, out);
                break;
            case ARRAY:
                collectRefs(type.elementType, out);
                break;
            case WILDCARD:
                collectRefs(type.wildUpper, out);
                collectRefs(type.wildLower, out);
                break;
            default:
                break;
        }
    }

    /** 从指定根类递归构造完整持有树；rootClass 不存在时抛 IllegalArgumentException。 */
    public static Map<String, Object> build(String rootClass, Collection<Ast.ClassDecl> classes, Options options) {
        Options opt = options == null ? new Options() : options;
        Map<String, Ast.ClassDecl> index = new LinkedHashMap<>();
        if (classes != null) {
            for (Ast.ClassDecl c : classes) {
                if (c != null && c.qualifiedName() != null) index.put(c.qualifiedName(), c);
            }
        }
        Ast.ClassDecl root = index.get(rootClass);
        if (root == null) throw new IllegalArgumentException("类不存在: " + rootClass);
        Set<String> path = new LinkedHashSet<>();
        path.add(rootClass);
        return expand(root, 0, path, index, opt);
    }

    private static Map<String, Object> expand(Ast.ClassDecl cls, int depth, Set<String> path,
                                              Map<String, Ast.ClassDecl> index, Options opt) {
        String name = cls.qualifiedName();
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("class", name);
        node.put("depth", depth);
        node.put("superClass", cls.superClass);
        node.put("interfaces", new ArrayList<>(cls.interfaces));

        List<Map<String, Object>> fields = new ArrayList<>();
        Map<String, String> fieldTypes = new LinkedHashMap<>();
        for (Ast.FieldDecl f : cls.fields) {
            String text = f.type == null ? "" : f.type.persist();
            Map<String, Object> fm = new LinkedHashMap<>();
            fm.put("name", f.name);
            fm.put("type", text);
            fm.put("static", f.isStatic);
            fields.add(fm);
            for (String ref : referenceTypes(f.type)) fieldTypes.putIfAbsent(f.name, ref);
        }
        node.put("fields", fields);

        List<Map<String, Object>> children = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        // 主边：字段持有（组合），优先展开
        for (Ast.FieldDecl f : cls.fields) {
            for (String target : referenceTypes(f.type)) {
                addEdge(children, seen, index, path, depth, opt,
                        "field", f.name, null, target);
            }
        }
        // 可选继承边
        if (opt.includeInherited) {
            for (String parent : cls.directParents()) {
                String via = cls.superClass != null && cls.superClass.equals(parent)
                        ? "extends" : "implements";
                addEdge(children, seen, index, path, depth, opt,
                        via, parent, null, parent);
            }
        }
        // 可选方法实现附加边
        if (opt.includeMethods) {
            List<Map<String, Object>> methods = new ArrayList<>();
            for (Ast.MethodDecl m : cls.methods) {
                List<String> targets = new ArrayList<>();
                Scanner scanner = new Scanner(cls, index, children, seen, path, depth, opt,
                        m.name, fieldTypes, targets);
                if (m.body != null) scanner.walk(m.body);
                Map<String, Object> mm = new LinkedHashMap<>();
                mm.put("name", m.name);
                mm.put("returnType", m.returnType == null ? "" : m.returnType.persist());
                mm.put("static", m.isStatic);
                mm.put("hasBody", m.body != null);
                mm.put("createsOrCalls", targets);
                methods.add(mm);
            }
            for (Ast.ConstructorDecl c : cls.constructors) {
                List<String> targets = new ArrayList<>();
                Scanner scanner = new Scanner(cls, index, children, seen, path, depth, opt,
                        "<init>", fieldTypes, targets);
                if (c.body != null) scanner.walk(c.body);
                Map<String, Object> mm = new LinkedHashMap<>();
                mm.put("name", "<init>");
                mm.put("returnType", "void");
                mm.put("static", false);
                mm.put("hasBody", c.body != null);
                mm.put("createsOrCalls", targets);
                methods.add(mm);
            }
            node.put("methods", methods);
        }
        node.put("children", children);
        return node;
    }

    private static void addEdge(List<Map<String, Object>> children, Set<String> seen,
                                Map<String, Ast.ClassDecl> index, Set<String> path, int depth,
                                Options opt, String via, String label, String method, String target) {
        if (target == null || target.isEmpty() || "Object".equals(target)) return;
        String key = via + "|" + label + "|" + (method == null ? "" : method) + "|" + target;
        if (!seen.add(key)) return;
        Ast.ClassDecl next = index.get(target);
        boolean cycle = path.contains(target);
        boolean truncated = !cycle && depth + 1 >= Math.max(0, opt.maxDepth);
        Map<String, Object> edge = new LinkedHashMap<>();
        edge.put("via", via);
        edge.put("label", label);
        if (method != null) edge.put("method", method);
        edge.put("type", target);
        edge.put("cycle", cycle);
        edge.put("truncated", truncated);
        edge.put("resolved", next != null);
        edge.put("builtin", "String".equals(target));
        if (next != null && !cycle && !truncated) {
            Set<String> nextPath = new LinkedHashSet<>(path);
            nextPath.add(target);
            edge.put("node", expand(next, depth + 1, nextPath, index, opt));
        } else {
            edge.put("node", null);
        }
        children.add(edge);
    }

    /** 遍历一个方法体，收集 new / 局部变量 / 字段调用产生的类引用边。 */
    private static final class Scanner {
        private final Ast.ClassDecl owner;
        private final Map<String, Ast.ClassDecl> index;
        private final List<Map<String, Object>> children;
        private final Set<String> seen;
        private final Set<String> path;
        private final int depth;
        private final Options opt;
        private final String method;
        private final Map<String, String> locals;
        private final List<String> targets;

        Scanner(Ast.ClassDecl owner, Map<String, Ast.ClassDecl> index,
                List<Map<String, Object>> children, Set<String> seen, Set<String> path,
                int depth, Options opt, String method, Map<String, String> fieldTypes,
                List<String> targets) {
            this.owner = owner;
            this.index = index;
            this.children = children;
            this.seen = seen;
            this.path = path;
            this.depth = depth;
            this.opt = opt;
            this.method = method;
            this.locals = new LinkedHashMap<>(fieldTypes);
            this.targets = targets;
        }

        private void edge(String via, String label, String target) {
            if (target == null || target.isEmpty()) return;
            if (!targets.contains(target)) targets.add(target);
            addEdge(children, seen, index, path, depth, opt, via, label, method, target);
        }

        private void local(String name, ZType type) {
            if (type == null) return;
            for (String ref : referenceTypes(type)) {
                locals.putIfAbsent(name, ref);
                edge("local", method + ":" + name, ref);
            }
        }

        void walk(Ast.Stmt s) {
            if (s == null) return;
            if (s instanceof Ast.Block) {
                for (Ast.Stmt item : ((Ast.Block) s).statements) walk(item);
            } else if (s instanceof Ast.VarDecl) {
                Ast.VarDecl v = (Ast.VarDecl) s;
                local(v.name, v.type);
                walk(v.initializer);
            } else if (s instanceof Ast.ExprStmt) {
                walk(((Ast.ExprStmt) s).expr);
            } else if (s instanceof Ast.If) {
                Ast.If n = (Ast.If) s;
                walk(n.condition); walk(n.thenBranch); walk(n.elseBranch);
            } else if (s instanceof Ast.While) {
                Ast.While n = (Ast.While) s;
                walk(n.condition); walk(n.body);
            } else if (s instanceof Ast.For) {
                Ast.For n = (Ast.For) s;
                walk(n.init); walk(n.condition); walk(n.update); walk(n.body);
            } else if (s instanceof Ast.DoWhile) {
                Ast.DoWhile n = (Ast.DoWhile) s;
                walk(n.body); walk(n.condition);
            } else if (s instanceof Ast.ForEach) {
                Ast.ForEach n = (Ast.ForEach) s;
                local(n.name, n.elemType);
                walk(n.source); walk(n.body);
            } else if (s instanceof Ast.Return) {
                walk(((Ast.Return) s).value);
            } else if (s instanceof Ast.Throw) {
                walk(((Ast.Throw) s).value);
            } else if (s instanceof Ast.Assert) {
                Ast.Assert n = (Ast.Assert) s;
                walk(n.condition); walk(n.message);
            } else if (s instanceof Ast.Try) {
                Ast.Try n = (Ast.Try) s;
                walk(n.body);
                if (n.catches != null) for (Ast.Catch c : n.catches) {
                    if (c.types != null) for (ZType t : c.types) local(c.name, t);
                    walk(c.body);
                }
                walk(n.finallyBlock);
            } else if (s instanceof Ast.Synchronized) {
                Ast.Synchronized n = (Ast.Synchronized) s;
                walk(n.lock); walk(n.body);
            } else if (s instanceof Ast.SuperCall) {
                walkAll(((Ast.SuperCall) s).args);
            } else if (s instanceof Ast.ThisCall) {
                walkAll(((Ast.ThisCall) s).args);
            }
            // Break / Continue / Catch 单独由 Try 处理
        }

        private void walkAll(List<Ast.Expr> list) {
            if (list == null) return;
            for (Ast.Expr e : list) walk(e);
        }

        void walk(Ast.Expr e) {
            if (e == null) return;
            if (e instanceof Ast.Literal) {
                return;
            } else if (e instanceof Ast.Var) {
                return;
            } else if (e instanceof Ast.This || e instanceof Ast.Super) {
                return;
            } else if (e instanceof Ast.Binary) {
                Ast.Binary n = (Ast.Binary) e;
                walk(n.left); walk(n.right);
            } else if (e instanceof Ast.Unary) {
                walk(((Ast.Unary) e).operand);
            } else if (e instanceof Ast.Assign) {
                Ast.Assign n = (Ast.Assign) e;
                walk(n.target); walk(n.value);
            } else if (e instanceof Ast.Call) {
                Ast.Call n = (Ast.Call) e;
                walkCall(n);
                walk(n.callee);
                walkAll(n.args);
            } else if (e instanceof Ast.FieldAccess) {
                walk(((Ast.FieldAccess) e).object);
            } else if (e instanceof Ast.New) {
                Ast.New n = (Ast.New) e;
                edge("new", method + ":new " + n.className, n.className);
                walkAll(n.args);
                walk(n.enclosingInstance);
                if (n.anonymousBody != null) {
                    for (Ast.FieldDecl f : n.anonymousBody.fields) local(f.name, f.type);
                }
            } else if (e instanceof Ast.Cast) {
                Ast.Cast n = (Ast.Cast) e;
                for (String ref : referenceTypes(n.type)) edge("local", method + ":cast", ref);
                walk(n.value);
            } else if (e instanceof Ast.Ternary) {
                Ast.Ternary n = (Ast.Ternary) e;
                walk(n.condition); walk(n.thenExpr); walk(n.elseExpr);
            } else if (e instanceof Ast.Postfix) {
                walk(((Ast.Postfix) e).target);
            } else if (e instanceof Ast.ArrayNew) {
                Ast.ArrayNew n = (Ast.ArrayNew) e;
                for (String ref : referenceTypes(n.elementType)) edge("local", method + ":array", ref);
                walk(n.size);
            } else if (e instanceof Ast.ArrayInit) {
                Ast.ArrayInit n = (Ast.ArrayInit) e;
                for (String ref : referenceTypes(n.elementType)) edge("local", method + ":array", ref);
                walkAll(n.elements);
            } else if (e instanceof Ast.Index) {
                Ast.Index n = (Ast.Index) e;
                walk(n.target); walk(n.index);
            } else if (e instanceof Ast.ArrayLength) {
                walk(((Ast.ArrayLength) e).target);
            } else if (e instanceof Ast.Lambda) {
                Ast.Lambda n = (Ast.Lambda) e;
                for (Ast.Param p : n.params) local(p.name, p.type);
                walk(n.body);
                walk(n.block);
            }
        }

        private void walkCall(Ast.Call call) {
            List<String> parts = new ArrayList<>();
            Ast.Expr cur = call.callee;
            while (cur instanceof Ast.FieldAccess) {
                Ast.FieldAccess fa = (Ast.FieldAccess) cur;
                parts.add(0, fa.name);
                cur = fa.object;
            }
            if (parts.isEmpty()) return;
            String receiverType = receiverOf(cur);
            String fieldName = parts.size() >= 2 ? parts.get(parts.size() - 2) : parts.get(0);
            String target;
            if (receiverType != null && !owner.qualifiedName().equals(receiverType)) {
                target = receiverType;
            } else {
                target = locals.get(fieldName);
            }
            if (target != null) {
                edge("call", method + ":" + fieldName + "()", target);
            }
        }

        private String receiverOf(Ast.Expr object) {
            if (object == null || object instanceof Ast.This) return owner.qualifiedName();
            if (object instanceof Ast.Var) {
                String name = ((Ast.Var) object).name;
                return "this".equals(name) ? owner.qualifiedName() : locals.get(name);
            }
            if (object instanceof Ast.Cast) {
                for (String ref : referenceTypes(((Ast.Cast) object).type)) return ref;
            }
            return null;
        }
    }
}
