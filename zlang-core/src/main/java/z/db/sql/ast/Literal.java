package z.db.sql.ast;

import z.db.common.Row;
import z.db.common.Value;

/** 字面量：与行无关的常量表达式。 */
public final class Literal implements Expression {
    private final Value value;

    public Literal(Value value) {
        this.value = value;
    }

    public Value value() {
        return value;
    }

    @Override
    public Value eval(Row row) {
        return value;
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
