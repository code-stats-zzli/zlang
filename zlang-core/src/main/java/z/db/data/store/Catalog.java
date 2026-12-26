package z.db.data.store;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 类定义目录：按类名维护 schema，支持事务所需的深拷贝。 */
public final class Catalog {
    private final Map<String, ClassDef> classes = new LinkedHashMap<>();

    public ClassDef get(String name) {
        return classes.get(name);
    }

    public boolean has(String name) {
        return classes.containsKey(name);
    }

    /** 写入类定义；已存在的只读类不可覆盖，非 USER 来源强制 readonly。 */
    public void put(ClassDef def) {
        ClassDef existing = classes.get(def.name);
        if (existing != null && existing.readonly) {
            throw new IllegalArgumentException("类 " + def.name + " 为只读（origin=" + existing.origin + "）");
        }
        if (def.origin != ClassDef.Origin.USER) def.readonly = true;
        classes.put(def.name, def);
    }

    /** 注册项目自有类（可写）。 */
    public void putUser(ClassDef def) {
        def.origin = ClassDef.Origin.USER;
        def.readonly = false;
        put(def);
    }

    /** 注册依赖 / 标准库类（只读；仅由加载器与受控升级入口调用）。 */
    public void putDependency(ClassDef def) {
        if (def.origin == ClassDef.Origin.USER) {
            throw new IllegalArgumentException("依赖类不能使用 USER 来源: " + def.name);
        }
        def.readonly = true;
        put(def);
    }

    public ClassDef remove(String name) {
        return classes.remove(name);
    }

    public List<String> names() {
        return new ArrayList<>(classes.keySet());
    }

    public List<ClassDef> all() {
        return new ArrayList<>(classes.values());
    }

    public int size() {
        return classes.size();
    }

    public Catalog copy() {
        Catalog copy = new Catalog();
        for (Map.Entry<String, ClassDef> e : classes.entrySet()) {
            copy.classes.put(e.getKey(), e.getValue().copy());
        }
        return copy;
    }

    public Map<String, Object> toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Object> items = new ArrayList<>();
        for (ClassDef def : classes.values()) items.add(def.toJson());
        root.put("classes", items);
        return root;
    }

    public static Catalog fromJson(Map<String, Object> root) {
        Catalog catalog = new Catalog();
        for (Object item : Json.asArray(root.get("classes"))) {
            ClassDef def = ClassDef.fromJson(Json.asObject(item));
            catalog.classes.put(def.name, def);
        }
        return catalog;
    }
}