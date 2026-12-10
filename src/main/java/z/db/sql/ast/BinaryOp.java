package z.db.sql.ast;

import z.db.common.Row;
import z.db.common.Value;
import z.db.common.ZdbException;

/** 二元运算：AND / OR / = / <> / < / > / <= / >=。AND 与 OR 短路求值。 */
public final class BinaryOp implements Expression {
    public enum Op {
        AND, OR, EQ, NE, LT, GT, LE, GE
    }

    private final Op op;
    private final Expression left;
    private final Expression right;

    public BinaryOp(Op op, Expression left, Expression right) {
        this.op = op;
        this.left = left;
        this.right = right;
    }

    public Op op() {
        return op;
    }

    public Expression left() {
        return left;
    }

    public Expression right() {
        return right;
    }

    @Override
    public Value eval(Row row) {
        switch (op) {
            case AND:
                return Value.ofBoolean(left.eval(row).asBoolean() && right.eval(row).asBoolean());
            case OR:
                return Value.ofBoolean(left.eval(row).asBoolean() || right.eval(row).asBoolean());
            default:
                int c = left.eval(row).compareTo(right.eval(row));
                switch (op) {
                    case EQ:
                        return Value.ofBoolean(c == 0);
                    case NE:
                        return Value.ofBoolean(c != 0);
                    case LT:
                        return Value.ofBoolean(c < 0);
                    case GT:
                        return Value.ofBoolean(c > 0);
                    case LE:
                        return Value.ofBoolean(c <= 0);
                    case GE:
                        return Value.ofBoolean(c >= 0);
                    default:
                        throw new ZdbException("未知运算符: " + op);
                }
        }
    }

    @Override
    public String toString() {
        return "(" + left + " " + op + " " + right + ")";
    }
}
