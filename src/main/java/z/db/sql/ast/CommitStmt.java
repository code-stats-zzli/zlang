package z.db.sql.ast;

import z.db.api.ResultSet;
import z.db.sql.exec.ExecutionContext;
import z.db.sql.exec.Executor;

/** COMMIT：提交显式事务。 */
public final class CommitStmt implements Statement {
    @Override
    public ResultSet accept(Executor executor, ExecutionContext context) {
        return executor.execute(this, context);
    }
}
