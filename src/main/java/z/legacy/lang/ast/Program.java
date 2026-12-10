package z.legacy.lang.ast;

import java.util.List;

/** 顶层程序：类声明 + 函数声明。 */
public final class Program extends Node {
    public final List<ClassDecl> classes;
    public final List<FnDecl> functions;

    public Program(List<ClassDecl> classes, List<FnDecl> functions, int line, int col) {
        super(line, col);
        this.classes = classes;
        this.functions = functions;
    }
}
