package z.legacy.compiler;

/** v1 前端词法/语法/语义错误（保留供 v1 前端单测使用）。 */
public class ZCompileException extends RuntimeException {
    public final int line;
    public final int col;

    public ZCompileException(String message) {
        this(message, 0, 0);
    }

    public ZCompileException(String message, int line, int col) {
        super(message + (line > 0 ? " @" + line + ":" + col : ""));
        this.line = line;
        this.col = col;
    }
}
