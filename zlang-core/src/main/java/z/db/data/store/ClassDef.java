package z.db.data.store;

import z.lang.ZType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 类定义（schema）。事实源是结构化字段/方法，Z2 源码按此渲染后再交给 Parser/Sema 校验。 */
public final class ClassDef {
    public static final String FORMAT = "zclass/2";

    public final String name;
    public int version;
    public String source;
    public final List<FieldDef> fields = new ArrayList<>();
    public final List<MethodDef> methods = new ArrayList<>();

    public ClassDef(String name, int version, String source) {
        this.name = name;
        this.version = version;
        this.source = source;
    }

    public FieldDef field(String fieldName) {
        for (FieldDef f : fields) if (f.name.equals(fieldName)) return f;
        return null;
    }

    public MethodDef method(String methodName) {
        for (MethodDef m : methods) if (m.name.equals(methodName)) return m;
        return null;
    }

    /** 按方法名与参数个数选择重载（用于 RUN CLASS 等 SQL 入口）。 */
    public MethodDef method(String methodName, int argCount) {
        for (MethodDef m : methods) {
            if (!m.name.equals(methodName)) continue;
            int open = m.descriptor.indexOf('(');
            int close = m.descriptor.indexOf(')');
            if (open < 0 || close < open) continue;
            String params = m.descriptor.substring(open + 1, close).trim();
            int count = params.isEmpty() ? 0 : params.split(",").length;
            if (count == argCount) return m;
        }
        return method(methodName);
    }

    public int slotOf(String fieldName) {
        FieldDef f = field(fieldName);
        return f == null ? -1 : f.slot;
    }

    public void reindexSlots() {
        for (int i = 0; i < fields.size(); i++) fields.get(i).slot = i;
    }

    public Map<String, Object> toJson() {
        Map<String, Object> root = new java.util.LinkedHashMap<>();
        root.put("format", FORMAT);
        root.put("name", name);
        root.put("version", version);
        root.put("source", source == null ? "" : source);
        List<Object> fs = new ArrayList<>();
        for (FieldDef f : fields) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("name", f.name);
            m.put("type", f.type.persist());
            Object defVal = f.defaultValue instanceof z.runtime.ZString
                    ? ((z.runtime.ZString) f.defaultValue).value() : f.defaultValue;
            m.put("default", Values.vencode(defVal));
            m.put("slot", f.slot);
            fs.add(m);
        }
        root.put("fields", fs);
        List<Object> ms = new ArrayList<>();
        for (MethodDef d : methods) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("name", d.name);
            m.put("descriptor", d.descriptor);
            m.put("source", d.source);
            ms.add(m);
        }
        root.put("methods", ms);
        return root;
    }

    public static ClassDef fromJson(Map<String, Object> root) {
        String name = Json.str(root, "name");
        int version = (int) Json.num(root, "version");
        String source = Json.str(root, "source");
        ClassDef def = new ClassDef(name, version, source);
        for (Object item : Json.asArray(root.get("fields"))) {
            Map<String, Object> fm = Json.asObject(item);
            ZType type = ZType.parse(Json.str(fm, "type"));
            Object defaultValue = Values.vdecode(fm.get("default"));
            FieldDef field = new FieldDef(Json.str(fm, "name"), type, defaultValue,
                    (int) Json.num(fm, "slot"));
            def.fields.add(field);
        }
        for (Object item : Json.asArray(root.get("methods"))) {
            Map<String, Object> mm = Json.asObject(item);
            def.methods.add(new MethodDef(Json.str(mm, "name"), Json.str(mm, "descriptor"),
                    Json.str(mm, "source")));
        }
        return def;
    }

    public static final class FieldDef {
        public final String name;
        public final ZType type;
        /** 已转换为目标类型的 Java 值（Byte/Short/Integer/Long/Float/Double/Character/Boolean/ZObject/null）。 */
        public final Object defaultValue;
        public int slot;

        public FieldDef(String name, ZType type, Object defaultValue, int slot) {
            this.name = name;
            this.type = type;
            this.defaultValue = defaultValue;
            this.slot = slot;
        }
    }

    public static final class MethodDef {
        public final String name;
        public final String descriptor;
        public final String source;

        public MethodDef(String name, String descriptor, String source) {
            this.name = name;
            this.descriptor = descriptor;
            this.source = source;
        }
    }
}