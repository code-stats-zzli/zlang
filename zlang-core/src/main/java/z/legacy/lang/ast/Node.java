package z.legacy.lang.ast;

/** 所有 AST 节点的公共基类，携带源码位置用于错误报告。 */
public abstract class Node {
    public final int line;
    public final int col;

    protected Node(int line, int col) {
        this.line = line;
        this.col = col;
    }
}
