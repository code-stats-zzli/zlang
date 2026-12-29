package z.interop.j8;

import z.lang.ZType;
import z.lang.ast.Ast;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Z AST → Java 8 源码反向生成器（TSL-J8 P1）。
 *
 * <p>以 Z AST 为唯一真相源，覆盖 8 个顶层声明、18 个 Stmt 与 18 个 Expr 节点；
 * 生成结果只使用 Java 8 语法，可用 {@code javac -source 8 -target 8} 编译。
 * 顶层函数收进 {@code ZFunctions} 包裹类，extern 声明输出为注释，
 * 未定义 {@code print} 的类补一个私有静态 {@code print} 辅助方法。</p>
 */
public final class JavaSourceEmitter {
    private JavaSourceEmitter() {}

    /** 返回全限定类名到 Java 8 源码文本的映射。 */
    public static Map<String, String> emit(Ast.Program program) {
        if (program == null) throw new IllegalArgumentException("program 不能为空");
        Map<String, String> out = new LinkedHashMap<>();
        String pkg = program.packageName == null ? "" : program.packageName.trim();
        if (pkg.isEmpty() && !program.classes.isEmpty()) {
            String qn = program.classes.get(0).qualifiedName();
            int dot = qn.lastIndexOf('.');
            if (dot > 0) pkg = qn.substring(0, dot);
        }
        for (Ast.ClassDecl c : program.classes) {
            out.put(c.qualifiedName(), emitClass(c, pkg, program.imports));
        }
        if (!program.functions.isEmpty()) {
            out.put(pkg.isEmpty() ? "ZFunctions" : pkg + ".ZFunctions", emitFunctions(program, pkg));
        }
        return out;
    }

    /** 生成单个类的 Z 源码（无 package、静态字段初始值内联、去 <clinit>），供 SQL Catalog 收纳。 */
    public static String zClassSource(Ast.ClassDecl c) {
        Map<String, Ast.Expr> staticInit = new LinkedHashMap<>();
        for (Ast.MethodDecl m : c.methods) {
            if (!"<clinit>".equals(m.name) || m.body == null) continue;
            for (Ast.Stmt s : m.body.statements) {
                if (!(s instanceof Ast.ExprStmt)) continue;
                Ast.Expr e = ((Ast.ExprStmt) s).expr;
                if (e instanceof Ast.Assign && ((Ast.Assign) e).target instanceof Ast.FieldAccess) {
                    staticInit.put(((Ast.FieldAccess) ((Ast.Assign) e).target).name,
                            ((Ast.Assign) e).value);
                }
            }
        }
        List<Ast.FieldDecl> fields = new ArrayList<>();
        for (Ast.FieldDecl f : c.fields) {
            fields.add(new Ast.FieldDecl(f.name, f.type,
                    f.initializer != null ? f.initializer : staticInit.get(f.name),
                    f.isPrivate, f.isStatic, f.isFinal, f.annotations, f.isVolatile, f.isTransient));
        }
        List<Ast.MethodDecl> methods = new ArrayList<>();
        for (Ast.MethodDecl m : c.methods) if (!"<clinit>".equals(m.name)) methods.add(m);
        Ast.ClassDecl copy = new Ast.ClassDecl(c.name, c.name, fields, methods, c.constructors,
                c.isInterface, c.isFinal, c.isAbstract, c.superClass, c.interfaces, c.typeParams,
                c.typeBounds, c.annotations, c.isAnnotation);
        String text = emitClass(copy, "", Collections.<String>emptyList());
        return text.replace("  private static void print(Object v) { System.out.println(v); }\n", "");
    }

    /** 生成顶层 Z main 函数源码（ZEmbed 收纳导入 jar 的入口语句）。 */
    public static String emitZFunction(Ast.MethodDecl f) {
        return "public static void main() " + block(f.body, "") + "\n";
    }

    /** 将生成的 Java 源码写到目标目录（按包路径建文件）。 */
    public static Path export(Ast.Program program, Path destDir) throws IOException {
        Map<String, String> sources = emit(program);
        Path root = destDir.toAbsolutePath().normalize();
        Files.createDirectories(root);
        for (Map.Entry<String, String> e : sources.entrySet()) {
            Path file = root.resolve(e.getKey().replace('.', '/') + ".java");
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.write(file, e.getValue().getBytes(StandardCharsets.UTF_8));
        }
        return root;
    }

    private static String emitClass(Ast.ClassDecl c, String pkg, List<String> imports) {
        StringBuilder sb = new StringBuilder();
        if (!pkg.isEmpty()) sb.append("package ").append(pkg).append(";\n\n");
        if (imports != null) {
            for (String imp : imports) sb.append("import ").append(imp).append(";\n");
            if (!imports.isEmpty()) sb.append('\n');
        }
        annotations(sb, c.annotations, "");
        if (c.isAnnotation) sb.append("public @interface ");
        else if (c.isInterface) sb.append("public interface ");
        else {
            sb.append("public ");
            if (c.isAbstract) sb.append("abstract ");
            if (c.isFinal) sb.append("final ");
            sb.append("class ");
        }
        sb.append(c.name);
        typeParams(sb, c.typeParams);
        if (c.superClass != null && !c.superClass.isEmpty() && !c.isInterface) {
            sb.append(" extends ").append(javaType(ZType.ref(c.superClass)));
            if (c.superTypeArgs != null && !c.superTypeArgs.isEmpty()) {
                typeArgList(sb, c.superTypeArgs);
            }
        }
        if (c.interfaces != null && !c.interfaces.isEmpty()) {
            sb.append(c.isInterface ? " extends " : " implements ");
            for (int i = 0; i < c.interfaces.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(c.interfaces.get(i));
                if (c.interfaceTypeArgs != null && i < c.interfaceTypeArgs.size()) {
                    typeArgList(sb, c.interfaceTypeArgs.get(i));
                }
            }
        }
        sb.append(" {\n");
        for (Ast.FieldDecl f : c.fields) {
            sb.append("  ");
            annotations(sb, f.annotations, "");
            if (f.isPrivate) sb.append("private ");
            else sb.append("public ");
            if (f.isStatic) sb.append("static ");
            if (f.isFinal) sb.append("final ");
            if (f.isVolatile) sb.append("volatile ");
            if (f.isTransient) sb.append("transient ");
            sb.append(javaType(f.type)).append(' ').append(f.name);
            if (f.initializer != null) sb.append(" = ").append(expr(f.initializer));
            sb.append(";\n");
        }
        if (c.constructors != null) {
            for (Ast.ConstructorDecl ctor : c.constructors) {
                sb.append("  public ").append(c.name);
                params(sb, ctor.params);
                throwsClause(sb, ctor.throwsTypes);
                sb.append(' ').append(block(ctor.body, "  ")).append('\n');
            }
        }
        for (Ast.MethodDecl m : c.methods) {
            sb.append("  ");
            annotations(sb, m.annotations, "  ");
            if (m.isPrivate) sb.append("private ");
            else sb.append("public ");
            if (m.isStatic) sb.append("static ");
            if (m.isFinal) sb.append("final ");
            if (m.isAbstract) sb.append("abstract ");
            if (m.isDefault) sb.append("default ");
            typeParams(sb, m.typeParams);
            sb.append(' ').append(javaType(m.returnType)).append(' ').append(m.name);
            params(sb, m.params);
            throwsClause(sb, m.throwsTypes);
            if (m.body == null || m.isAbstract) {
                sb.append(";\n");
            } else {
                sb.append(' ').append(block(m.body, "  ")).append('\n');
            }
        }
        boolean hasPrint = false;
        for (Ast.MethodDecl m : c.methods) if ("print".equals(m.name)) hasPrint = true;
        if (!c.isInterface && !c.isAnnotation && !hasPrint) {
            sb.append("  private static void print(Object v) { System.out.println(v); }\n");
        }
        sb.append("}\n");
        return sb.toString();
    }

    private static String emitFunctions(Ast.Program p, String pkg) {
        StringBuilder sb = new StringBuilder();
        if (!pkg.isEmpty()) sb.append("package ").append(pkg).append(";\n\n");
        sb.append("public final class ZFunctions {\n");
        for (Ast.ExternDecl e : p.externs) {
            sb.append("  // extern ").append(javaType(e.returnType)).append(' ')
                    .append(e.fullName()).append('(');
            for (int i = 0; i < e.params.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(javaType(e.params.get(i).type)).append(' ').append(e.params.get(i).name);
            }
            sb.append(");\n");
        }
        for (Ast.MethodDecl m : p.functions) {
            sb.append("  public static ");
            typeParams(sb, m.typeParams);
            sb.append(' ').append(javaType(m.returnType)).append(' ').append(m.name);
            params(sb, m.params);
            throwsClause(sb, m.throwsTypes);
            if (m.body == null) sb.append(";\n");
            else sb.append(' ').append(block(m.body, "  ")).append('\n');
        }
        boolean hasJavaMain = false;
        boolean hasNoArgMain = false;
        for (Ast.MethodDecl m : p.functions) {
            if (!"main".equals(m.name) || !m.isStatic) continue;
            if (m.params.size() == 1 && javaType(m.params.get(0).type).equals("String[]")) hasJavaMain = true;
            if (m.params.isEmpty()) hasNoArgMain = true;
        }
        if (hasNoArgMain && !hasJavaMain) {
            sb.append("  public static void main(String[] args) { main(); }\n");
        }
        sb.append("  private static void print(Object v) { System.out.println(v); }\n");
        sb.append("}\n");
        return sb.toString();
    }

    private static void annotations(StringBuilder sb, List<Ast.Annotation> list, String indent) {
        if (list == null) return;
        for (Ast.Annotation a : list) {
            sb.append(indent).append('@').append(a.name);
            if (a.values != null && !a.values.isEmpty()) {
                sb.append('(');
                boolean first = true;
                for (Map.Entry<String, Ast.Expr> e : a.values.entrySet()) {
                    if (!first) sb.append(", ");
                    first = false;
                    sb.append(e.getKey()).append(" = ").append(expr(e.getValue()));
                }
                sb.append(')');
            }
            sb.append('\n');
        }
    }

    private static void typeParams(StringBuilder sb, List<String> params) {
        if (params == null || params.isEmpty()) return;
        sb.append('<').append(String.join(", ", params)).append('>');
    }

    private static void typeArgList(StringBuilder sb, List<ZType> args) {
        if (args == null || args.isEmpty()) return;
        sb.append('<');
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(javaType(args.get(i)));
        }
        sb.append('>');
    }

    private static void params(StringBuilder sb, List<Ast.Param> params) {
        sb.append('(');
        if (params != null) {
            for (int i = 0; i < params.size(); i++) {
                if (i > 0) sb.append(", ");
                Ast.Param p = params.get(i);
                if (p.isFinal) sb.append("final ");
                sb.append(javaType(p.type)).append(' ').append(p.name);
                if (p.isVarargs) sb.append("...");
            }
        }
        sb.append(')');
    }

    private static void throwsClause(StringBuilder sb, List<String> types) {
        if (types == null || types.isEmpty()) return;
        sb.append(" throws ").append(String.join(", ", types));
    }

    /** ZType → Java 8 类型文本。 */
    public static String javaType(ZType type) {
        if (type == null) return "Object";
        switch (type.kind) {
            case BYTE: return "byte";
            case SHORT: return "short";
            case INT: return "int";
            case LONG: return "long";
            case FLOAT: return "float";
            case DOUBLE: return "double";
            case CHAR: return "char";
            case BOOLEAN: return "boolean";
            case VOID: return "void";
            case ARRAY: return javaType(type.elementType) + "[]";
            case WILDCARD:
                if (type.wildUpper != null) return "? extends " + javaType(type.wildUpper);
                if (type.wildLower != null) return "? super " + javaType(type.wildLower);
                return "?";
            case REF:
            default:
                String base = type.className == null || type.className.isEmpty()
                        ? "Object" : type.className;
                if (type.typeArgs.isEmpty()) return base;
                StringBuilder sb = new StringBuilder(base);
                typeArgList(sb, type.typeArgs);
                return sb.toString();
        }
    }

    private static String block(Ast.Block b, String indent) {
        if (b == null) return "{}";
        StringBuilder sb = new StringBuilder("{\n");
        for (Ast.Stmt s : b.statements) sb.append(stmt(s, indent + "  "));
        sb.append(indent).append('}');
        return sb.toString();
    }

    private static String stmt(Ast.Stmt s, String indent) {
        StringBuilder sb = new StringBuilder(indent);
        if (s instanceof Ast.Block) {
            sb.append(block((Ast.Block) s, indent)).append('\n');
        } else if (s instanceof Ast.VarDecl) {
            Ast.VarDecl v = (Ast.VarDecl) s;
            if (v.isFinal) sb.append("final ");
            sb.append(javaType(v.type)).append(' ').append(v.name);
            if (v.initializer != null) sb.append(" = ").append(expr(v.initializer));
            sb.append(";\n");
        } else if (s instanceof Ast.ExprStmt) {
            sb.append(statementExpr(((Ast.ExprStmt) s).expr)).append(";\n");
        } else if (s instanceof Ast.If) {
            Ast.If i = (Ast.If) s;
            sb.append("if (").append(expr(i.condition)).append(") ")
                    .append(stmt(i.thenBranch, "").trim());
            if (i.elseBranch != null) sb.append(" else ").append(stmt(i.elseBranch, "").trim());
            sb.append('\n');
        } else if (s instanceof Ast.While) {
            Ast.While w = (Ast.While) s;
            sb.append("while (").append(expr(w.condition)).append(") ")
                    .append(stmt(w.body, "").trim()).append('\n');
        } else if (s instanceof Ast.DoWhile) {
            Ast.DoWhile d = (Ast.DoWhile) s;
            sb.append("do ").append(stmt(d.body, "").trim())
                    .append(" while (").append(expr(d.condition)).append(");\n");
        } else if (s instanceof Ast.For) {
            Ast.For f = (Ast.For) s;
            sb.append("for (");
            if (f.init instanceof Ast.VarDecl) {
                Ast.VarDecl v = (Ast.VarDecl) f.init;
                sb.append(javaType(v.type)).append(' ').append(v.name);
                if (v.initializer != null) sb.append(" = ").append(expr(v.initializer));
            } else if (f.init != null) {
                sb.append(statementExpr(((Ast.ExprStmt) f.init).expr));
            }
            sb.append("; ").append(f.condition == null ? "" : expr(f.condition));
            sb.append("; ").append(f.update == null ? "" : statementExpr(f.update));
            sb.append(") ").append(stmt(f.body, "").trim()).append('\n');
        } else if (s instanceof Ast.ForEach) {
            Ast.ForEach f = (Ast.ForEach) s;
            sb.append("for (").append(javaType(f.elemType)).append(' ').append(f.name)
                    .append(" : ").append(expr(f.source)).append(") ")
                    .append(stmt(f.body, "").trim()).append('\n');
        } else if (s instanceof Ast.Break) {
            sb.append("break;\n");
        } else if (s instanceof Ast.Continue) {
            sb.append("continue;\n");
        } else if (s instanceof Ast.Return) {
            Ast.Return r = (Ast.Return) s;
            sb.append("return").append(r.value == null ? "" : " " + expr(r.value)).append(";\n");
        } else if (s instanceof Ast.Throw) {
            sb.append("throw ").append(expr(((Ast.Throw) s).value)).append(";\n");
        } else if (s instanceof Ast.Assert) {
            Ast.Assert a = (Ast.Assert) s;
            sb.append("assert ").append(expr(a.condition));
            if (a.message != null) sb.append(" : ").append(expr(a.message));
            sb.append(";\n");
        } else if (s instanceof Ast.Try) {
            Ast.Try t = (Ast.Try) s;
            sb.append("try ").append(block(t.body, indent));
            if (t.catches != null) {
                for (Ast.Catch c : t.catches) {
                    sb.append(" catch (");
                    List<String> names = c.resolvedNames != null && c.resolvedNames.size() == c.types.size()
                            ? c.resolvedNames : javaTypeNames(c.types);
                    sb.append(String.join(" | ", names)).append(' ').append(c.name).append(") ")
                            .append(block(c.body, indent));
                }
            }
            if (t.finallyBlock != null) sb.append(" finally ").append(block(t.finallyBlock, indent));
            sb.append('\n');
        } else if (s instanceof Ast.Synchronized) {
            Ast.Synchronized sy = (Ast.Synchronized) s;
            sb.append("synchronized (").append(expr(sy.lock)).append(") ")
                    .append(block(sy.body, indent)).append('\n');
        } else if (s instanceof Ast.SuperCall) {
            sb.append("super(").append(args(((Ast.SuperCall) s).args)).append(");\n");
        } else if (s instanceof Ast.ThisCall) {
            sb.append("this(").append(args(((Ast.ThisCall) s).args)).append(");\n");
        } else {
            throw new IllegalArgumentException("未支持的 AST 语句节点: " + s.getClass().getSimpleName());
        }
        return sb.toString();
    }

    private static List<String> javaTypeNames(List<ZType> types) {
        List<String> out = new ArrayList<>();
        for (ZType t : types) out.add(javaType(t));
        return out;
    }

    private static String expr(Ast.Expr e) {
        if (e instanceof Ast.Literal) return literal(((Ast.Literal) e).value);
        if (e instanceof Ast.Var) return ((Ast.Var) e).name;
        if (e instanceof Ast.This) return "this";
        if (e instanceof Ast.Super) return "super";
        if (e instanceof Ast.Binary) {
            Ast.Binary b = (Ast.Binary) e;
            return "(" + expr(b.left) + " " + b.op.text + " " + expr(b.right) + ")";
        }
        if (e instanceof Ast.Unary) {
            Ast.Unary u = (Ast.Unary) e;
            String op = u.op.text;
            return "(" + op + expr(u.operand) + ")";
        }
        if (e instanceof Ast.Assign) {
            Ast.Assign a = (Ast.Assign) e;
            return "(" + expr(a.target) + " " + a.op.text + " " + expr(a.value) + ")";
        }
        if (e instanceof Ast.Postfix) {
            Ast.Postfix p = (Ast.Postfix) e;
            return "(" + expr(p.target) + p.op.text + ")";
        }
        if (e instanceof Ast.Call) {
            Ast.Call c = (Ast.Call) e;
            StringBuilder sb = new StringBuilder(expr(c.callee));
            if (c.typeArgs != null && !c.typeArgs.isEmpty()) {
                sb.append(".<");
                for (int i = 0; i < c.typeArgs.size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(javaType(c.typeArgs.get(i)));
                }
                sb.append('>');
            }
            return sb.append('(').append(args(c.args)).append(')').toString();
        }
        if (e instanceof Ast.FieldAccess) {
            Ast.FieldAccess f = (Ast.FieldAccess) e;
            return expr(f.object) + "." + f.name;
        }
        if (e instanceof Ast.New) {
            Ast.New n = (Ast.New) e;
            StringBuilder sb = new StringBuilder("new ");
            sb.append(n.className);
            if (n.diamond) sb.append("<>");
            else typeArgList(sb, n.typeArgs);
            return sb.append('(').append(args(n.args)).append(')').toString();
        }
        if (e instanceof Ast.Cast) {
            Ast.Cast c = (Ast.Cast) e;
            return "((" + javaType(c.type) + ") " + expr(c.value) + ")";
        }
        if (e instanceof Ast.Ternary) {
            Ast.Ternary t = (Ast.Ternary) e;
            return "(" + expr(t.condition) + " ? " + expr(t.thenExpr) + " : " + expr(t.elseExpr) + ")";
        }
        if (e instanceof Ast.ArrayNew) {
            Ast.ArrayNew a = (Ast.ArrayNew) e;
            return "new " + javaType(a.elementType) + "[" + expr(a.size) + "]";
        }
        if (e instanceof Ast.ArrayInit) {
            Ast.ArrayInit a = (Ast.ArrayInit) e;
            return "new " + javaType(a.elementType) + "[] {" + args(a.elements) + "}";
        }
        if (e instanceof Ast.Index) {
            Ast.Index i = (Ast.Index) e;
            return expr(i.target) + "[" + expr(i.index) + "]";
        }
        if (e instanceof Ast.ArrayLength) {
            return expr(((Ast.ArrayLength) e).target) + ".length";
        }
        if (e instanceof Ast.Lambda) {
            Ast.Lambda l = (Ast.Lambda) e;
            StringBuilder sb = new StringBuilder("(");
            if (l.params != null) {
                for (int i = 0; i < l.params.size(); i++) {
                    if (i > 0) sb.append(", ");
                    Ast.Param p = l.params.get(i);
                    sb.append(javaType(p.type)).append(' ').append(p.name);
                }
            }
            sb.append(") -> ");
            if (l.block != null) sb.append(block(l.block, ""));
            else sb.append(expr(l.body));
            return sb.toString();
        }
        throw new IllegalArgumentException("未支持的 AST 表达式节点: " + e.getClass().getSimpleName());
    }

    /** Java 语句表达式位置（ExprStmt / for-update）不能带最外层括号。 */
    private static String statementExpr(Ast.Expr e) {
        if (e instanceof Ast.Assign) {
            Ast.Assign a = (Ast.Assign) e;
            return expr(a.target) + " " + a.op.text + " " + expr(a.value);
        }
        if (e instanceof Ast.Postfix) {
            Ast.Postfix p = (Ast.Postfix) e;
            return expr(p.target) + p.op.text;
        }
        if (e instanceof Ast.Unary) {
            Ast.Unary u = (Ast.Unary) e;
            if ("++".equals(u.op.text) || "--".equals(u.op.text)) {
                return u.op.text + expr(u.operand);
            }
        }
        return expr(e);
    }

    private static String args(List<Ast.Expr> list) {
        if (list == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(expr(list.get(i)));
        }
        return sb.toString();
    }

    private static String literal(Object v) {
        if (v == null) return "null";
        if (v instanceof String) return quote((String) v);
        if (v instanceof Character) return "'" + escape(String.valueOf(v), true) + "'";
        if (v instanceof Long) return v + "L";
        if (v instanceof Float) return v + "F";
        if (v instanceof Double) return v + "D";
        return String.valueOf(v);
    }

    private static String quote(String s) {
        return "\"" + escape(s, false) + "\"";
    }

    private static String escape(String s, boolean isChar) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': if (!isChar) sb.append("\\\""); else sb.append('"'); break;
                case '\'': if (isChar) sb.append("\\'"); else sb.append('\''); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }
}
