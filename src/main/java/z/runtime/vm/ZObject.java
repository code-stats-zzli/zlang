package z.runtime.vm;

/** 堆对象：类指针 + 字段数组 + GC 标记位。引用语义即 ZObject 的 Java 引用。 */
public final class ZObject {
    public final ZClass cls;
    public final Object[] fields;
    public boolean marked;

    public ZObject(ZClass cls) {
        this.cls = cls;
        this.fields = new Object[cls.fieldCount()];
        for (int i = 0; i < fields.length; i++) {
            fields[i] = cls.defaultFieldValue(i);
        }
    }
}
