package z.db.common;

/** 列定义：名称、类型、VARCHAR 长度、是否主键。 */
public final class Column {
    private final String name;
    private final DataType type;
    private final int length;
    private final boolean primaryKey;

    public Column(String name, DataType type, int length, boolean primaryKey) {
        if (name == null || name.isEmpty()) {
            throw new ZdbException("列名不能为空");
        }
        if (type == DataType.VARCHAR && length <= 0) {
            throw new ZdbException("VARCHAR 必须指定正整数长度: " + name);
        }
        this.name = name;
        this.type = type;
        this.length = length;
        this.primaryKey = primaryKey;
    }

    public static Column of(String name, DataType type) {
        return new Column(name, type, type == DataType.VARCHAR ? 255 : 0, false);
    }

    public String name() {
        return name;
    }

    public DataType type() {
        return type;
    }

    public int length() {
        return length;
    }

    public boolean primaryKey() {
        return primaryKey;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(name).append(' ').append(type);
        if (type == DataType.VARCHAR) {
            sb.append('(').append(length).append(')');
        }
        if (primaryKey) {
            sb.append(" PRIMARY KEY");
        }
        return sb.toString();
    }
}
