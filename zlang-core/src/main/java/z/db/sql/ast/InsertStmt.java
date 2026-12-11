package z.db.sql.ast;

import z.db.api.ResultSet;
import z.db.common.Value;
import z.db.sql.exec.ExecutionContext;
import z.db.sql.exec.Executor;

import java.util.List;

/** INSERT INTO name VALUES (v, ...)，值的顺序与建表时列的顺序一致。 */
public final class InsertStmt implements Statement {
    private final String tableName;
    private final List<Value> values;

    public InsertStmt(String tableName, List<Value> values) {
        this.tableName = tableName;
        this.values = values;
    }

    public String tableName() {
        return tableName;
    }

    public List<Value> values() {
        return values;
    }

    @Override
    public ResultSet accept(Executor executor, ExecutionContext context) {
        return executor.execute(this, context);
    }
}
