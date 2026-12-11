package z.db.engine;

import z.db.common.Column;
import z.db.common.DataType;
import z.db.common.Row;
import z.db.common.Schema;
import z.db.common.Value;
import z.db.common.ZdbException;
import z.db.index.BPlusTree;
import z.db.txn.Transaction;
import z.db.txn.UndoLog;

import java.util.ArrayList;
import java.util.List;

/**
 * 表：Executor 唯一可见的数据操作面。
 *
 * <p>物理结构 = 一个以主键（或隐藏自增 id）为 key、Row 为 value 的 B+ 树。
 * 表本身不关心 WHERE，也不直接暴露 B+ 树给执行器。所有写操作可传入 Transaction，
 * 由 Table 负责生成 UndoLog；回滚路径传入 null，避免再次记日志。</p>
 */
public final class Table {
    private final Schema schema;
    private final BPlusTree index = new BPlusTree();
    private long nextAutoId = 1;

    public Table(Schema schema) {
        this.schema = schema;
    }

    public Schema schema() {
        return schema;
    }

    public String name() {
        return schema.tableName();
    }

    public int rowCount() {
        return index.size();
    }

    /** 内部索引，仅用于测试与诊断；执行器不应直接使用。 */
    public BPlusTree index() {
        return index;
    }

    // ------------------------------------------------------------------ 写操作

    public Row insert(Row row, Transaction txn) {
        Row stored = coerceRow(row);
        Value key = determineKey(stored);
        if (index.search(key) != null) {
            throw new ZdbException("重复主键: " + key + " (表 " + name() + ")");
        }
        stored.key(key);
        index.insert(key, stored);
        if (txn != null) {
            txn.addUndo(UndoLog.forInsert(name(), key));
        }
        return stored.copy();
    }

    public boolean delete(Value key, Transaction txn) {
        Value normalized = normalizeKey(key);
        Row old = (Row) index.search(normalized);
        if (old == null) {
            return false;
        }
        index.delete(normalized);
        if (txn != null) {
            txn.addUndo(UndoLog.forDelete(name(), normalized, old));
        }
        return true;
    }

    /** 用完整的新行覆盖同一 key 的旧行。0.1.0 禁止更新主键列。 */
    public Row update(Value key, Row newRow, Transaction txn) {
        Value normalized = normalizeKey(key);
        Row old = (Row) index.search(normalized);
        if (old == null) {
            throw new ZdbException("更新目标不存在: " + normalized);
        }
        Row stored = coerceRow(newRow);
        stored.key(normalized);
        index.insert(normalized, stored); // B+ 树插入即覆盖
        if (txn != null) {
            txn.addUndo(UndoLog.forUpdate(name(), normalized, old));
        }
        return stored.copy();
    }

    // ------------------------------------------------------------------ 读操作

    public Row get(Value key) {
        Row row = (Row) index.search(normalizeKey(key));
        return row == null ? null : row.copy();
    }

    /** 按 key 升序返回全表行（返回副本，防止外部修改索引内部数据）。 */
    public List<Row> scan() {
        List<Object> values = index.scan();
        List<Row> rows = new ArrayList<>(values.size());
        for (Object value : values) {
            rows.add(((Row) value).copy());
        }
        return rows;
    }

    // ------------------------------------------------------------------ 内部工具

    private Row coerceRow(Row row) {
        Object[] source = row.values();
        if (source.length != schema.size()) {
            throw new ZdbException("列数不匹配: 期望 " + schema.size() + "，实际 " + source.length);
        }
        Row result = new Row(source.length);
        result.schema(schema);
        for (int i = 0; i < source.length; i++) {
            result.set(i, coerce(source[i], schema.column(i)));
        }
        return result;
    }

    private Object coerce(Object value, Column column) {
        if (value == null) {
            throw new ZdbException("0.1.0 不支持 NULL: 列 " + column.name());
        }
        switch (column.type()) {
            case INT:
                if (value instanceof Number) {
                    return ((Number) value).intValue();
                }
                break;
            case BIGINT:
                if (value instanceof Number) {
                    return ((Number) value).longValue();
                }
                break;
            case VARCHAR:
                if (value instanceof String) {
                    String s = (String) value;
                    if (s.length() > column.length()) {
                        throw new ZdbException("字符串超出 " + column.name() + "(" + column.length() + ") 的长度: " + s);
                    }
                    return s;
                }
                break;
            case BOOLEAN:
                if (value instanceof Boolean) {
                    return value;
                }
                break;
            default:
                break;
        }
        throw new ZdbException("列 " + column.name() + " 期望 " + column.type() + "，实际得到 " + value);
    }

    private Value determineKey(Row row) {
        if (schema.hasPrimaryKey()) {
            int idx = schema.primaryKeyIndex();
            return Value.ofObject(row.get(idx)).castTo(schema.column(idx).type());
        }
        synchronized (this) {
            return Value.ofLong(nextAutoId++);
        }
    }

    /** 把外部传入的 key 规范成表内 key 的类型（INT/BIGINT 互相转换）。 */
    private Value normalizeKey(Value key) {
        DataType target = schema.hasPrimaryKey()
                ? schema.column(schema.primaryKeyIndex()).type()
                : DataType.BIGINT;
        return key.castTo(target);
    }
}
