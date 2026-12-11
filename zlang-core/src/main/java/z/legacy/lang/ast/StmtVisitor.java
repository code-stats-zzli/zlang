package z.legacy.lang.ast;

/** 语句访问者。 */
public interface StmtVisitor<R> {
    R visitVarDecl(Stmt.VarDecl s);
    R visitAssign(Stmt.Assign s);
    R visitIf(Stmt.If s);
    R visitWhile(Stmt.While s);
    R visitReturn(Stmt.Return s);
    R visitExprStmt(Stmt.ExprStmt s);
    R visitPrintStmt(Stmt.PrintStmt s);
    R visitBlock(Stmt.Block s);
}
