package z.db.api;

import z.db.common.DataType;
import z.db.common.Row;
import z.db.common.ZdbException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 查询结果 / DML 影响行数的统一返回对象。
 *
 * <p>游标从 -1 开始；{@link #next()} 推进后 {@link #getRow()} 可读当前行。
 * 列下标在 Java API 中从 0 开始（JDBC 适配层负责转成 1-based）。</p>
 */
public final class ResultSet implements AutoCloseable {
    private final List<String> columnNames;
    private final List<DataType> columnTypes;
    private final List<Row> rows;
    private final int updateCount;
    private int cursor = -1;
    private boolean closed;

    public ResultSet(List<String> columnNames, List<DataType> columnTypes, List<Row> rows) {
        this(columnNames, columnTypes, rows, -1);
    }

    /** 列名已知、列类型从第一行推断（无行时按 VARCHAR 处理）。 */
    public ResultSet(List<String> columnNames, List<Row> rows) {
        this(columnNames, inferTypes(columnNames, rows), rows, -1);
    }

    private ResultSet(List<String> columnNames, List<DataType> columnTypes, List<Row> rows, int updateCount) {
        this.columnNames = Collections.unmodifiableList(new ArrayList<>(columnNames));
        this.columnTypes = Collections.unmodifiableList(new ArrayList<>(columnTypes));
        this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
        this.updateCount = updateCount;
        if (this.columnNames.size() != this.columnTypes.size()) {
            throw new ZdbException("列名与列类型数量不一致");
        }
    }

    /** DDL/DML 的空结果集，updateCount ≥ 0。 */
    public static ResultSet empty(int updateCount) {
        return new ResultSet(Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), updateCount);
    }

    private static List<DataType> inferTypes(List<String> names, List<Row> rows) {
        List<DataType> types = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            types.add(rows.isEmpty() || rows.get(0).get(i) == null
                    ? DataType.VARCHAR
                    : z.db.common.Value.ofObject(rows.get(0).get(i)).type());
        }
        return types;
    }

    public boolean next() {
        ensureOpen();
        if (cursor + 1 >= rows.size()) {
            return false;
        }
        cursor++;
        return true;
    }

    public Row getRow() {
        ensureOpen();
        if (!isOnRow()) {
            throw new ZdbException("游标不在有效行上");
        }
        return rows.get(cursor);
    }

    /** 当前游标是否指向有效行。 */
    public boolean isOnRow() {
        return cursor >= 0 && cursor < rows.size();
    }

    /** JDBC 语义的 1-based 行号；beforeFirst 为 0。 */
    public int getRowNumber() {
        return cursor + 1;
    }

    public Object get(int index) {
        return getRow().get(index);
    }

    public Object get(String columnName) {
        return getRow().get(columnName);
    }

    public int getInt(int index) {
        return ((Number) get(index)).intValue();
    }

    public int getInt(String columnName) {
        return ((Number) get(columnName)).intValue();
    }

    public long getLong(String columnName) {
        return ((Number) get(columnName)).longValue();
    }

    public String getString(String columnName) {
        return String.valueOf(get(columnName));
    }

    public boolean getBoolean(String columnName) {
        return (Boolean) get(columnName);
    }

    public List<String> columnNames() {
        return columnNames;
    }

    public List<DataType> columnTypes() {
        return columnTypes;
    }

    public List<Row> rows() {
        return rows;
    }

    public int rowCount() {
        return rows.size();
    }

    /** -1 表示这是查询结果而不是 DML；否则为受影响行数。 */
    public int getUpdateCount() {
        return updateCount;
    }

    public int columnIndex(String name) {
        for (int i = 0; i < columnNames.size(); i++) {
            if (columnNames.get(i).equalsIgnoreCase(name)) {
                return i;
            }
        }
        throw new ZdbException("结果集中不存在列: " + name);
    }

    @Override
    public void close() {
        closed = true;
    }

    public boolean isClosed() {
        return closed;
    }

    private void ensureOpen() {
        if (closed) {
            throw new ZdbException("ResultSet 已关闭");
        }
    }
}
