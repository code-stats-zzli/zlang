package z.lang;

import z.lang.ast.Ast;

import java.util.ArrayList;
import java.util.List;

/**
 * AST 重写工具：按统一方式遍历语句与表达式，供内部类/匿名类等语法降级使用。
 * 子类可重写 {@link #type(ZType)}、{@link #className(String)} 与 {@link #expr(Ast.Expr)}。
 */
public abstract class AstRewriter {
    public ZType type(ZType t) {
        if (t == null || t.kind != ZType.Kind.REF || t.className == null) return t;
        String renamed = className(t.className);
        ZType base = renamed.equals(t.className) ? t : t.rename(renamed);
        if (base.typeArgs.isEmpty()) return base;
        List<ZType> args = new ArrayList<>();
        for (ZType arg : base.typeArgs) args.add(type(arg));
        return ZType.generic(base.className, args);
    }

    public String className(String raw) { return raw; }

    public Ast.Program rewrite(Ast.Program program) {
        List<Ast.ClassDecl> classes = new ArrayList<>();
        for (Ast.ClassDecl c : program.classes) classes.add(clazz(c));
        for (Ast.ClassDecl c : classes) {
            List<Ast.FieldDecl> fields = new ArrayList<>();
            for (Ast.FieldDecl f : c.fields) fields.add(field(f));
            c.fields.clear(); c.fields.addAll(fields);
            List<Ast.MethodDecl> methods = new ArrayList<>();
            for (Ast.MethodDecl m : c.methods) methods.add(method(m));
            c.methods.clear(); c.methods.addAll(methods);
            List<Ast.ConstructorDecl> ctors = new ArrayList<>();
            for (Ast.ConstructorDecl ctor : c.constructors) ctors.add(constructor(ctor));
            c.constructors.clear(); c.constructors.addAll(ctors);
            c.isStaticNested = c.isStaticNested;
        }
        List<Ast.MethodDecl> functions = new ArrayList<>();
        for (Ast.MethodDecl f : program.functions) functions.add(method(f));
        program.functions.clear(); program.functions.addAll(functions);
        return program;
    }

    public Ast.ClassDecl clazz(Ast.ClassDecl c) {
        c.superClass = c.superClass == null ? null : className(c.superClass);
        for (int i = 0; i < c.interfaces.size(); i++) c.interfaces.set(i, className(c.interfaces.get(i)));
        List<ZType> supArgs = new ArrayList<>();
        for (ZType a : c.superTypeArgs) supArgs.add(type(a));
        c.superTypeArgs = supArgs;
        List<List<ZType>> ifaceArgs = new ArrayList<>();
        for (List<ZType> list : c.interfaceTypeArgs) {
            List<ZType> next = new ArrayList<>();
            for (ZType a : list) next.add(type(a));
            ifaceArgs.add(next);
        }
        c.interfaceTypeArgs = ifaceArgs;
        if (!c.typeBounds.isEmpty()) {
            java.util.Map<String, ZType> bounds = new java.util.LinkedHashMap<>();
            for (java.util.Map.Entry<String, ZType> e : c.typeBounds.entrySet()) bounds.put(e.getKey(), type(e.getValue()));
            c.typeBounds.clear(); c.typeBounds.putAll(bounds);
        }
        return c;
    }

    /** 深度重写类声明（含字段、方法、构造器），原地更新列表。 */
    public Ast.ClassDecl clazzDeep(Ast.ClassDecl c) {
        clazz(c);
        List<Ast.FieldDecl> fields = new ArrayList<>();
        for (Ast.FieldDecl f : c.fields) fields.add(field(f));
        c.fields.clear(); c.fields.addAll(fields);
        List<Ast.MethodDecl> methods = new ArrayList<>();
        for (Ast.MethodDecl m : c.methods) methods.add(method(m));
        c.methods.clear(); c.methods.addAll(methods);
        List<Ast.ConstructorDecl> ctors = new ArrayList<>();
        for (Ast.ConstructorDecl ctor : c.constructors) ctors.add(constructor(ctor));
        c.constructors.clear(); c.constructors.addAll(ctors);
        return c;
    }

    public Ast.FieldDecl field(Ast.FieldDecl f) {
        ZType t = type(f.type);
        Ast.Expr init = f.initializer == null ? null : expr(f.initializer);
        if (t == f.type && init == f.initializer) return f;
        return new Ast.FieldDecl(f.name, t, init, f.isPrivate, f.isStatic, f.isFinal,
                f.annotations, f.isVolatile, f.isTransient);
    }

    public Ast.Param param(Ast.Param p) {
        ZType t = type(p.type);
        return t == p.type ? p : new Ast.Param(p.name, t, p.isFinal, p.isVarargs);
    }

    public Ast.MethodDecl method(Ast.MethodDecl m) {
        ZType rt = type(m.returnType);
        List<Ast.Param> params = new ArrayList<>();
        for (Ast.Param p : m.params) params.add(param(p));
        Ast.Block body = m.body == null ? null : (Ast.Block) stmt(m.body);
        java.util.Map<String, ZType> bounds = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, ZType> e : m.typeBounds.entrySet()) bounds.put(e.getKey(), type(e.getValue()));
        Ast.MethodDecl out = new Ast.MethodDecl(m.name, rt, params, body, m.isStatic, m.isPrivate, m.token,
                m.isExtern, m.nativeName, m.throwsTypes, m.isFinal, m.isAbstract, m.annotations,
                m.annotationDefault == null ? null : expr(m.annotationDefault), m.typeParams, bounds);
        out.isDefault = m.isDefault;
        return out;
    }

    public Ast.ConstructorDecl constructor(Ast.ConstructorDecl c) {
        List<Ast.Param> params = new ArrayList<>();
        for (Ast.Param p : c.params) params.add(param(p));
        Ast.Block body = c.body == null ? null : (Ast.Block) stmt(c.body);
        return new Ast.ConstructorDecl(params, body, c.token, c.throwsTypes);
    }

    public Ast.Stmt stmt(Ast.Stmt s) {
        if (s instanceof Ast.Block) {
            List<Ast.Stmt> list = new ArrayList<>();
            for (Ast.Stmt item : ((Ast.Block) s).statements) list.add(stmt(item));
            return new Ast.Block(s.token, list);
        }
        if (s instanceof Ast.VarDecl) {
            Ast.VarDecl v = (Ast.VarDecl) s;
            return new Ast.VarDecl(v.token, v.name, type(v.type),
                    v.initializer == null ? null : expr(v.initializer), v.isFinal);
        }
        if (s instanceof Ast.ExprStmt) return new Ast.ExprStmt(s.token, expr(((Ast.ExprStmt) s).expr));
        if (s instanceof Ast.If) {
            Ast.If i = (Ast.If) s;
            return new Ast.If(s.token, expr(i.condition),
                    i.thenBranch == null ? null : stmt(i.thenBranch),
                    i.elseBranch == null ? null : stmt(i.elseBranch));
        }
        if (s instanceof Ast.While) {
            Ast.While w = (Ast.While) s;
            return new Ast.While(s.token, expr(w.condition), stmt(w.body));
        }
        if (s instanceof Ast.For) {
            Ast.For f = (Ast.For) s;
            return new Ast.For(s.token, f.init == null ? null : stmt(f.init),
                    f.condition == null ? null : expr(f.condition),
                    f.update == null ? null : expr(f.update), stmt(f.body));
        }
        if (s instanceof Ast.DoWhile) {
            Ast.DoWhile d = (Ast.DoWhile) s;
            return new Ast.DoWhile(s.token, stmt(d.body), expr(d.condition));
        }
        if (s instanceof Ast.Break) return s;
        if (s instanceof Ast.Continue) return s;
        if (s instanceof Ast.Return) {
            Ast.Return r = (Ast.Return) s;
            return new Ast.Return(s.token, r.value == null ? null : expr(r.value));
        }
        if (s instanceof Ast.Catch) {
            Ast.Catch c = (Ast.Catch) s;
            List<ZType> types = new ArrayList<>();
            for (ZType t : c.types) types.add(type(t));
            return new Ast.Catch(s.token, type(c.type), types, c.name, (Ast.Block) stmt(c.body));
        }
        if (s instanceof Ast.Assert) {
            Ast.Assert a = (Ast.Assert) s;
            return new Ast.Assert(s.token, expr(a.condition), a.message == null ? null : expr(a.message));
        }
        if (s instanceof Ast.Try) {
            Ast.Try t = (Ast.Try) s;
            List<Ast.Catch> catches = new ArrayList<>();
            for (Ast.Catch c : t.catches) catches.add((Ast.Catch) stmt(c));
            return new Ast.Try(s.token, (Ast.Block) stmt(t.body), catches,
                    t.finallyBlock == null ? null : (Ast.Block) stmt(t.finallyBlock));
        }
        if (s instanceof Ast.Throw) return new Ast.Throw(s.token, expr(((Ast.Throw) s).value));
        if (s instanceof Ast.Synchronized) {
            Ast.Synchronized sy = (Ast.Synchronized) s;
            return new Ast.Synchronized(s.token, expr(sy.lock), (Ast.Block) stmt(sy.body));
        }
        if (s instanceof Ast.SuperCall) {
            List<Ast.Expr> args = new ArrayList<>();
            for (Ast.Expr a : ((Ast.SuperCall) s).args) args.add(expr(a));
            return new Ast.SuperCall(s.token, args);
        }
        if (s instanceof Ast.ThisCall) {
            List<Ast.Expr> args = new ArrayList<>();
            for (Ast.Expr a : ((Ast.ThisCall) s).args) args.add(expr(a));
            return new Ast.ThisCall(s.token, args);
        }
        if (s instanceof Ast.ForEach) {
            Ast.ForEach f = (Ast.ForEach) s;
            Ast.ForEach out = new Ast.ForEach(s.token, f.name, type(f.elemType),
                    expr(f.source), stmt(f.body));
            out.arraySource = f.arraySource;
            return out;
        }
        return s;
    }

    public Ast.Expr expr(Ast.Expr e) {
        if (e == null) return null;
        if (e instanceof Ast.Literal) return e;
        if (e instanceof Ast.Var) {
            Ast.Var v = (Ast.Var) e;
            String renamed = className(v.name);
            Ast.Var out = renamed.equals(v.name) ? v : new Ast.Var(v.token, renamed);
            out.staticImportOwner = v.staticImportOwner;
            return out;
        }
        if (e instanceof Ast.This || e instanceof Ast.Super) return e;
        if (e instanceof Ast.Binary) {
            Ast.Binary b = (Ast.Binary) e;
            return new Ast.Binary(expr(b.left), b.op, expr(b.right));
        }
        if (e instanceof Ast.Unary) {
            Ast.Unary u = (Ast.Unary) e;
            return new Ast.Unary(u.op, expr(u.operand));
        }
        if (e instanceof Ast.Assign) {
            Ast.Assign a = (Ast.Assign) e;
            return new Ast.Assign(expr(a.target), a.op, expr(a.value));
        }
        if (e instanceof Ast.Call) {
            Ast.Call c = (Ast.Call) e;
            List<Ast.Expr> args = new ArrayList<>();
            for (Ast.Expr a : c.args) args.add(expr(a));
            List<ZType> typeArgs = new ArrayList<>();
            for (ZType t : c.typeArgs) typeArgs.add(type(t));
            Ast.Call out = new Ast.Call(expr(c.callee), c.token, args, typeArgs);
            out.varargsPack = c.varargsPack;
            out.varargsElemType = c.varargsElemType;
            out.varargsFixed = c.varargsFixed;
            out.staticImportOwner = c.staticImportOwner;
            return out;
        }
        if (e instanceof Ast.FieldAccess) {
            Ast.FieldAccess f = (Ast.FieldAccess) e;
            return new Ast.FieldAccess(expr(f.object), f.name, f.token);
        }
        if (e instanceof Ast.New) {
            Ast.New n = (Ast.New) e;
            List<Ast.Expr> args = new ArrayList<>();
            for (Ast.Expr a : n.args) args.add(expr(a));
            List<ZType> typeArgs = new ArrayList<>();
            for (ZType t : n.typeArgs) typeArgs.add(type(t));
            Ast.New out = new Ast.New(n.token, className(n.className), args, typeArgs, n.diamond);
            out.enclosingInstance = expr(n.enclosingInstance);
            out.anonymousBody = n.anonymousBody;
            return out;
        }
        if (e instanceof Ast.Cast) {
            Ast.Cast c = (Ast.Cast) e;
            return new Ast.Cast(c.token, type(c.type), expr(c.value));
        }
        if (e instanceof Ast.Ternary) {
            Ast.Ternary t = (Ast.Ternary) e;
            return new Ast.Ternary(t.token, expr(t.condition), expr(t.thenExpr), expr(t.elseExpr));
        }
        if (e instanceof Ast.Postfix) {
            Ast.Postfix p = (Ast.Postfix) e;
            return new Ast.Postfix(expr(p.target), p.op);
        }
        if (e instanceof Ast.ArrayNew) {
            Ast.ArrayNew a = (Ast.ArrayNew) e;
            return new Ast.ArrayNew(a.token, type(a.elementType), expr(a.size));
        }
        if (e instanceof Ast.ArrayInit) {
            Ast.ArrayInit a = (Ast.ArrayInit) e;
            List<Ast.Expr> items = new ArrayList<>();
            for (Ast.Expr item : a.elements) items.add(expr(item));
            return new Ast.ArrayInit(a.token, type(a.elementType), items);
        }
        if (e instanceof Ast.Index) {
            Ast.Index i = (Ast.Index) e;
            return new Ast.Index(i.token, expr(i.target), expr(i.index));
        }
        if (e instanceof Ast.ArrayLength) {
            Ast.ArrayLength a = (Ast.ArrayLength) e;
            return new Ast.ArrayLength(a.token, expr(a.target));
        }
        if (e instanceof Ast.Lambda) {
            Ast.Lambda l = (Ast.Lambda) e;
            List<Ast.Param> params = new ArrayList<>();
            for (Ast.Param p : l.params) params.add(param(p));
            Ast.Lambda out = new Ast.Lambda(l.token, params,
                    l.body == null ? null : expr(l.body),
                    l.block == null ? null : (Ast.Block) stmt(l.block));
            out.interfaceName = l.interfaceName;
            out.samName = l.samName;
            out.captured = l.captured;
            out.capturedTypes = l.capturedTypes;
            out.samParamTypes = l.samParamTypes;
            out.returnType = l.returnType;
            out.functionName = l.functionName;
            return out;
        }
        return e;
    }
}
