package z.legacy.lang.ast;

import java.util.List;

/** 类声明：字段 + 方法，无继承、无构造器。 */
public final class ClassDecl extends Node {
    public final String name;
    public final List<FieldDecl> fields;
    public final List<FnDecl> methods;

    public ClassDecl(String name, List<FieldDecl> fields, List<FnDecl> methods, int line, int col) {
        super(line, col);
        this.name = name;
        this.fields = fields;
        this.methods = methods;
    }

    public FieldDecl findField(String fieldName) {
        for (FieldDecl f : fields) {
            if (f.name.equals(fieldName)) return f;
        }
        return null;
    }

    public FnDecl findMethod(String methodName) {
        for (FnDecl m : methods) {
            if (m.name.equals(methodName)) return m;
        }
        return null;
    }
}
