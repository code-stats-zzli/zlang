package z.db.sql.exec;

import z.db.api.ResultSet;
import z.db.api.Session;
import z.db.common.Column;
import z.db.common.DataType;
import z.db.common.Row;
import z.db.common.Schema;
import z.db.common.Value;
import z.db.common.ZdbException;
import z.db.engine.DatabaseEngine;
import z.db.engine.Table;
import z.db.sql.ast.BeginStmt;
import z.db.sql.ast.BinaryOp;
import z.db.sql.ast.ColumnRef;
import z.db.sql.ast.CommitStmt;
import z.db.sql.ast.CreateTableStmt;
import z.db.sql.ast.DeleteStmt;
import z.db.sql.ast.Expression;
import z.db.sql.ast.InsertStmt;
import z.db.sql.ast.Literal;
import z.db.sql.ast.RollbackStmt;
import z.db.sql.ast.SelectStmt;
import z.db.sql.ast.Statement;
import z.db.sql.ast.UpdateStmt;
import z.db.txn.Transaction;
import z.db.txn.TransactionManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** 按 Statement 类型分派执行；所有数据访问必须经 Table，所有写操作必须经事务与锁。 */
public final class Executor {
    private final DatabaseEngine engine;

    public Executor(DatabaseEngine engine) {
        this.engine = engine;
    }

    public ResultSet execute(Statement statement, ExecutionContext context) {
        if (statement instanceof CreateTableStmt) {
            return executeCreate((CreateTableStmt) statement);
        }
        if (statement instanceof InsertStmt) {
            return executeInsert((InsertStmt) statement, context);
        }
        if (statement instanceof SelectStmt) {
            return executeSelect((SelectStmt) statement, context);
        }
        if (statement instanceof UpdateStmt) {
            return executeUpdate((UpdateStmt) statement, context);
        }
        if (statement instanceof DeleteStmt) {
            return executeDelete((DeleteStmt) statement, context);
        }
        if (statement instanceof BeginStmt) {
            return executeBegin(context);
        }
        if (statement instanceof CommitStmt) {
            return executeCommit(context);
        }
        if (statement instanceof RollbackStmt) {
            return executeRollback(context);
        }
        throw new ZdbException("不支持的语句类型: " + statement.getClass().getName());
    }

    // ------------------------------------------------------------------ DDL

    private ResultSet executeCreate(CreateTableStmt stmt) {
        engine.catalog().createTable(stmt.tableName(), stmt.columns());
        return ResultSet.empty(0);
    }

    // ------------------------------------------------------------------ DML

    private ResultSet executeInsert(InsertStmt stmt, ExecutionContext context) {
        return withTableLock(stmt.tableName(), true, context, () -> {
            Table table = table(stmt.tableName());
            Schema schema = table.schema();
            if (stmt.values().size() != schema.size()) {
                throw new ZdbException("INSERT 列数不匹配: 表 " + table.name() + " 需要 "
                        + schema.size() + " 个值，实际 " + stmt.values().size());
            }
            Row row = new Row(schema.size());
            for (int i = 0; i < schema.size(); i++) {
                row.set(i, stmt.values().get(i).data());
            }
            Transaction txn = context.transaction();
            table.insert(row, txn);
            return ResultSet.empty(1);
        });
    }

    private ResultSet executeSelect(SelectStmt stmt, ExecutionContext context) {
        return withTableLock(stmt.tableName(), false, context, () -> {
            Table table = table(stmt.tableName());
            List<Row> rows;
            Value pk = extractPrimaryKeyEquality(stmt.where(), table.schema());
            if (pk != null) {
                Row found = table.get(pk);
                rows = found == null ? Collections.emptyList() : Collections.singletonList(found);
            } else {
                rows = table.scan();
            }
            List<Row> matched = filter(rows, stmt.where());

            if (stmt.aggregate() != null) {
                return countResult(stmt, matched.size());
            }
            List<String> names = stmt.selectAll()
                    ? columnNames(table.schema())
                    : stmt.columns();
            Schema projection = stmt.selectAll() ? table.schema() : table.schema().project(names);
            List<Row> projected = new ArrayList<>();
            for (Row row : matched) {
                if (stmt.selectAll()) {
                    projected.add(row);
                } else {
                    Object[] values = new Object[names.size()];
                    for (int i = 0; i < names.size(); i++) {
                        values[i] = row.get(names.get(i));
                    }
                    Row r = new Row(values);
                    r.schema(projection);
                    projected.add(r);
                }
            }
            List<DataType> types = new ArrayList<>();
            for (String name : names) {
                types.add(table.schema().column(table.schema().indexOf(name)).type());
            }
            return new ResultSet(names, types, projected);
        });
    }

    private ResultSet executeUpdate(UpdateStmt stmt, ExecutionContext context) {
        return withTableLock(stmt.tableName(), true, context, () -> {
            Table table = table(stmt.tableName());
            Schema schema = table.schema();
            for (String column : stmt.assignments().keySet()) {
                int idx = schema.indexOf(column);
                if (idx == schema.primaryKeyIndex()) {
                    throw new ZdbException("0.1.0 不支持更新主键列: " + column);
                }
            }
            List<Row> matched = filter(table.scan(), stmt.where());
            Transaction txn = context.transaction();
            for (Row row : matched) {
                Row updated = row.copy();
                for (Map.Entry<String, Value> e : stmt.assignments().entrySet()) {
                    updated.set(e.getKey(), e.getValue().data());
                }
                table.update(row.key(), updated, txn);
            }
            return ResultSet.empty(matched.size());
        });
    }

    private ResultSet executeDelete(DeleteStmt stmt, ExecutionContext context) {
        return withTableLock(stmt.tableName(), true, context, () -> {
            Table table = table(stmt.tableName());
            List<Row> matched = filter(table.scan(), stmt.where());
            Transaction txn = context.transaction();
            int deleted = 0;
            for (Row row : matched) {
                if (table.delete(row.key(), txn)) {
                    deleted++;
                }
            }
            return ResultSet.empty(deleted);
        });
    }

    // ------------------------------------------------------------------ 事务控制

    private ResultSet executeBegin(ExecutionContext context) {
        if (context.transaction() != null) {
            throw new ZdbException("已有活动事务，不能重复 BEGIN");
        }
        context.transaction(engine.transactionManager().begin());
        return ResultSet.empty(0);
    }

    private ResultSet executeCommit(ExecutionContext context) {
        Transaction txn = requireTransaction(context);
        engine.transactionManager().commit(txn);
        context.transaction(null);
        return ResultSet.empty(0);
    }

    private ResultSet executeRollback(ExecutionContext context) {
        Transaction txn = requireTransaction(context);
        engine.transactionManager().rollback(txn);
        context.transaction(null);
        return ResultSet.empty(0);
    }

    private Transaction requireTransaction(ExecutionContext context) {
        Transaction txn = context.transaction();
        if (txn == null) {
            throw new ZdbException("没有活动事务");
        }
        return txn;
    }

    // ------------------------------------------------------------------ 公共工具

    /**
     * 统一加锁模板。显式事务复用上下文中的事务并持有锁到 COMMIT/ROLLBACK；
     * 自动提交语句临时创建事务，成功 commit、失败 rollback。
     */
    private ResultSet withTableLock(String tableName, boolean exclusive,
                                    ExecutionContext context, Supplier<ResultSet> body) {
        TransactionManager tm = engine.transactionManager();
        Transaction txn = context.transaction();
        boolean implicit = txn == null;
        if (implicit) {
            txn = tm.begin();
        }
        engine.lockManager().lockTable(txn, tableName, exclusive);
        boolean ok = false;
        try {
            ResultSet result = body.get();
            ok = true;
            return result;
        } finally {
            if (implicit) {
                if (ok) {
                    tm.commit(txn);
                } else {
                    tm.rollback(txn);
                }
            }
        }
    }

    private Table table(String name) {
        return engine.catalog().getTable(name);
    }

    private List<Row> filter(List<Row> rows, Expression where) {
        if (where == null) {
            return rows;
        }
        List<Row> result = new ArrayList<>();
        for (Row row : rows) {
            if (where.eval(row).asBoolean()) {
                result.add(row);
            }
        }
        return result;
    }

    /** 识别 "主键列 = 字面量"，走 B+ 树单点查找；其余条件仍走全表扫描。 */
    private Value extractPrimaryKeyEquality(Expression where, Schema schema) {
        if (where == null || !schema.hasPrimaryKey() || !(where instanceof BinaryOp)) {
            return null;
        }
        BinaryOp op = (BinaryOp) where;
        if (op.op() != BinaryOp.Op.EQ) {
            return null;
        }
        int pk = schema.primaryKeyIndex();
        String pkName = schema.column(pk).name();
        Expression left = op.left();
        Expression right = op.right();
        if (left instanceof ColumnRef && right instanceof Literal
                && pkName.equalsIgnoreCase(((ColumnRef) left).name())) {
            return ((Literal) right).value().castTo(schema.column(pk).type());
        }
        if (right instanceof ColumnRef && left instanceof Literal
                && pkName.equalsIgnoreCase(((ColumnRef) right).name())) {
            return ((Literal) left).value().castTo(schema.column(pk).type());
        }
        return null;
    }

    private ResultSet countResult(SelectStmt stmt, int count) {
        String label = "*".equals(stmt.aggregateArg())
                ? "COUNT(*)"
                : "COUNT(" + stmt.aggregateArg() + ")";
        Column column = Column.of(label, DataType.BIGINT);
        Schema schema = new Schema("__aggregate__", Collections.singletonList(column));
        Row row = new Row(1);
        row.schema(schema);
        row.set(0, (long) count);
        return new ResultSet(Collections.singletonList(label),
                Collections.singletonList(DataType.BIGINT),
                Collections.singletonList(row));
    }

    private List<String> columnNames(Schema schema) {
        List<String> names = new ArrayList<>();
        for (Column c : schema.columns()) {
            names.add(c.name());
        }
        return names;
    }

    /** JDBC 层需要直接执行 SQL，这里复用 Session 的解析流程。 */
    public ResultSet executeSql(String sql, Session session) {
        return session.execute(sql);
    }
}
