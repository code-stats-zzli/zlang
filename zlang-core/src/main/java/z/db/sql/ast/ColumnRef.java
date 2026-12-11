package z.db.sql.ast;

import z.db.common.Row;
import z.db.common.Value;

/** 列引用。通过 Row 绑定的 Schema 做大小写不敏感的名字解析。 */
public final class ColumnRef implements Expression {
    private final String name;

    public ColumnRef(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }

    @Override
    public Value eval(Row row) {
        return Value.ofObject(row.get(name));
    }

    @Override
    public String toString() {
        return name;
    }
}
