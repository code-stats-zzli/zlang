package z.db.testutil;

import java.util.Objects;

/** 零依赖的极简测试工具：每个测试类用 run() 注册用例，统一由 TestRunner 汇总。 */
public final class TestUtil {
    private static int passed;
    private static int failed;

    private TestUtil() {
    }

    public static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    public static void eq(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(message + " — 期望 " + expected + "，实际 " + actual);
        }
    }

    public static void run(String name, Runnable body) {
        try {
            body.run();
            passed++;
            System.out.println("  PASS  " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("  FAIL  " + name + " — " + t);
            t.printStackTrace(System.out);
        }
    }

    public static void expectThrows(Class<? extends Throwable> type, Runnable body, String message) {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) {
                return;
            }
            throw new AssertionError(message + " — 抛出类型错误: " + t);
        }
        throw new AssertionError(message + " — 期望抛出异常但没有");
    }

    public static int passed() {
        return passed;
    }

    public static int failed() {
        return failed;
    }
}
