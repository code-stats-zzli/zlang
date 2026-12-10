package z.legacy.lang.ast;

/** 表达式访问者：类型检查与代码生成分别实现此接口。 */
public interface ExprVisitor<R> {
    R visitIntLit(Expr.IntLit e);
    R visitBoolLit(Expr.BoolLit e);
    R visitThis(Expr.This e);
    R visitVarRef(Expr.VarRef e);
    R visitFieldAccess(Expr.FieldAccess e);
    R visitCall(Expr.Call e);
    R visitNew(Expr.New e);
    R visitBinary(Expr.Binary e);
    R visitUnary(Expr.Unary e);
}
