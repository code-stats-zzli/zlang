package z.db.common;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 表结构。持有列的 ordered list 与 name→下标 映射。
 *
 * <p>Schema 被 Row 持有，Expression.ColumnRef 通过 row.schema().indexOf(name) 定位列，
 * 这是 WHERE 求值的唯一名字解析入口。0.1.0 表名/列名大小写不敏感。</p>
 */
public final class Schema {
    private final String tableName;
    private final List<Column> columns;
    private final Map<String, Integer> indexByName;
    private final int primaryKeyIndex;

    public Schema(String tableName, List<Column> columns) {
        this.tableName = tableName;
        this.columns = Collections.unmodifiableList(new ArrayList<>(columns));
        Map<String, Integer> map = new LinkedHashMap<>();
        int pk = -1;
        for (int i = 0; i < columns.size(); i++) {
            Column c = columns.get(i);
            String key = c.name().toLowerCase(Locale.ROOT);
            if (map.containsKey(key)) {
                throw new ZdbException("重复的列名: " + c.name());
            }
            map.put(key, i);
            if (c.primaryKey()) {
                if (pk >= 0) {
                    throw new ZdbException("0.1.0 只支持单列主键: " + tableName);
                }
                pk = i;
            }
        }
        this.indexByName = Collections.unmodifiableMap(map);
        this.primaryKeyIndex = pk;
    }

    public String tableName() {
        return tableName;
    }

    public List<Column> columns() {
        return columns;
    }

    public int size() {
        return columns.size();
    }

    public Column column(int i) {
        return columns.get(i);
    }

    public int indexOf(String name) {
        Integer idx = indexByName.get(name.toLowerCase(Locale.ROOT));
        if (idx == null) {
            throw new ZdbException("表 " + tableName + " 中不存在列: " + name);
        }
        return idx;
    }

    public boolean hasColumn(String name) {
        return indexByName.containsKey(name.toLowerCase(Locale.ROOT));
    }

    public boolean hasPrimaryKey() {
        return primaryKeyIndex >= 0;
    }

    public int primaryKeyIndex() {
        return primaryKeyIndex;
    }

    /** 生成一个只包含指定列的新 Schema，用于 SELECT 投影结果集。 */
    public Schema project(List<String> names) {
        List<Column> projected = new ArrayList<>();
        for (String name : names) {
            projected.add(column(indexOf(name)));
        }
        return new Schema(tableName, projected);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(tableName).append('(');
        for (int i = 0; i < columns.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(columns.get(i));
        }
        return sb.append(')').toString();
    }
}
