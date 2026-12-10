package z.db.common;

/**
 * 类型化值封装：{@code type + data}，实现 {@link Comparable}。
 *
 * <p>整个数据库里只有 Value 负责"值"的语义：B+ 树用它做 key 比较，WHERE 求值用它做谓词比较。
 * 相同类型直接比较；INT/BIGINT 属于同一数值族，可互相比较（提升为 long）；
 * 其它跨类型比较视为程序错误，抛 {@link ZdbException}，避免隐式转换掩盖 SQL 语义错误。</p>
 */
public final class Value implements Comparable<Value> {
    private final DataType type;
    private final Object data;

    private Value(DataType type, Object data) {
        if (type == null || data == null) {
            throw new ZdbException("Value 的 type/data 均不能为 null（0.1.0 不支持 NULL）");
        }
        if (!type.javaClass().isInstance(data)) {
            throw new ZdbException("值 " + data + " 与类型 " + type + " 不匹配");
        }
        this.type = type;
        this.data = data;
    }

    public static Value ofInt(int v) {
        return new Value(DataType.INT, v);
    }

    public static Value ofLong(long v) {
        return new Value(DataType.BIGINT, v);
    }

    public static Value ofVarchar(String v) {
        return new Value(DataType.VARCHAR, v);
    }

    public static Value ofBoolean(boolean v) {
        return new Value(DataType.BOOLEAN, v);
    }

    /** 从 Java 原生对象推断类型并包装。Row 中存储的是原生对象，取列值时走这里。 */
    public static Value ofObject(Object o) {
        if (o instanceof Integer) {
            return ofInt((Integer) o);
        }
        if (o instanceof Long) {
            return ofLong((Long) o);
        }
        if (o instanceof String) {
            return ofVarchar((String) o);
        }
        if (o instanceof Boolean) {
            return ofBoolean((Boolean) o);
        }
        throw new ZdbException("无法推断值的类型: " + o);
    }

    /**
     * 把 SQL 字面量文本按目标类型解析为 Value。
     * 字符串字面量文本已经由 Lexer 去掉外层单引号并还原了 '' 转义。
     */
    public static Value parse(DataType type, String text) {
        try {
            switch (type) {
                case INT:
                    return ofInt(Integer.parseInt(text.trim()));
                case BIGINT:
                    return ofLong(Long.parseLong(text.trim()));
                case VARCHAR:
                    return ofVarchar(text);
                case BOOLEAN:
                    if ("TRUE".equalsIgnoreCase(text.trim())) {
                        return ofBoolean(true);
                    }
                    if ("FALSE".equalsIgnoreCase(text.trim())) {
                        return ofBoolean(false);
                    }
                    throw new NumberFormatException("非法布尔字面量: " + text);
                default:
                    throw new ZdbException("不支持的类型: " + type);
            }
        } catch (NumberFormatException e) {
            throw new ZdbException("无法把 '" + text + "' 解析为 " + type, e);
        }
    }

    public DataType type() {
        return type;
    }

    public Object data() {
        return data;
    }

    public int asInt() {
        return ((Number) data).intValue();
    }

    public long asLong() {
        return ((Number) data).longValue();
    }

    public String asString() {
        return (String) data;
    }

    public boolean asBoolean() {
        return (Boolean) data;
    }

    /** 把值转换成目标列类型；仅允许数值族内部提升/收窄，其余要求类型严格一致。 */
    public Value castTo(DataType target) {
        if (type == target) {
            return this;
        }
        if (type.isNumeric() && target.isNumeric()) {
            return target == DataType.INT ? ofInt(asInt()) : ofLong(asLong());
        }
        throw new ZdbException("不能把 " + type + " 转换为 " + target);
    }

    @Override
    public int compareTo(Value other) {
        if (other == null) {
            throw new ZdbException("不能与 null Value 比较");
        }
        if (type.isNumeric() && other.type.isNumeric()) {
            return Long.compare(asLong(), other.asLong());
        }
        if (type != other.type) {
            throw new ZdbException("类型不匹配，无法比较: " + type + " vs " + other.type);
        }
        switch (type) {
            case VARCHAR:
                return asString().compareTo(other.asString());
            case BOOLEAN:
                return Boolean.compare(asBoolean(), other.asBoolean());
            default:
                throw new ZdbException("不可比较的类型: " + type);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Value)) {
            return false;
        }
        Value other = (Value) o;
        if (type.isNumeric() && other.type.isNumeric()) {
            return asLong() == other.asLong();
        }
        return type == other.type && data.equals(other.data);
    }

    @Override
    public int hashCode() {
        if (type.isNumeric()) {
            return Long.hashCode(asLong()) * 31 + DataType.BIGINT.hashCode();
        }
        return type.hashCode() * 31 + data.hashCode();
    }

    @Override
    public String toString() {
        if (type == DataType.VARCHAR) {
            return "'" + data + "'";
        }
        return String.valueOf(data);
    }
}
