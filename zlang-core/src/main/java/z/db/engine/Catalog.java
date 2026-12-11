package z.db.engine;

import z.db.common.Column;
import z.db.common.Schema;
import z.db.common.ZdbException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/** 元数据目录：表名（大小写不敏感）→ Table。 */
public final class Catalog {
    private final ConcurrentHashMap<String, Table> tables = new ConcurrentHashMap<>();

    public Table createTable(String name, List<Column> columns) {
        String key = normalize(name);
        Schema schema = new Schema(name, columns);
        Table table = new Table(schema);
        Table previous = tables.putIfAbsent(key, table);
        if (previous != null) {
            throw new ZdbException("表已存在: " + name);
        }
        return table;
    }

    public Table getTable(String name) {
        Table table = tables.get(normalize(name));
        if (table == null) {
            throw new ZdbException("表不存在: " + name);
        }
        return table;
    }

    public Table findTable(String name) {
        return tables.get(normalize(name));
    }

    public void dropTable(String name) {
        Table removed = tables.remove(normalize(name));
        if (removed == null) {
            throw new ZdbException("表不存在: " + name);
        }
    }

    public List<String> listTables() {
        List<String> names = new ArrayList<>(tables.keySet());
        Collections.sort(names);
        return names;
    }

    public void clear() {
        tables.clear();
    }

    private static String normalize(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }
}
