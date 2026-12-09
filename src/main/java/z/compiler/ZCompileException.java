package z.compiler;

/** 编译期统一异常：携带源码位置信息。 */
public class ZCompileException extends RuntimeException {
    public ZCompileException(String message) {
        super(message);
    }

    public ZCompileException(String message, int line, int col) {
        super("第 " + line + " 行 第 " + col + " 列: " + message);
    }
}
