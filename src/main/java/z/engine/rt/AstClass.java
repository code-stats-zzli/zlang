package z.engine.rt;

import z.lang.ast.ClassDecl;
import z.lang.ast.FnDecl;
import z.runtime.vm.ZClass;

import java.util.LinkedHashMap;
import java.util.Map;

/** 源码模式下的方法区元数据：AST 声明 + 共享的 ZClass 字段布局。 */
public final class AstClass {
    public final ClassDecl decl;
    public final ZClass zclass;
    public final Map<String, FnDecl> methods = new LinkedHashMap<>();

    public AstClass(ClassDecl decl, ZClass zclass) {
        this.decl = decl;
        this.zclass = zclass;
        for (FnDecl m : decl.methods) {
            methods.put(m.name, m);
        }
    }

    public FnDecl method(String name) {
        FnDecl m = methods.get(name);
        if (m == null) throw new IllegalStateException("类 " + decl.name + " 没有方法 " + name);
        return m;
    }

    public int fieldOffset(String name) {
        return zclass.fieldOffset(name);
    }
}
