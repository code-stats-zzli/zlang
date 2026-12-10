package z.db.txn;

import z.db.common.Row;
import z.db.common.Value;

/**
 * Undo Log 记录：描述如何把一行恢复到事务开始前的状态。
 *
 * <ul>
 *   <li>INSERT → 回滚时按 key 删除；</li>
 *   <li>UPDATE → 回滚时用 oldRow 覆盖；</li>
 *   <li>DELETE → 回滚时把 oldRow 插回。</li>
 * </ul>
 */
public final class UndoLog {
    public enum Type {
        INSERT, UPDATE, DELETE
    }

    private final String table;
    private final Value key;
    private final Row oldRow;
    private final Type type;

    private UndoLog(String table, Value key, Row oldRow, Type type) {
        this.table = table;
        this.key = key;
        this.oldRow = oldRow;
        this.type = type;
    }

    public static UndoLog forInsert(String table, Value key) {
        return new UndoLog(table, key, null, Type.INSERT);
    }

    public static UndoLog forUpdate(String table, Value key, Row oldRow) {
        return new UndoLog(table, key, oldRow.copy(), Type.UPDATE);
    }

    public static UndoLog forDelete(String table, Value key, Row oldRow) {
        return new UndoLog(table, key, oldRow.copy(), Type.DELETE);
    }

    public String table() {
        return table;
    }

    public Value key() {
        return key;
    }

    public Row oldRow() {
        return oldRow;
    }

    public Type type() {
        return type;
    }

    @Override
    public String toString() {
        return type + "@" + table + "[" + key + "]";
    }
}
