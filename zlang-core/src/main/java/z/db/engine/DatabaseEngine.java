package z.db.engine;

import z.db.lock.LockManager;
import z.db.txn.TransactionManager;

/** 引擎装配入口：把 Catalog、锁管理器和事务管理器组装在一起。 */
public final class DatabaseEngine implements AutoCloseable {
    private final Catalog catalog = new Catalog();
    private final LockManager lockManager = new LockManager();
    private final TransactionManager transactionManager = new TransactionManager(catalog, lockManager);
    private volatile boolean closed;

    public Catalog catalog() {
        return catalog;
    }

    public LockManager lockManager() {
        return lockManager;
    }

    public TransactionManager transactionManager() {
        return transactionManager;
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        closed = true;
        catalog.clear();
    }
}
