package z.db.sql.ast;

import z.db.api.ResultSet;
import z.db.common.Column;
import z.db.sql.exec.ExecutionContext;
import z.db.sql.exec.Executor;

import java.util.List;

/** CREATE TABLE name (col type [PRIMARY KEY], ...)。 */
public final class CreateTableStmt implements Statement {
    private final String tableName;
    private final List<Column> columns;

    public CreateTableStmt(String tableName, List<Column> columns) {
        this.tableName = tableName;
        this.columns = columns;
    }

    public String tableName() {
        return tableName;
    }

    public List<Column> columns() {
        return columns;
    }

    @Override
    public ResultSet accept(Executor executor, ExecutionContext context) {
        return executor.execute(this, context);
    }
}
