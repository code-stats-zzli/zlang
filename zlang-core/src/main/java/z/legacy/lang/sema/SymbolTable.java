package z.legacy.lang.sema;

import z.legacy.compiler.ZCompileException;

import java.util.LinkedHashMap;
import java.util.Map;

/** 局部变量作用域链。全局名字（类/函数/字段/方法）由 TypeChecker 单独维护。 */
public final class SymbolTable {
    public static final class Binding {
        public final String name;
        public final Type type;
        public final int slot;

        Binding(String name, Type type, int slot) {
            this.name = name;
            this.type = type;
            this.slot = slot;
        }
    }

    private final SymbolTable parent;
    private final Map<String, Binding> bindings = new LinkedHashMap<>();

    public SymbolTable(SymbolTable parent) {
        this.parent = parent;
    }

    public SymbolTable child() {
        return new SymbolTable(this);
    }

    public void define(String name, Type type, int slot) {
        if (bindings.containsKey(name)) {
            throw new ZCompileException("变量重复声明: " + name);
        }
        bindings.put(name, new Binding(name, type, slot));
    }

    /** 自内向外查找局部变量。 */
    public Binding resolve(String name) {
        Binding b = bindings.get(name);
        if (b != null) return b;
        return parent == null ? null : parent.resolve(name);
    }
}
