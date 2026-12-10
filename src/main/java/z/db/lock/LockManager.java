package z.db.lock;

import z.db.txn.Transaction;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 表级 2PL 锁管理器（S/X 锁，持有到事务结束）。
 *
 * <p>事务路径：lockTable(txn, table, exclusive) 把锁登记在 Transaction 上，
 * commit/rollback 时 unlockAll 一次性释放，满足两阶段锁的"不再申请新锁"之后的收缩阶段。
 * 无事务路径（autocommit 单条语句）：使用 ThreadLocal 记录当前线程持有的锁。</p>
 *
 * <p>已知限制（0.1.0）：S→X 升级通过"先放读锁再拿写锁"实现，在并发升级场景下可能死锁；
 * 不做死锁检测/等待图。执行器对 DML 一律直接申请 X 锁，常规负载不会触发该路径。</p>
 */
public final class LockManager {
    private final ConcurrentHashMap<String, ReentrantReadWriteLock> tableLocks = new ConcurrentHashMap<>();
    private final ThreadLocal<Map<String, Boolean>> threadLocks =
            ThreadLocal.withInitial(HashMap::new);

    /** 事务内申请锁；读锁升级为写锁时会先释放读锁。 */
    public void lockTable(Transaction txn, String table, boolean exclusive) {
        String key = normalize(table);
        ReentrantReadWriteLock rw = lockFor(key);
        if (exclusive) {
            if (txn.readLocks().remove(key)) {
                rw.readLock().unlock();
            }
            rw.writeLock().lock();
            txn.writeLocks().add(key);
        } else {
            if (txn.writeLocks().contains(key)) {
                return; // 写锁已经蕴含读锁
            }
            if (!txn.readLocks().contains(key)) {
                rw.readLock().lock();
                txn.readLocks().add(key);
            }
        }
    }

    /** 事务结束时释放该事务持有的全部锁。 */
    public void unlockAll(Transaction txn) {
        for (String table : txn.readLocks()) {
            lockFor(table).readLock().unlock();
        }
        for (String table : txn.writeLocks()) {
            lockFor(table).writeLock().unlock();
        }
        txn.clearLocks();
    }

    /** 无事务场景：当前线程申请锁。 */
    public void lockTable(String table, boolean exclusive) {
        String key = normalize(table);
        ReentrantReadWriteLock rw = lockFor(key);
        if (exclusive) {
            Boolean held = threadLocks.get().get(key);
            if (Boolean.FALSE.equals(held)) {
                rw.readLock().unlock();
            }
            rw.writeLock().lock();
            threadLocks.get().put(key, true);
        } else {
            if (!threadLocks.get().containsKey(key)) {
                rw.readLock().lock();
                threadLocks.get().put(key, false);
            }
        }
    }

    /** 无事务场景：释放当前线程在指定表上的锁。 */
    public void unlockTable(String table) {
        String key = normalize(table);
        Boolean exclusive = threadLocks.get().remove(key);
        if (exclusive == null) {
            return;
        }
        ReentrantReadWriteLock rw = lockFor(key);
        if (exclusive) {
            rw.writeLock().unlock();
        } else {
            rw.readLock().unlock();
        }
    }

    /** 释放当前线程持有的全部锁（Session.close 时调用）。 */
    public void unlockCurrentThread() {
        for (String key : new HashMap<>(threadLocks.get()).keySet()) {
            unlockTable(key);
        }
    }

    private ReentrantReadWriteLock lockFor(String table) {
        return tableLocks.computeIfAbsent(table, k -> new ReentrantReadWriteLock(true));
    }

    private static String normalize(String table) {
        return table == null ? "" : table.toLowerCase(Locale.ROOT);
    }
}
