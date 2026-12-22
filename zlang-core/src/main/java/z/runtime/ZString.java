package z.runtime;

/** Z2 标准库 String 类的运行时对象：不可变字符串值，占用统一对象表的 oid。 */
public final class ZString extends ZObject {
    private final String value;

    public ZString(long oid, String value) {
        super(oid, "String");
        this.value = value == null ? "" : value;
    }

    public String value() {
        return value;
    }

    public int length() {
        return value.length();
    }

    @Override
    public String toString() {
        return value;
    }
}
