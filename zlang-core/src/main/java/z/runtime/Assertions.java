package z.runtime;

/**
 * Z 语言 assert 语句的全局开关，双执行模式（源码解释器与字节码 VM）共享。
 *
 * <p>默认由 JVM 系统属性 {@code z.assertions} 决定（可通过 {@code -Dz.assertions=true} 开启，
 * 等价于 Java 的 {@code -ea}）；也支持在引擎层显式调用 {@link #setEnabled(boolean)}。</p>
 */
public final class Assertions {
    private static volatile boolean enabled = Boolean.getBoolean("z.assertions");

    private Assertions() {}

    public static boolean enabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }
}
