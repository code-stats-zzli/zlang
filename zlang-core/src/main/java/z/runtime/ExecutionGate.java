package z.runtime;

import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

/**
 * 宿主执行门：多读者并发、单写者独占，写锁同时充当 GC 安全点。
 *
 * <p>ZEngine/Interpreter 的调用帧不是线程安全的，宿主应按调用性质选择
 * read（只读查询）或 write（执行/修改会话状态）；GC 等 STW 操作用
 * {@link #atSafepoint(Runnable)} 获取独占窗口。</p>
 */
public final class ExecutionGate {
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);

    public <T> T read(Supplier<T> body) {
        lock.readLock().lock();
        try {
            return body.get();
        } finally {
            lock.readLock().unlock();
        }
    }

    public <T> T write(Supplier<T> body) {
        lock.writeLock().lock();
        try {
            return body.get();
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** 安全点：等待所有读写调用结束后执行宿主维护操作（如 GC）。 */
    public void atSafepoint(Runnable body) {
        write(() -> {
            body.run();
            return null;
        });
    }

    public boolean isWriteLocked() { return lock.isWriteLocked(); }

    public int activeReaders() { return lock.getReadHoldCount(); }
}
