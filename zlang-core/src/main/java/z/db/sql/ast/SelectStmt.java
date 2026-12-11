package z.db.sql.ast;

import z.db.api.ResultSet;
import z.db.sql.exec.ExecutionContext;
import z.db.sql.exec.Executor;

import java.util.List;

/**
 * SELECT [ * | col, ... | COUNT(*) ] FROM name [WHERE expr]。
 *
 * <p>columns 为空表示 SELECT *；aggregate 非 null 时忽略 columns，只输出一行聚合结果。
 * 0.1.0 只支持 COUNT，不支持 GROUP BY / DISTINCT / ORDER BY。</p>
 */
public final class SelectStmt implements Statement {
    private final List<String> columns;
    private final String tableName;
    private final Expression where;
    private final String aggregate;
    private final String aggregateArg;

    public SelectStmt(List<String> columns, String tableName, Expression where,
                      String aggregate, String aggregateArg) {
        this.columns = columns;
        this.tableName = tableName;
        this.where = where;
        this.aggregate = aggregate;
        this.aggregateArg = aggregateArg;
    }

    public List<String> columns() {
        return columns;
    }

    public boolean selectAll() {
        return columns.isEmpty();
    }

    public String tableName() {
        return tableName;
    }

    public Expression where() {
        return where;
    }

    public String aggregate() {
        return aggregate;
    }

    public String aggregateArg() {
        return aggregateArg;
    }

    @Override
    public ResultSet accept(Executor executor, ExecutionContext context) {
        return executor.execute(this, context);
    }
}
