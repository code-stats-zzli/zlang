package z.db.data.store;

import z.runtime.ObjectTable;
import z.runtime.ZObject;
import z.runtime.ZString;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;

/** 对象表：oid 到对象的索引，提供事务深拷贝、按类查询与字符串驻留。 */
public final class ObjectStore implements ObjectTable {
    private final Map<Long, ZObject> objects = new ConcurrentSkipListMap<>();
    private final Map<String, ZString> interned = new ConcurrentHashMap<>();
    private final AtomicLong nextOid = new AtomicLong(1);

    @Override
    public ZObject get(long oid) {
        return objects.get(oid);
    }

    public boolean contains(long oid) {
        return objects.containsKey(oid);
    }

    /** 全引擎唯一 oid 分配器。 */
    @Override
    public long allocateOid() {
        return nextOid.getAndIncrement();
    }

    @Override
    public void put(ZObject object) {
        objects.put(object.oid, object);
        nextOid.accumulateAndGet(object.oid + 1, Math::max);
        if (object instanceof ZString) interned.put(((ZString) object).value(), (ZString) object);
    }

    @Override
    public ZObject remove(long oid) {
        ZObject removed = objects.remove(oid);
        if (removed instanceof ZString) {
            ZString s = (ZString) removed;
            if (interned.get(s.value()) == s) interned.remove(s.value());
        }
        return removed;
    }

    /** 按内容驻留字符串：字面量在表内共享同一 oid。 */
    @Override
    public ZString intern(String value) {
        String text = value == null ? "" : value;
        return interned.computeIfAbsent(text, key -> {
            ZString s = new ZString(nextOid.getAndIncrement(), key);
            objects.put(s.oid, s);
            return s;
        });
    }

    /** 驻留池是 GC 常驻根，避免字面量被回收。 */
    @Override
    public Iterable<Object> roots() {
        return new ArrayList<Object>(interned.values());
    }

    public List<ZObject> ofClass(String className) {
        List<ZObject> result = new ArrayList<>();
        for (ZObject o : objects.values()) if (o.className.equals(className)) result.add(o);
        return result;
    }

    @Override
    public List<ZObject> all() {
        return new ArrayList<>(objects.values());
    }

    public int count(String className) {
        return ofClass(className).size();
    }

    /** 深拷贝对象；引用字段按 oid 重新解析到副本，并重建字符串驻留表。 */
    public ObjectStore copy() {
        ObjectStore copy = new ObjectStore();
        copy.nextOid.set(this.nextOid.get());
        for (ZObject src : objects.values()) {
            ZObject dst = src instanceof ZString
                    ? new ZString(src.oid, ((ZString) src).value())
                    : new ZObject(src.oid, src.className);
            copy.objects.put(src.oid, dst);
            if (dst instanceof ZString) copy.interned.put(((ZString) dst).value(), (ZString) dst);
        }
        for (ZObject src : objects.values()) {
            ZObject dst = copy.objects.get(src.oid);
            for (Map.Entry<String, Object> e : src.fields.entrySet()) {
                Object v = e.getValue();
                if (v instanceof ZObject) {
                    ZObject refCopy = copy.objects.get(((ZObject) v).oid);
                    dst.fields.put(e.getKey(), refCopy == null ? v : refCopy);
                } else {
                    dst.fields.put(e.getKey(), v);
                }
            }
        }
        return copy;
    }

    /** 用 catalog 的字段类型把 JSON 还原为 ZObject。引用先置空，二阶段再解析。 */
    public static ObjectStore fromJson(Map<String, Object> root, Catalog catalog) {
        ObjectStore store = new ObjectStore();
        List<Object> rows = Json.asArray(root.get("objects"));
        // 先建所有对象壳
        for (Object item : rows) {
            Map<String, Object> row = Json.asObject(item);
            long oid = Json.num(row, "oid");
            String className = Json.str(row, "className");
            ZObject obj = "String".equals(className)
                    ? new ZString(oid, Json.str(row, "value"))
                    : new ZObject(oid, className);
            store.objects.put(oid, obj);
            if (obj instanceof ZString) store.interned.put(((ZString) obj).value(), (ZString) obj);
        }
        // 再填字段，引用按 oid 解析
        for (Object item : rows) {
            Map<String, Object> row = Json.asObject(item);
            ZObject object = store.objects.get(Json.num(row, "oid"));
            ClassDef def = catalog.get(object.className);
            Map<String, Object> fields = Json.asObject(row.get("fields"));
            for (Map.Entry<String, Object> e : fields.entrySet()) {
                ClassDef.FieldDef fd = def == null ? null : def.field(e.getKey());
                Object value = Values.vdecode(e.getValue(), store::get);
                if (value == null && fd != null && fd.type.kind != z.lang.ZType.Kind.REF) {
                    value = fd.defaultValue;
                }
                object.fields.put(e.getKey(), value);
            }
        }
        long maxOid = 0;
        for (ZObject o : store.objects.values()) maxOid = Math.max(maxOid, o.oid);
        store.nextOid.set(maxOid + 1);
        return store;
    }

    public Map<String, Object> toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Object> rows = new ArrayList<>();
        for (ZObject object : objects.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("oid", object.oid);
            row.put("className", object.className);
            if (object instanceof ZString) row.put("value", ((ZString) object).value());
            Map<String, Object> fields = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : object.fields.entrySet()) {
                fields.put(e.getKey(), Values.vencode(e.getValue()));
            }
            row.put("fields", fields);
            rows.add(row);
        }
        root.put("objects", rows);
        return root;
    }
}
