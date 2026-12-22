package z.runtime;

import java.util.concurrent.locks.ReentrantLock;

/**
 * 语言级 synchronized 的监视器入口：锁与 Z 对象/数组的运行时身份绑定，
 * 按线程可重入，源码直跑与字节码 VM 共用同一套锁，互不死锁。
 */
public final class Monitors {
    private Monitors() {}

    public static void enter(Object lock) {
        lockOf(lock).lock();
    }

    public static void exit(Object lock) {
        ReentrantLock monitor = lockOf(lock);
        if (!monitor.isHeldByCurrentThread()) {
            throw new IllegalMonitorStateException("当前线程未持有该对象监视器");
        }
        monitor.unlock();
    }

    private static ReentrantLock lockOf(Object lock) {
        if (lock instanceof ZObject) return ((ZObject) lock).monitor;
        if (lock instanceof ZArray) return ((ZArray) lock).monitor;
        throw new IllegalArgumentException("synchronized 需要对象或数组作为锁");
    }
}
