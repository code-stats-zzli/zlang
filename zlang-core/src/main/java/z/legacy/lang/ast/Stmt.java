package z.legacy.lang.ast;

import z.legacy.lang.sema.Type;

import java.util.List;

/** 语句 AST 体系。 */
public abstract class Stmt extends Node {
    protected Stmt(int line, int col) {
        super(line, col);
    }

    public abstract <R> R accept(StmtVisitor<R> visitor);

    public static final class VarDecl extends Stmt {
        public final String name;
        public final Type declType;
        public final Expr init;
        public int slot;

        public VarDecl(String name, Type declType, Expr init, int line, int col) {
            super(line, col);
            this.name = name;
            this.declType = declType;
            this.init = init;
        }

        public <R> R accept(StmtVisitor<R> v) { return v.visitVarDecl(this); }
    }

    /** target 只能是 VarRef 或 FieldAccess。 */
    public static final class Assign extends Stmt {
        public final Expr target;
        public final Expr value;

        public Assign(Expr target, Expr value, int line, int col) {
            super(line, col);
            this.target = target;
            this.value = value;
        }

        public <R> R accept(StmtVisitor<R> v) { return v.visitAssign(this); }
    }

    public static final class If extends Stmt {
        public final Expr cond;
        public final Stmt thenBranch;
        public final Stmt elseBranch;

        public If(Expr cond, Stmt thenBranch, Stmt elseBranch, int line, int col) {
            super(line, col);
            this.cond = cond;
            this.thenBranch = thenBranch;
            this.elseBranch = elseBranch;
        }

        public <R> R accept(StmtVisitor<R> v) { return v.visitIf(this); }
    }

    public static final class While extends Stmt {
        public final Expr cond;
        public final Stmt body;

        public While(Expr cond, Stmt body, int line, int col) {
            super(line, col);
            this.cond = cond;
            this.body = body;
        }

        public <R> R accept(StmtVisitor<R> v) { return v.visitWhile(this); }
    }

    /** value 为 null 表示无返回值。 */
    public static final class Return extends Stmt {
        public final Expr value;

        public Return(Expr value, int line, int col) {
            super(line, col);
            this.value = value;
        }

        public <R> R accept(StmtVisitor<R> v) { return v.visitReturn(this); }
    }

    /** 语义上只允许方法调用。 */
    public static final class ExprStmt extends Stmt {
        public final Expr expr;

        public ExprStmt(Expr expr, int line, int col) {
            super(line, col);
            this.expr = expr;
        }

        public <R> R accept(StmtVisitor<R> v) { return v.visitExprStmt(this); }
    }

    /** 内建 print 语句。 */
    public static final class PrintStmt extends Stmt {
        public final Expr expr;

        public PrintStmt(Expr expr, int line, int col) {
            super(line, col);
            this.expr = expr;
        }

        public <R> R accept(StmtVisitor<R> v) { return v.visitPrintStmt(this); }
    }

    public static final class Block extends Stmt {
        public final List<Stmt> statements;

        public Block(List<Stmt> statements, int line, int col) {
            super(line, col);
            this.statements = statements;
        }

        public <R> R accept(StmtVisitor<R> v) { return v.visitBlock(this); }
    }
}
