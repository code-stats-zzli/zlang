package z.compiler.codegen;

import z.lang.ast.*;
import z.compiler.format.ClassInfo;
import z.compiler.format.FieldInfo;
import z.compiler.format.MethodInfo;
import z.compiler.format.Opcode;
import z.lang.sema.Type;
import z.lang.sema.TypeChecker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * AST -> 栈式字节码。
 * 表达式后序遍历，子表达式结果留在操作数栈；控制流用 Label + 回填。
 */
public final class CodeGenerator implements ExprVisitor<Void>, StmtVisitor<Void> {

    private final ConstantPool cp = new ConstantPool();
    private final TypeChecker sema;
    private CodeEmitter emitter;
    private FnDecl currentFn;

    public CodeGenerator(TypeChecker sema) {
        this.sema = sema;
    }

    public ZbcProgram generate() {
        List<ClassInfo> classInfos = new ArrayList<>();
        for (ClassDecl c : sema.getClasses().values()) {
            List<FieldInfo> fields = new ArrayList<>();
            for (FieldDecl f : c.fields) {
                fields.add(new FieldInfo(cp.utf8(f.name), cp.utf8(f.type.toString()), false));
            }
            List<MethodInfo> methods = new ArrayList<>();
            for (FnDecl m : c.methods) {
                methods.add(compileMethod(m));
            }
            classInfos.add(new ClassInfo(cp.utf8(c.name), fields, methods));
        }

        List<MethodInfo> functions = new ArrayList<>();
        for (FnDecl f : sema.getFunctions().values()) {
            functions.add(compileMethod(f));
        }

        int entry = cp.funcRef("main", "void", Collections.<String>emptyList());
        return new ZbcProgram(cp, classInfos, functions, entry);
    }

    private MethodInfo compileMethod(FnDecl f) {
        emitter = new CodeEmitter();
        currentFn = f;
        f.body.accept(this);

        // 兜底返回：非 void 函数即使存在路径遗漏，也不会执行到字节码末尾。
        if (f.retType.isVoid()) {
            emitter.emit(Opcode.RETURN);
        } else if (f.retType.isReference()) {
            emitter.emit(Opcode.ICONST_0);
            emitter.emit(Opcode.ARETURN);
        } else {
            emitter.emit(Opcode.ICONST_0);
            emitter.emit(Opcode.IRETURN);
        }

        int[] paramTypes = new int[f.params.size()];
        for (int i = 0; i < paramTypes.length; i++) {
            paramTypes[i] = cp.utf8(f.params.get(i).type.toString());
        }
        String debugName = (f.ownerClass == null ? "" : f.ownerClass + ".") + f.name;
        return new MethodInfo(cp.utf8(f.name), cp.utf8(f.retType.toString()), paramTypes,
                emitter.maxStack(), Math.max(f.maxLocals, f.params.size() + (f.isMethod ? 1 : 0)),
                emitter.finish(), !f.isMethod, debugName);
    }

    // ---------------- 表达式 ----------------

    @Override
    public Void visitIntLit(Expr.IntLit e) {
        int v = e.value;
        if (v >= 0 && v <= 5) {
            emitter.emit(Opcode.ICONST_0 + v);
        } else if (v >= -128 && v <= 127) {
            emitter.emitI8(Opcode.BIPUSH, v);
        } else {
            emitter.emitU16(Opcode.LDC, cp.intConst(v));
        }
        return null;
    }

    @Override
    public Void visitBoolLit(Expr.BoolLit e) {
        emitter.emit(e.value ? Opcode.ICONST_1 : Opcode.ICONST_0);
        return null;
    }

    @Override
    public Void visitThis(Expr.This e) {
        emitter.emitU8(Opcode.ALOAD, 0);
        return null;
    }

    @Override
    public Void visitVarRef(Expr.VarRef e) {
        if (e.kind == Expr.VarRef.Kind.LOCAL) {
            emitter.emitU8(e.type.isReference() ? Opcode.ALOAD : Opcode.ILOAD, e.slot);
        } else {
            emitter.emitU8(Opcode.ALOAD, 0); // 隐含 this
            emitter.emitU16(Opcode.GETFIELD, fieldRef(e.ownerClass, e.name, e.type));
        }
        return null;
    }

    @Override
    public Void visitFieldAccess(Expr.FieldAccess e) {
        e.object.accept(this);
        emitter.emitU16(Opcode.GETFIELD, fieldRef(e.ownerClass, e.field, e.type));
        return null;
    }

    @Override
    public Void visitCall(Expr.Call e) {
        if (e.kind == Expr.Call.Kind.METHOD) {
            if (e.receiver != null) {
                e.receiver.accept(this);
            } else {
                emitter.emitU8(Opcode.ALOAD, 0); // 类方法内隐含 this
            }
            for (Expr arg : e.args) arg.accept(this);
            int ref = cp.methodRef(e.ownerClass, e.name, e.type.toString(), typeNames(e.args));
            emitter.emitCall(Opcode.CALLVIRT, ref, e.args.size(), !e.type.isVoid());
        } else {
            for (Expr arg : e.args) arg.accept(this);
            int ref = cp.funcRef(e.name, e.type.toString(), typeNames(e.args));
            emitter.emitCall(Opcode.CALL, ref, e.args.size(), !e.type.isVoid());
        }
        return null;
    }

    @Override
    public Void visitNew(Expr.New e) {
        emitter.emitU16(Opcode.NEW, cp.clazz(e.className));
        return null;
    }

    @Override
    public Void visitBinary(Expr.Binary e) {
        switch (e.op) {
            case "&&":
                genShortCircuitAnd(e);
                return null;
            case "||":
                genShortCircuitOr(e);
                return null;
            case "<": case "<=": case ">": case ">=": case "==": case "!=":
                genCompare(e);
                return null;
            default:
                break;
        }

        e.left.accept(this);
        e.right.accept(this);
        switch (e.op) {
            case "+": emitter.emit(Opcode.IADD); break;
            case "-": emitter.emit(Opcode.ISUB); break;
            case "*": emitter.emit(Opcode.IMUL); break;
            case "/": emitter.emit(Opcode.IDIV); break;
            case "%": emitter.emit(Opcode.IREM); break;
            default: throw new IllegalStateException("未知二元运算: " + e.op);
        }
        return null;
    }

    @Override
    public Void visitUnary(Expr.Unary e) {
        e.operand.accept(this);
        if ("-".equals(e.op)) {
            emitter.emit(Opcode.INEG);
        } else if ("!".equals(e.op)) {
            int base = emitter.stackDepth() - 1;
            Label zero = new Label();
            Label end = new Label();
            emitter.emitJump(Opcode.IFEQ, zero);
            emitter.emit(Opcode.ICONST_0);
            emitter.emitJump(Opcode.GOTO, end);
            emitter.bind(zero);
            emitter.emit(Opcode.ICONST_1);
            emitter.bind(end);
            emitter.setStackDepth(base + 1);
        }
        return null;
    }

    private void genShortCircuitAnd(Expr.Binary e) {
        int base = emitter.stackDepth();
        Label falseLabel = new Label();
        Label end = new Label();
        e.left.accept(this);
        emitter.emitJump(Opcode.IFEQ, falseLabel);
        e.right.accept(this);
        emitter.emitJump(Opcode.IFEQ, falseLabel);
        emitter.emit(Opcode.ICONST_1);
        emitter.emitJump(Opcode.GOTO, end);
        emitter.bind(falseLabel);
        emitter.emit(Opcode.ICONST_0);
        emitter.bind(end);
        emitter.setStackDepth(base + 1);
    }

    private void genShortCircuitOr(Expr.Binary e) {
        int base = emitter.stackDepth();
        Label trueLabel = new Label();
        Label end = new Label();
        e.left.accept(this);
        emitter.emitJump(Opcode.IFNE, trueLabel);
        e.right.accept(this);
        emitter.emitJump(Opcode.IFNE, trueLabel);
        emitter.emit(Opcode.ICONST_0);
        emitter.emitJump(Opcode.GOTO, end);
        emitter.bind(trueLabel);
        emitter.emit(Opcode.ICONST_1);
        emitter.bind(end);
        emitter.setStackDepth(base + 1);
    }

    /** 比较运算生成布尔结果：条件成立压 1，否则压 0。 */
    private void genCompare(Expr.Binary e) {
        int base = emitter.stackDepth();
        Label falseLabel = new Label();
        Label end = new Label();
        e.left.accept(this);
        e.right.accept(this);
        emitter.emitJump(oppositeJump(e.op), falseLabel);
        emitter.emit(Opcode.ICONST_1);
        emitter.emitJump(Opcode.GOTO, end);
        emitter.bind(falseLabel);
        emitter.emit(Opcode.ICONST_0);
        emitter.bind(end);
        emitter.setStackDepth(base + 1);
    }

    private static int oppositeJump(String op) {
        switch (op) {
            case "==": return Opcode.IF_ICMPNE;
            case "!=": return Opcode.IF_ICMPEQ;
            case "<":  return Opcode.IF_ICMPGE;
            case "<=": return Opcode.IF_ICMPGT;
            case ">":  return Opcode.IF_ICMPLE;
            case ">=": return Opcode.IF_ICMPLT;
            default: throw new IllegalArgumentException(op);
        }
    }

    // ---------------- 语句 ----------------

    @Override
    public Void visitVarDecl(Stmt.VarDecl s) {
        if (s.init != null) {
            s.init.accept(this);
        } else {
            emitter.emit(Opcode.ICONST_0); // 零值：int/bool 为 0，引用由 VM 的 astore 归一为 null
        }
        emitter.emitU8(s.declType.isReference() ? Opcode.ASTORE : Opcode.ISTORE, s.slot);
        resetStack();
        return null;
    }

    @Override
    public Void visitAssign(Stmt.Assign s) {
        if (s.target instanceof Expr.VarRef) {
            Expr.VarRef v = (Expr.VarRef) s.target;
            if (v.kind == Expr.VarRef.Kind.LOCAL) {
                s.value.accept(this);
                emitter.emitU8(v.type.isReference() ? Opcode.ASTORE : Opcode.ISTORE, v.slot);
            } else {
                emitter.emitU8(Opcode.ALOAD, 0);
                s.value.accept(this);
                emitter.emitU16(Opcode.PUTFIELD, fieldRef(v.ownerClass, v.name, v.type));
            }
        } else if (s.target instanceof Expr.FieldAccess) {
            Expr.FieldAccess fa = (Expr.FieldAccess) s.target;
            fa.object.accept(this);
            s.value.accept(this);
            emitter.emitU16(Opcode.PUTFIELD, fieldRef(fa.ownerClass, fa.field, fa.type));
        } else {
            throw new IllegalStateException("非法赋值目标");
        }
        resetStack();
        return null;
    }

    @Override
    public Void visitIf(Stmt.If s) {
        Label elseLabel = new Label();
        Label endLabel = new Label();
        s.cond.accept(this);
        emitter.emitJump(Opcode.IFEQ, s.elseBranch != null ? elseLabel : endLabel);
        s.thenBranch.accept(this);
        if (s.elseBranch != null) {
            emitter.emitJump(Opcode.GOTO, endLabel);
            emitter.bind(elseLabel);
            s.elseBranch.accept(this);
        }
        emitter.bind(endLabel);
        resetStack();
        return null;
    }

    @Override
    public Void visitWhile(Stmt.While s) {
        Label start = new Label();
        Label end = new Label();
        emitter.bind(start);
        s.cond.accept(this);
        emitter.emitJump(Opcode.IFEQ, end);
        s.body.accept(this);
        emitter.emitJump(Opcode.GOTO, start);
        emitter.bind(end);
        resetStack();
        return null;
    }

    @Override
    public Void visitReturn(Stmt.Return s) {
        if (s.value != null) {
            s.value.accept(this);
            emitter.emit(currentFn.retType.isReference() ? Opcode.ARETURN : Opcode.IRETURN);
        } else {
            emitter.emit(Opcode.RETURN);
        }
        resetStack();
        return null;
    }

    @Override
    public Void visitExprStmt(Stmt.ExprStmt s) {
        s.expr.accept(this);
        if (!s.expr.type.isVoid()) {
            emitter.emit(Opcode.POP); // 丢弃被调用者的返回值
        }
        resetStack();
        return null;
    }

    @Override
    public Void visitPrintStmt(Stmt.PrintStmt s) {
        s.expr.accept(this);
        emitter.emit(s.expr.type.isBool() ? Opcode.PRINT_BOOL : Opcode.PRINT_INT);
        resetStack();
        return null;
    }

    @Override
    public Void visitBlock(Stmt.Block s) {
        for (Stmt stmt : s.statements) {
            stmt.accept(this);
        }
        resetStack();
        return null;
    }

    // ---------------- 辅助 ----------------

    private void resetStack() {
        emitter.setStackDepth(0);
    }

    private int fieldRef(String owner, String name, Type type) {
        return cp.fieldRef(owner, name, type.toString());
    }

    private static List<String> typeNames(List<Expr> args) {
        List<String> names = new ArrayList<>();
        for (Expr arg : args) names.add(arg.type.toString());
        return names;
    }
}
