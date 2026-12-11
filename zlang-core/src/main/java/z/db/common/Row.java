package z.db.common;

/**
 * 定长 Object[] 行。
 *
 * <p>0.1.0 是纯内存数据库，因此行不做页内编码/序列化，直接以 Java 对象数组存放；
 * 每个 Row 还携带所属 Schema 与 B+ 树 key：
 * <ul>
 *   <li>有主键表：key = 主键列的值；</li>
 *   <li>无主键表：key = Table 分配的隐藏自增 BIGINT。</li>
 * </ul>
 * key 不占用户列，因此 {@code SELECT *} 不会看到它。</p>
 */
public final class Row {
    private final Object[] values;
    private Schema schema;
    private Value key;

    public Row(int size) {
        this.values = new Object[size];
    }

    public Row(Object[] values) {
        if (values == null) {
            throw new ZdbException("Row 的值数组不能为 null");
        }
        this.values = values.clone();
    }

    public static Row of(Schema schema, Object... values) {
        Row row = new Row(values);
        row.schema(schema);
        return row;
    }

    public Object get(int i) {
        return values[i];
    }

    public Object get(String columnName) {
        return values[schema().indexOf(columnName)];
    }

    public void set(int i, Object v) {
        values[i] = v;
    }

    public void set(String columnName, Object v) {
        values[schema().indexOf(columnName)] = v;
    }

    public Object[] values() {
        return values.clone();
    }

    public int size() {
        return values.length;
    }

    public Schema schema() {
        if (schema == null) {
            throw new ZdbException("Row 尚未绑定 Schema");
        }
        return schema;
    }

    public void schema(Schema schema) {
        this.schema = schema;
    }

    public Value key() {
        if (key == null) {
            throw new ZdbException("Row 尚未分配 key");
        }
        return key;
    }

    public void key(Value key) {
        this.key = key;
    }

    public Row copy() {
        Row r = new Row(values);
        r.schema = this.schema;
        r.key = this.key;
        return r;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(values[i]);
        }
        return sb.append(']').toString();
    }
}
