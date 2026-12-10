package z.legacy.lang.ast;

import z.legacy.lang.sema.Type;

import java.util.List;

/**
 * 表达式 AST 体系。
 * 借鉴 omni-dev 表达式框架的 ExpressionNode + accept(visitor) 设计：
 * 语法树只负责结构，类型检查与代码生成通过访问者分离。
 */
public abstract class Expr extends Node {
    /** 由 TypeChecker 标注的静态类型 */
    public Type type;

    protected Expr(int line, int col) {
        super(line, col);
    }

    public abstract <R> R accept(ExprVisitor<R> visitor);

    public static final class IntLit extends Expr {
        public final int value;

        public IntLit(int value, int line, int col) {
            super(line, col);
            this.value = value;
        }

        public <R> R accept(ExprVisitor<R> v) { return v.visitIntLit(this); }
    }

    public static final class BoolLit extends Expr {
        public final boolean value;

        public BoolLit(boolean value, int line, int col) {
            super(line, col);
            this.value = value;
        }

        public <R> R accept(ExprVisitor<R> v) { return v.visitBoolLit(this); }
    }

    public static final class This extends Expr {
        public This(int line, int col) {
            super(line, col);
        }

        public <R> R accept(ExprVisitor<R> v) { return v.visitThis(this); }
    }

    /** 裸标识符：语义阶段解析为局部变量或当前类的隐含字段。 */
    public static final class VarRef extends Expr {
        public final String name;
        public enum Kind { LOCAL, FIELD }
        public Kind kind;
        public int slot;
        public String ownerClass;

        public VarRef(String name, int line, int col) {
            super(line, col);
            this.name = name;
        }

        public <R> R accept(ExprVisitor<R> v) { return v.visitVarRef(this); }
    }

    public static final class FieldAccess extends Expr {
        public final Expr object;
        public final String field;
        public String ownerClass;

        public FieldAccess(Expr object, String field, int line, int col) {
            super(line, col);
            this.object = object;
            this.field = field;
        }

        public <R> R accept(ExprVisitor<R> v) { return v.visitFieldAccess(this); }
    }

    /** receiver 为 null 表示顶层函数或当前类方法；否则为实例方法。 */
    public static final class Call extends Expr {
        public final Expr receiver;
        public final String name;
        public final List<Expr> args;
        public enum Kind { FUNCTION, METHOD }
        public Kind kind;
        public String ownerClass;

        public Call(Expr receiver, String name, List<Expr> args, int line, int col) {
            super(line, col);
            this.receiver = receiver;
            this.name = name;
            this.args = args;
        }

        public <R> R accept(ExprVisitor<R> v) { return v.visitCall(this); }
    }

    public static final class New extends Expr {
        public final String className;

        public New(String className, int line, int col) {
            super(line, col);
            this.className = className;
        }

        public <R> R accept(ExprVisitor<R> v) { return v.visitNew(this); }
    }

    public static final class Binary extends Expr {
        public final Expr left;
        public final Expr right;
        public final String op;

        public Binary(Expr left, String op, Expr right, int line, int col) {
            super(line, col);
            this.left = left;
            this.op = op;
            this.right = right;
        }

        public <R> R accept(ExprVisitor<R> v) { return v.visitBinary(this); }
    }

    public static final class Unary extends Expr {
        public final String op;
        public final Expr operand;

        public Unary(String op, Expr operand, int line, int col) {
            super(line, col);
            this.op = op;
            this.operand = operand;
        }

        public <R> R accept(ExprVisitor<R> v) { return v.visitUnary(this); }
    }
}
