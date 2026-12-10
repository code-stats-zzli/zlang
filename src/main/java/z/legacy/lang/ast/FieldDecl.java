package z.legacy.lang.ast;

import z.legacy.lang.sema.Type;

/** 字段声明：index 为对象内的字段序号（零初始化）。 */
public final class FieldDecl extends Node {
    public final String name;
    public final Type type;
    public int index = -1;

    public FieldDecl(String name, Type type, int line, int col) {
        super(line, col);
        this.name = name;
        this.type = type;
    }
}
