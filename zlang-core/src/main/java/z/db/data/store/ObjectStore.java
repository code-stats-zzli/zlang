package z.db.data.store;

import z.runtime.ZObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 对象表：oid 到对象的索引，提供事务深拷贝与按类查询。 */
public final class ObjectStore {
    private final Map<Long, ZObject> objects = new LinkedHashMap<>();
    private long nextOid = 1;

    public ZObject get(long oid) {
        return objects.get(oid);
    }

    public boolean contains(long oid) {
        return objects.containsKey(oid);
    }

    /** 每个对象表独立分配 oid，避免多个 .zrun 目录共享全局计数器冲突。 */
    public long allocateOid() {
        return nextOid++;
    }

    public void put(ZObject object) {
        objects.put(object.oid, object);
        if (nextOid <= object.oid) nextOid = object.oid + 1;
        // 同步全局计数器，供 Z2 解释器在方法内 new 对象时尽量不冲突
        if (ZObject.nextOid() <= object.oid) ZObject.setNextOid(object.oid + 1);
    }

    public ZObject remove(long oid) {
        return objects.remove(oid);
    }

    public List<ZObject> ofClass(String className) {
        List<ZObject> result = new ArrayList<>();
        for (ZObject o : objects.values()) if (o.className.equals(className)) result.add(o);
        return result;
    }

    public List<ZObject> all() {
        return new ArrayList<>(objects.values());
    }

    public int count(String className) {
        return ofClass(className).size();
    }

    /** 深拷贝对象；引用字段按 oid 重新解析到副本。 */
    public ObjectStore copy() {
        ObjectStore copy = new ObjectStore();
        copy.nextOid = this.nextOid;
        for (ZObject src : objects.values()) {
            ZObject dst = new ZObject(src.oid, src.className);
            copy.objects.put(src.oid, dst);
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
            store.objects.put(oid, new ZObject(oid, className));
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
        store.nextOid = maxOid + 1;
        ZObject.setNextOid(maxOid + 1);
        return store;
    }

    public Map<String, Object> toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Object> rows = new ArrayList<>();
        for (ZObject object : objects.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("oid", object.oid);
            row.put("className", object.className);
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