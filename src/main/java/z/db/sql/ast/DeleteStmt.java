package z.db.sql.ast;

import z.db.api.ResultSet;
import z.db.sql.exec.ExecutionContext;
import z.db.sql.exec.Executor;

/** DELETE FROM name [WHERE expr]。 */
public final class DeleteStmt implements Statement {
    private final String tableName;
    private final Expression where;

    public DeleteStmt(String tableName, Expression where) {
        this.tableName = tableName;
        this.where = where;
    }

    public String tableName() {
        return tableName;
    }

    public Expression where() {
        return where;
    }

    @Override
    public ResultSet accept(Executor executor, ExecutionContext context) {
        return executor.execute(this, context);
    }
}
