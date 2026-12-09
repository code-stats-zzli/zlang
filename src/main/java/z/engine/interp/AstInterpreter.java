package z.engine.interp;

import z.lang.ast.Expr;
import z.lang.ast.ExprVisitor;
import z.lang.ast.FnDecl;
import z.lang.ast.Stmt;
import z.lang.ast.StmtVisitor;
import z.lang.sema.Type;
import z.engine.rt.AstClass;
import z.engine.rt.SourceRuntime;
import z.runtime.vm.ZObject;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;

/**
 * 源码直跑解释器：在类型检查后的 AST 上执行，slot / 方法归属等决策全部复用语义分析结果。
 * 与字节码 VM 共享 Heap / ZObject / MarkSweepGC，因此两种执行模式的对象语义一致。
 */
public final class AstInterpreter implements ExprVisitor<Object>, StmtVisitor<Void> {
    private static final Object VOID = new Object();
    private static final int MAX_CALL_DEPTH = 512;

    private final SourceRuntime runtime;
    private final Consumer<String> output;
    private final Deque<InterpFrame> frames = new ArrayDeque<>();
    private final Deque<Object> evalRoots = new ArrayDeque<>();
    private InterpFrame frame;
    private int maxCallDepth;

    public AstInterpreter(SourceRuntime runtime, Consumer<String> output) {
        this.runtime = runtime;
        this.output = output;
        runtime.setRootSources(() -> frames, () -> evalRoots);
    }

    public Object runMain() {
        return callFunction("main", new Object[0]);
    }

    public Object callFunction(String name, Object[] args) {
        FnDecl fn = runtime.sema().getFunctions().get(name);
        if (fn == null) throw new IllegalArgumentException("未定义的顶层函数: " + name);
        return invoke(fn, args, null);
    }

    public int maxCallDepth() { return maxCallDepth; }

    private Object invoke(FnDecl fn, Object[] args, ZObject receiver) {
        if (frames.size() >= MAX_CALL_DEPTH) {
            throw new IllegalStateException("源码解释调用栈溢出: " + fn.name);
        }
        Object[] callArgs = fn.isMethod ? new Object[args.length + 1] : args;
        if (fn.isMethod) {
            callArgs[0] = receiver;
            System.arraycopy(args, 0, callArgs, 1, args.length);
        }
        InterpFrame next = new InterpFrame(fn.name, fn.maxLocals, fn.isMethod, callArgs);
        InterpFrame saved = frame;
        frame = next;
        frames.push(next);
        maxCallDepth = Math.max(maxCallDepth, frames.size());
        try {
            fn.body.accept(this);
            return VOID;
        } catch (ReturnSignal signal) {
            return signal.value == VOID ? null : signal.value;
        } finally {
            frames.pop();
            frame = saved;
        }
    }

    /** 表达式求值：结果登记为临时 GC 根，直到所在语句执行结束。 */
    private Object eval(Expr expr) {
        Object value = expr.accept(this);
        evalRoots.addLast(value);
        return value;
    }

    /** 语句执行：语句结束后清理临时表达式根。 */
    private void exec(Stmt stmt) {
        try {
            stmt.accept(this);
        } finally {
            evalRoots.clear();
        }
    }

    // ---------------- 语句 ----------------

    @Override
    public Void visitVarDecl(Stmt.VarDecl s) {
        Object value = s.init == null ? SourceRuntime.defaultValue(s.declType) : eval(s.init);
        frame.locals[s.slot] = value;
        return null;
    }

    @Override
    public Void visitAssign(Stmt.Assign s) {
        Object value = eval(s.value);
        if (s.target instanceof Expr.VarRef) {
            Expr.VarRef ref = (Expr.VarRef) s.target;
            if (ref.kind == Expr.VarRef.Kind.LOCAL) {
                frame.locals[ref.slot] = value;
            } else {
                ZObject self = (ZObject) frame.locals[0];
                int offset = runtime.astClass(ref.ownerClass).fieldOffset(ref.name);
                self.fields[offset] = value;
            }
            return null;
        }
        if (s.target instanceof Expr.FieldAccess) {
            Expr.FieldAccess access = (Expr.FieldAccess) s.target;
            ZObject receiver = (ZObject) eval(access.object);
            int offset = runtime.astClass(access.ownerClass).fieldOffset(access.field);
            receiver.fields[offset] = value;
            return null;
        }
        throw new IllegalStateException("不支持的赋值目标: " + s.target.getClass().getSimpleName());
    }

    @Override
    public Void visitIf(Stmt.If s) {
        if (asInt(eval(s.cond)) != 0) {
            exec(s.thenBranch);
        } else if (s.elseBranch != null) {
            exec(s.elseBranch);
        }
        return null;
    }

    @Override
    public Void visitWhile(Stmt.While s) {
        while (asInt(eval(s.cond)) != 0) {
            evalRoots.clear();
            exec(s.body);
        }
        return null;
    }

    @Override
    public Void visitReturn(Stmt.Return s) {
        throw new ReturnSignal(s.value == null ? VOID : eval(s.value));
    }

    @Override
    public Void visitExprStmt(Stmt.ExprStmt s) {
        eval(s.expr);
        return null;
    }

    @Override
    public Void visitPrintStmt(Stmt.PrintStmt s) {
        Object value = eval(s.expr);
        output.accept(s.expr.type.isBool()
                ? (asInt(value) != 0 ? "true" : "false")
                : String.valueOf(asInt(value)));
        return null;
    }

    @Override
    public Void visitBlock(Stmt.Block s) {
        for (Stmt statement : s.statements) exec(statement);
        return null;
    }

    // ---------------- 表达式 ----------------

    @Override
    public Object visitIntLit(Expr.IntLit e) {
        return Integer.valueOf(e.value);
    }

    @Override
    public Object visitBoolLit(Expr.BoolLit e) {
        return Integer.valueOf(e.value ? 1 : 0);
    }

    @Override
    public Object visitThis(Expr.This e) {
        return frame.locals[0];
    }

    @Override
    public Object visitVarRef(Expr.VarRef e) {
        Object value = e.kind == Expr.VarRef.Kind.LOCAL
                ? frame.locals[e.slot]
                : ((ZObject) frame.locals[0]).fields[runtime.astClass(e.ownerClass).fieldOffset(e.name)];
        return coerce(value, e.type);
    }

    @Override
    public Object visitFieldAccess(Expr.FieldAccess e) {
        ZObject receiver = (ZObject) eval(e.object);
        int offset = runtime.astClass(e.ownerClass).fieldOffset(e.field);
        return coerce(receiver.fields[offset], e.type);
    }

    @Override
    public Object visitBinary(Expr.Binary e) {
        if ("&&".equals(e.op)) {
            if (asInt(eval(e.left)) == 0) return Integer.valueOf(0);
            return Integer.valueOf(asInt(eval(e.right)) != 0 ? 1 : 0);
        }
        if ("||".equals(e.op)) {
            if (asInt(eval(e.left)) != 0) return Integer.valueOf(1);
            return Integer.valueOf(asInt(eval(e.right)) != 0 ? 1 : 0);
        }

        Object left = eval(e.left);
        Object right = eval(e.right);
        switch (e.op) {
            case "+": return Integer.valueOf(asInt(left) + asInt(right));
            case "-": return Integer.valueOf(asInt(left) - asInt(right));
            case "*": return Integer.valueOf(asInt(left) * asInt(right));
            case "/": return Integer.valueOf(asInt(left) / asInt(right));
            case "%": return Integer.valueOf(asInt(left) % asInt(right));
            case "<": return bool(asInt(left) < asInt(right));
            case "<=": return bool(asInt(left) <= asInt(right));
            case ">": return bool(asInt(left) > asInt(right));
            case ">=": return bool(asInt(left) >= asInt(right));
            case "==": return bool(valueEquals(left, right));
            case "!=": return bool(!valueEquals(left, right));
            default: throw new IllegalStateException("未知二元运算符: " + e.op);
        }
    }

    @Override
    public Object visitUnary(Expr.Unary e) {
        if ("!".equals(e.op)) return bool(asInt(eval(e.operand)) == 0);
        if ("-".equals(e.op)) return Integer.valueOf(-asInt(eval(e.operand)));
        throw new IllegalStateException("未知一元运算符: " + e.op);
    }

    @Override
    public Object visitNew(Expr.New e) {
        return runtime.newObject(e.className);
    }

    @Override
    public Object visitCall(Expr.Call e) {
        // 与字节码调用约定一致：先求值接收者，再求值实参。
        ZObject receiver = null;
        if (e.kind == Expr.Call.Kind.METHOD && e.receiver != null) {
            receiver = (ZObject) eval(e.receiver);
        }
        Object[] args = new Object[e.args.size()];
        for (int i = 0; i < args.length; i++) args[i] = eval(e.args.get(i));

        if (e.kind == Expr.Call.Kind.METHOD) {
            if (receiver == null) receiver = (ZObject) frame.locals[0];
            AstClass owner = runtime.astClass(receiver.cls.name);
            return invoke(owner.method(e.name), args, receiver);
        }
        FnDecl function = runtime.sema().getFunctions().get(e.name);
        if (function == null) throw new IllegalStateException("未知函数: " + e.name);
        return invoke(function, args, null);
    }

    private static Object coerce(Object value, Type type) {
        return (type.isInt() || type.isBool()) && value == null ? Integer.valueOf(0) : value;
    }

    private static int asInt(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }

    private static Object bool(boolean condition) {
        return Integer.valueOf(condition ? 1 : 0);
    }

    private static boolean valueEquals(Object a, Object b) {
        if (a == null || b == null) return a == b;
        if (a instanceof Number && b instanceof Number) {
            return ((Number) a).intValue() == ((Number) b).intValue();
        }
        return a.equals(b);
    }
}
