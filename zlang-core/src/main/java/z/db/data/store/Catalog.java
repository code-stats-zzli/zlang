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

    public void put(ClassDef def) {
        classes.put(def.name, def);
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
            ClassDef src = e.getValue();
            ClassDef dst = new ClassDef(src.name, src.version, src.source);
            for (ClassDef.FieldDef f : src.fields) {
                dst.fields.add(new ClassDef.FieldDef(f.name, f.type, f.defaultValue, f.slot));
            }
            for (ClassDef.MethodDef m : src.methods) {
                dst.methods.add(new ClassDef.MethodDef(m.name, m.descriptor, m.source));
            }
            copy.classes.put(e.getKey(), dst);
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