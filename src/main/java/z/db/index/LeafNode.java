package z.db.index;

import z.db.common.Value;

import java.util.ArrayList;
import java.util.List;

/** 叶子节点：有序 Entry 列表 + 指向右兄弟的指针（支持高效范围扫描）。 */
public final class LeafNode extends Node {
    /** 一个索引条目：key -> value（本实现中 value 通常是 Row）。 */
    public static final class Entry {
        private final Value key;
        private Object value;

        public Entry(Value key, Object value) {
            this.key = key;
            this.value = value;
        }

        public Value key() {
            return key;
        }

        public Object value() {
            return value;
        }

        public void value(Object value) {
            this.value = value;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private LeafNode next;

    @Override
    public boolean isLeaf() {
        return true;
    }

    @Override
    public int size() {
        return entries.size();
    }

    /** 派生列表：仅用于遍历，不能通过它修改节点。 */
    @Override
    public List<Value> keys() {
        List<Value> result = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            result.add(e.key());
        }
        return result;
    }

    public List<Entry> entries() {
        return entries;
    }

    public LeafNode next() {
        return next;
    }

    public void next(LeafNode next) {
        this.next = next;
    }

    /** 查找 key 的下标；不存在时返回 -(插入位置) - 1。 */
    private int findIndex(Value key) {
        int lo = 0;
        int hi = entries.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int cmp = entries.get(mid).key().compareTo(key);
            if (cmp == 0) {
                return mid;
            }
            if (cmp < 0) {
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return -(lo + 1);
    }

    /** @return true 表示新插入；false 表示覆盖已有 key。 */
    public boolean put(Value key, Object value) {
        int idx = findIndex(key);
        if (idx >= 0) {
            entries.get(idx).value(value);
            return false;
        }
        entries.add(-idx - 1, new Entry(key, value));
        return true;
    }

    public Object get(Value key) {
        int idx = findIndex(key);
        return idx >= 0 ? entries.get(idx).value() : null;
    }

    public boolean remove(Value key) {
        int idx = findIndex(key);
        if (idx < 0) {
            return false;
        }
        entries.remove(idx);
        return true;
    }

    /** 把本节点 [from, size) 的条目移动到 right，并保持有序。 */
    public void moveTailTo(LeafNode right, int from) {
        for (int i = from; i < entries.size(); i++) {
            right.entries.add(entries.get(i));
        }
        for (int i = entries.size() - 1; i >= from; i--) {
            entries.remove(i);
        }
    }
}
