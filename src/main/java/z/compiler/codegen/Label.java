package z.compiler.codegen;

/** 跳转目标标签：先引用后绑定，finish 时回填偏移。 */
public final class Label {
    public int target = -1;

    public boolean isBound() {
        return target >= 0;
    }
}
