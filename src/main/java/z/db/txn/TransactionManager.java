package z.db.txn;

import z.db.engine.Catalog;
import z.db.engine.Table;
import z.db.lock.LockManager;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 事务管理器：begin / commit / rollback。
 *
 * <p>rollback 按 UndoLog 逆序回放：INSERT→删、UPDATE→恢复旧行、DELETE→插回。
 * 回放时传 null 事务，避免回滚动作自身再次写入 Undo Log。</p>
 */
public final class TransactionManager {
    private final AtomicLong nextId = new AtomicLong(1);
    private final Catalog catalog;
    private final LockManager lockManager;

    public TransactionManager(Catalog catalog, LockManager lockManager) {
        this.catalog = catalog;
        this.lockManager = lockManager;
    }

    public Transaction begin() {
        return new Transaction(nextId.getAndIncrement());
    }

    public void commit(Transaction txn) {
        if (txn == null) {
            return;
        }
        txn.clearUndoLogs();
        lockManager.unlockAll(txn);
        txn.deactivate();
    }

    public void rollback(Transaction txn) {
        if (txn == null) {
            return;
        }
        java.util.List<UndoLog> logs = txn.undoLogs();
        for (int i = logs.size() - 1; i >= 0; i--) {
            UndoLog log = logs.get(i);
            Table table = catalog.getTable(log.table());
            switch (log.type()) {
                case INSERT:
                    table.delete(log.key(), null);
                    break;
                case UPDATE:
                    table.update(log.key(), log.oldRow(), null);
                    break;
                case DELETE:
                    table.insert(log.oldRow(), null);
                    break;
                default:
                    break;
            }
        }
        lockManager.unlockAll(txn);
        txn.deactivate();
    }
}
