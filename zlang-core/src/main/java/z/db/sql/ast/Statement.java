package z.db.sql.ast;

import z.db.api.ResultSet;
import z.db.sql.exec.ExecutionContext;
import z.db.sql.exec.Executor;

/**
 * 所有 SQL 语句的公共接口（Visitor 模式）。
 *
 * <p>相较初始设计中的泛型签名 {@code <T> T accept(Executor)}，这里固定返回 ResultSet，
 * 这样执行器对每条语句都有统一的输出契约（DML 返回带 updateCount 的空结果集），
 * 避免泛型擦除带来的强制转换。</p>
 */
public interface Statement {
    ResultSet accept(Executor executor, ExecutionContext context);
}
