package z.runtime;

/**
 * 宿主线程启动器：为 concurrent.threadStart / threadJoin 等原生函数提供受控入口。
 *
 * <p>每个 Z 线程获得独立的调用帧与局部环境，共享统一对象表、静态字段存储与
 * 对象监视器，因此跨线程共享的 Z 对象必须由 synchronized 或 Mutex 保护。</p>
 */
public interface ThreadLauncher {
    /** 启动执行无参顶层函数或 ClassName.staticMethod 的线程，返回线程 id。 */
    long start(String target);

    /** 等待指定线程结束；未知 id 抛出异常。 */
    void join(long threadId);

    /** 指定线程是否存活。 */
    boolean isAlive(long threadId);

    /** 当前存活的 Z 线程数。 */
    int activeCount();
}
