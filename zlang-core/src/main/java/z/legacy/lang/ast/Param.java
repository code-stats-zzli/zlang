package z.legacy.lang.ast;

import z.legacy.lang.sema.Type;

/** 函数形参，slot 由语义分析阶段分配。 */
public final class Param extends Node {
    public final String name;
    public final Type type;
    public int slot = -1;

    public Param(String name, Type type, int line, int col) {
        super(line, col);
        this.name = name;
        this.type = type;
    }
}
