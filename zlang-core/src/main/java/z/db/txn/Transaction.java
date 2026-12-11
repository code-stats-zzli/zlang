package z.db.txn;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 事务对象：id + Undo Log 序列 + 本事务持有的表锁集合。 */
public final class Transaction {
    private final long id;
    private final List<UndoLog> undoLogs = new ArrayList<>();
    private final Set<String> readLocks = new HashSet<>();
    private final Set<String> writeLocks = new HashSet<>();
    private boolean active = true;

    public Transaction(long id) {
        this.id = id;
    }

    public long id() {
        return id;
    }

    public void addUndo(UndoLog log) {
        undoLogs.add(log);
    }

    public List<UndoLog> undoLogs() {
        return Collections.unmodifiableList(undoLogs);
    }

    /** 提交后丢弃 Undo Log，防止重复回滚。 */
    public void clearUndoLogs() {
        undoLogs.clear();
    }

    public boolean isActive() {
        return active;
    }

    public void deactivate() {
        this.active = false;
    }

    // ---- 以下方法由 LockManager 使用 ----

    public Set<String> readLocks() {
        return readLocks;
    }

    public Set<String> writeLocks() {
        return writeLocks;
    }

    public void clearLocks() {
        readLocks.clear();
        writeLocks.clear();
    }

    @Override
    public String toString() {
        return "Txn{id=" + id + ", undo=" + undoLogs.size() + "}";
    }
}
