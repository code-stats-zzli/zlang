package z.legacy.lang.ast;

import z.legacy.lang.sema.Type;

import java.util.List;

/** 函数/方法声明。isMethod=true 时 ownerClass 非空，slot 0 固定为 this。 */
public final class FnDecl extends Node {
    public final String name;
    public final Type retType;
    public final List<Param> params;
    public final Stmt.Block body;
    public final boolean isMethod;
    public String ownerClass;
    /** 由语义分析计算的最大局部变量槽数（含 this / 参数 / 局部变量）。 */
    public int maxLocals = -1;

    public FnDecl(String name, Type retType, List<Param> params, Stmt.Block body,
                  boolean isMethod, int line, int col) {
        super(line, col);
        this.name = name;
        this.retType = retType;
        this.params = params;
        this.body = body;
        this.isMethod = isMethod;
    }
}
