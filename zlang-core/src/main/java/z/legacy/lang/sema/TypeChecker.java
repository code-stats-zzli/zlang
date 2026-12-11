package z.legacy.lang.sema;

import z.legacy.compiler.ZCompileException;
import z.legacy.lang.ast.*;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 语义分析：建立类表/函数表、名字解析、类型检查、局部变量槽分配。
 * 结果直接写回 AST 节点的 type / kind / slot / ownerClass 字段，供代码生成使用。
 */
public final class TypeChecker implements ExprVisitor<Void>, StmtVisitor<Void> {

    private final Program program;
    private final Map<String, ClassDecl> classes = new LinkedHashMap<>();
    private final Map<String, FnDecl> functions = new LinkedHashMap<>();

    private FnDecl currentFn;
    private ClassDecl currentClass;
    private SymbolTable locals;
    private int nextSlot;
    private boolean hasReturn;

    public TypeChecker(Program program) {
        this.program = program;
    }

    public Map<String, ClassDecl> getClasses() { return classes; }
    public Map<String, FnDecl> getFunctions() { return functions; }

    public void check() {
        collectDeclarations();
        checkBodies();

        FnDecl main = functions.get("main");
        if (main == null) {
            throw new ZCompileException("缺少入口函数 fn main() { ... }");
        }
        if (!main.params.isEmpty() || !main.retType.isVoid()) {
            throw error("入口函数必须是 fn main() 且无返回值", main);
        }
    }

    // ---------------- 声明收集 ----------------

    private void collectDeclarations() {
        for (ClassDecl c : program.classes) {
            if (classes.containsKey(c.name)) throw error("类重复定义: " + c.name, c);
            if (functions.containsKey(c.name)) throw error("类名与函数名冲突: " + c.name, c);
            classes.put(c.name, c);
        }

        for (ClassDecl c : program.classes) {
            Set<String> fieldNames = new HashSet<>();
            int index = 0;
            for (FieldDecl f : c.fields) {
                if (!fieldNames.add(f.name)) throw error("字段重复定义: " + f.name, f);
                if (!validType(f.type)) throw error("非法字段类型: " + f.type, f);
                f.index = index++;
            }
            Set<String> methodNames = new HashSet<>();
            for (FnDecl m : c.methods) {
                if (!methodNames.add(m.name)) throw error("方法重复定义: " + m.name, m);
                checkSignature(m);
            }
        }

        for (FnDecl f : program.functions) {
            if (functions.containsKey(f.name)) throw error("函数重复定义: " + f.name, f);
            functions.put(f.name, f);
            checkSignature(f);
        }
    }

    private void checkSignature(FnDecl f) {
        if (!f.retType.isVoid() && !validType(f.retType)) {
            throw error("非法返回类型: " + f.retType, f);
        }
        Set<String> names = new HashSet<>();
        for (Param p : f.params) {
            if (!names.add(p.name)) throw error("参数重复声明: " + p.name, p);
            if (!validType(p.type)) throw error("非法参数类型: " + p.type, p);
        }
    }

    private boolean validType(Type t) {
        return t.isInt() || t.isBool() || (t.isClass() && classes.containsKey(t.className));
    }

    private void checkBodies() {
        for (FnDecl f : program.functions) {
            checkFunction(f);
        }
        for (ClassDecl c : program.classes) {
            for (FnDecl m : c.methods) {
                checkFunction(m);
            }
        }
    }

    private void checkFunction(FnDecl f) {
        currentFn = f;
        currentClass = f.isMethod ? classes.get(f.ownerClass) : null;
        locals = new SymbolTable(null);
        nextSlot = f.isMethod ? 1 : 0; // 类方法 slot 0 固定为 this
        hasReturn = false;

        for (Param p : f.params) {
            p.slot = nextSlot++;
            locals.define(p.name, p.type, p.slot);
        }
        f.body.accept(this);
        f.maxLocals = nextSlot;

        if (!f.retType.isVoid() && !hasReturn) {
            throw error("非 void 函数 " + f.name + " 缺少 return 语句", f);
        }
    }

    // ---------------- 表达式访问 ----------------

    @Override
    public Void visitIntLit(Expr.IntLit e) {
        e.type = Type.INT;
        return null;
    }

    @Override
    public Void visitBoolLit(Expr.BoolLit e) {
        e.type = Type.BOOL;
        return null;
    }

    @Override
    public Void visitThis(Expr.This e) {
        if (currentClass == null) {
            throw error("this 只能在类方法内使用", e);
        }
        e.type = Type.clazz(currentClass.name);
        return null;
    }

    @Override
    public Void visitVarRef(Expr.VarRef e) {
        SymbolTable.Binding binding = locals.resolve(e.name);
        if (binding != null) {
            e.kind = Expr.VarRef.Kind.LOCAL;
            e.slot = binding.slot;
            e.type = binding.type;
            return null;
        }
        if (currentClass != null) {
            FieldDecl field = currentClass.findField(e.name);
            if (field != null) {
                e.kind = Expr.VarRef.Kind.FIELD;
                e.ownerClass = currentClass.name;
                e.type = field.type;
                return null;
            }
        }
        throw error("未定义的变量: " + e.name, e);
    }

    @Override
    public Void visitFieldAccess(Expr.FieldAccess e) {
        e.object.accept(this);
        if (!e.object.type.isClass()) {
            throw error("字段访问的对象必须是类类型", e);
        }
        ClassDecl owner = classes.get(e.object.type.className);
        if (owner == null) {
            throw error("未知类: " + e.object.type.className, e);
        }
        FieldDecl field = owner.findField(e.field);
        if (field == null) {
            throw error("类 " + owner.name + " 没有字段 " + e.field, e);
        }
        e.ownerClass = owner.name;
        e.type = field.type;
        return null;
    }

    @Override
    public Void visitCall(Expr.Call e) {
        if (e.receiver != null) {
            e.receiver.accept(this);
            if (!e.receiver.type.isClass()) {
                throw error("方法调用的接收者必须是对象", e);
            }
        }

        FnDecl target;
        if (e.receiver != null) {
            ClassDecl owner = classes.get(e.receiver.type.className);
            target = owner.findMethod(e.name);
            if (target == null) throw error("类 " + owner.name + " 没有方法 " + e.name, e);
            e.kind = Expr.Call.Kind.METHOD;
            e.ownerClass = owner.name;
        } else if (currentClass != null && currentClass.findMethod(e.name) != null) {
            target = currentClass.findMethod(e.name);
            e.kind = Expr.Call.Kind.METHOD;
            e.ownerClass = currentClass.name; // 隐含 this
        } else {
            target = functions.get(e.name);
            if (target == null) throw error("未定义的函数或方法: " + e.name, e);
            e.kind = Expr.Call.Kind.FUNCTION;
        }

        if (e.args.size() != target.params.size()) {
            throw error("调用 " + e.name + " 参数数量不匹配: 期望 " + target.params.size()
                    + "，实际 " + e.args.size(), e);
        }
        for (int i = 0; i < e.args.size(); i++) {
            Expr arg = e.args.get(i);
            arg.accept(this);
            if (!arg.type.equals(target.params.get(i).type)) {
                throw error("调用 " + e.name + " 第 " + (i + 1) + " 个参数类型不匹配: 期望 "
                        + target.params.get(i).type + "，实际 " + arg.type, e);
            }
        }
        e.type = target.retType;
        return null;
    }

    @Override
    public Void visitNew(Expr.New e) {
        if (!classes.containsKey(e.className)) {
            throw error("未知类: " + e.className, e);
        }
        e.type = Type.clazz(e.className);
        return null;
    }

    @Override
    public Void visitBinary(Expr.Binary e) {
        e.left.accept(this);
        e.right.accept(this);
        Type l = e.left.type;
        Type r = e.right.type;

        switch (e.op) {
            case "+": case "-": case "*": case "/": case "%":
                require(l.isInt() && r.isInt(), "算术运算要求两个 int 操作数", e);
                e.type = Type.INT;
                break;
            case "<": case "<=": case ">": case ">=":
                require(l.isInt() && r.isInt(), "比较运算要求两个 int 操作数", e);
                e.type = Type.BOOL;
                break;
            case "==": case "!=":
                require(!l.isVoid() && !r.isVoid() && l.equals(r),
                        "==/!= 要求两边类型一致且非 void", e);
                e.type = Type.BOOL;
                break;
            case "&&": case "||":
                require(l.isBool() && r.isBool(), "逻辑运算要求两个 bool 操作数", e);
                e.type = Type.BOOL;
                break;
            default:
                throw error("未知运算符: " + e.op, e);
        }
        return null;
    }

    @Override
    public Void visitUnary(Expr.Unary e) {
        e.operand.accept(this);
        if ("!".equals(e.op)) {
            require(e.operand.type.isBool(), "! 要求 bool 操作数", e);
            e.type = Type.BOOL;
        } else if ("-".equals(e.op)) {
            require(e.operand.type.isInt(), "- 要求 int 操作数", e);
            e.type = Type.INT;
        } else {
            throw error("未知一元运算符: " + e.op, e);
        }
        return null;
    }

    // ---------------- 语句访问 ----------------

    @Override
    public Void visitVarDecl(Stmt.VarDecl s) {
        if (!validType(s.declType)) {
            throw error("非法变量类型: " + s.declType, s);
        }
        if (s.init != null) {
            s.init.accept(this);
            if (!s.init.type.equals(s.declType)) {
                throw error("变量 " + s.name + " 初始化类型不匹配: 期望 " + s.declType
                        + "，实际 " + s.init.type, s);
            }
        }
        s.slot = nextSlot++;
        locals.define(s.name, s.declType, s.slot);
        return null;
    }

    @Override
    public Void visitAssign(Stmt.Assign s) {
        s.target.accept(this);
        s.value.accept(this);
        if (!s.value.type.equals(s.target.type)) {
            throw error("赋值类型不匹配: 期望 " + s.target.type + "，实际 " + s.value.type, s);
        }
        return null;
    }

    @Override
    public Void visitIf(Stmt.If s) {
        s.cond.accept(this);
        require(s.cond.type.isBool(), "if 条件必须是 bool", s);
        s.thenBranch.accept(this);
        if (s.elseBranch != null) {
            s.elseBranch.accept(this);
        }
        return null;
    }

    @Override
    public Void visitWhile(Stmt.While s) {
        s.cond.accept(this);
        require(s.cond.type.isBool(), "while 条件必须是 bool", s);
        s.body.accept(this);
        return null;
    }

    @Override
    public Void visitReturn(Stmt.Return s) {
        if (currentFn.retType.isVoid()) {
            if (s.value != null) throw error("void 函数不能返回值", s);
        } else {
            if (s.value == null) throw error("非 void 函数必须返回值", s);
            s.value.accept(this);
            if (!s.value.type.equals(currentFn.retType)) {
                throw error("返回类型不匹配: 期望 " + currentFn.retType + "，实际 " + s.value.type, s);
            }
        }
        hasReturn = true;
        return null;
    }

    @Override
    public Void visitExprStmt(Stmt.ExprStmt s) {
        if (!(s.expr instanceof Expr.Call)) {
            throw error("表达式语句只允许方法调用", s);
        }
        s.expr.accept(this);
        return null;
    }

    @Override
    public Void visitPrintStmt(Stmt.PrintStmt s) {
        s.expr.accept(this);
        if (!s.expr.type.isInt() && !s.expr.type.isBool()) {
            throw error("print 只支持 int / bool，实际为 " + s.expr.type, s);
        }
        return null;
    }

    @Override
    public Void visitBlock(Stmt.Block s) {
        SymbolTable saved = locals;
        locals = locals.child();
        for (Stmt stmt : s.statements) {
            stmt.accept(this);
        }
        locals = saved;
        return null;
    }

    // ---------------- 辅助 ----------------

    private void require(boolean condition, String message, Node node) {
        if (!condition) throw error(message, node);
    }

    private ZCompileException error(String message, Node node) {
        return new ZCompileException(message, node.line, node.col);
    }
}
