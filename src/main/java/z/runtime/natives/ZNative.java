package z.runtime.natives;

/** 内建输出。不建 Z 栈帧，由 VM 直接调用。 */
public final class ZNative {
    // 统一输出 LF 行尾，保证 golden 测试跨平台一致。
    public static void printInt(Object value) {
        System.out.print(toInt(value) + "\n");
    }

    public static void printBool(Object value) {
        System.out.print((toInt(value) != 0 ? "true" : "false") + "\n");
    }

    private static int toInt(Object value) {
        if (value instanceof Integer) return (Integer) value;
        if (value == null) return 0;
        throw new RuntimeException("print 期望整数，实际为 " + value.getClass().getSimpleName());
    }
}
