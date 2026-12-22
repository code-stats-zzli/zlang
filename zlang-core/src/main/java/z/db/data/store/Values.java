package z.db.data.store;

import z.runtime.ZObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/** 运行时值与 JSON 之间的编解码，保留八类型的精确宽度，引用按 oid 编码。 */
public final class Values {
    private Values() {}

    public static Object vencode(Object value) {
        if (value == null) return null;
        Map<String, Object> box = new LinkedHashMap<>();
        if (value instanceof Boolean) {
            box.put("$t", "bool"); box.put("v", value);
        } else if (value instanceof Byte) {
            box.put("$t", "byte"); box.put("v", ((Byte) value).longValue());
        } else if (value instanceof Short) {
            box.put("$t", "short"); box.put("v", ((Short) value).longValue());
        } else if (value instanceof Character) {
            box.put("$t", "char"); box.put("v", String.valueOf(value));
        } else if (value instanceof Integer) {
            box.put("$t", "int"); box.put("v", ((Integer) value).longValue());
        } else if (value instanceof Long) {
            box.put("$t", "long"); box.put("v", value);
        } else if (value instanceof Float) {
            box.put("$t", "float"); box.put("v", ((Float) value).doubleValue());
        } else if (value instanceof Double) {
            box.put("$t", "double"); box.put("v", value);
        } else if (value instanceof String) {
            box.put("$t", "string"); box.put("v", value);
        } else if (value instanceof ZObject) {
            box.put("$ref", ((ZObject) value).oid);
        } else {
            throw new IllegalArgumentException("无法持久化的值: " + value.getClass().getName());
        }
        return box;
    }

    public static Object vdecode(Object encoded) {
        return vdecode(encoded, null);
    }

    public static Object vdecode(Object encoded, Function<Long, ZObject> refResolver) {
        if (encoded == null) return null;
        Map<String, Object> box = Json.asObject(encoded);
        Object ref = box.get("$ref");
        if (ref != null) {
            long oid = ((Number) ref).longValue();
            return refResolver == null ? null : refResolver.apply(oid);
        }
        String tag = Json.str(box, "$t");
        Object v = box.get("v");
        switch (tag) {
            case "bool": return v;
            case "byte": return ((Number) v).byteValue();
            case "short": return ((Number) v).shortValue();
            case "char": {
                String s = String.valueOf(v);
                return s.isEmpty() ? '\0' : s.charAt(0);
            }
            case "int": return ((Number) v).intValue();
            case "long": return ((Number) v).longValue();
            case "float": return ((Number) v).floatValue();
            case "double": return ((Number) v).doubleValue();
            case "string": return String.valueOf(v);
            default: throw new IllegalArgumentException("未知值标签: " + tag);
        }
    }
}