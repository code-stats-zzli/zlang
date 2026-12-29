package z.interop.j8;

import z.lang.ZType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Java 8 → Z 标准库映射表（TSL-J8 P2/P3）。
 *
 * <p>只做静态名称与描述符映射，不执行任何宿主反射；未列入映射的 {@code java.*}
 * 类由调用方给出明确诊断，或经白名单 extern 降级（P3）。</p>
 */
public final class StdlibMapper {
    private static final Map<String, String> CLASS_MAP = new HashMap<>();
    private static final Map<String, String> METHOD_MAP = new HashMap<>();

    static {
        // java.lang → Z 内置 String / Object 与 std.lang.*
        CLASS_MAP.put("java.lang.String", "String");
        CLASS_MAP.put("java.lang.Object", "Object");
        CLASS_MAP.put("java.lang.System", "std.lang.System");
        CLASS_MAP.put("java.lang.Integer", "std.lang.Integer");
        CLASS_MAP.put("java.lang.Boolean", "std.lang.Boolean");
        CLASS_MAP.put("java.lang.Character", "std.lang.Character");
        CLASS_MAP.put("java.lang.Byte", "std.lang.Byte");
        CLASS_MAP.put("java.lang.Short", "std.lang.Short");
        CLASS_MAP.put("java.lang.Long", "std.lang.Long");
        CLASS_MAP.put("java.lang.Float", "std.lang.Float");
        CLASS_MAP.put("java.lang.Double", "std.lang.Double");
        CLASS_MAP.put("java.lang.StringBuilder", "std.lang.StringBuilder");
        CLASS_MAP.put("java.lang.Thread", "std.lang.Thread");
        CLASS_MAP.put("java.lang.Runnable", "std.lang.Runnable");
        CLASS_MAP.put("java.lang.Throwable", "Throwable");
        CLASS_MAP.put("java.lang.Exception", "Exception");
        CLASS_MAP.put("java.lang.RuntimeException", "RuntimeException");
        CLASS_MAP.put("java.lang.IllegalArgumentException", "IllegalArgumentException");
        CLASS_MAP.put("java.lang.IllegalStateException", "IllegalStateException");
        CLASS_MAP.put("java.lang.IndexOutOfBoundsException", "IndexOutOfBoundsException");
        CLASS_MAP.put("java.lang.ArrayIndexOutOfBoundsException", "std.lang.ArrayIndexOutOfBoundsException");
        CLASS_MAP.put("java.lang.NullPointerException", "NullPointerException");
        CLASS_MAP.put("java.lang.ArithmeticException", "ArithmeticException");
        CLASS_MAP.put("java.lang.UnsupportedOperationException", "UnsupportedOperationException");
        CLASS_MAP.put("java.lang.AssertionError", "AssertionError");
        CLASS_MAP.put("java.lang.Error", "Error");
        CLASS_MAP.put("java.lang.ClassCastException", "std.lang.ClassCastException");

        // java.io / java.util → std.io / std.util
        CLASS_MAP.put("java.io.PrintStream", "std.io.PrintStream");
        CLASS_MAP.put("java.io.OutputStream", "std.io.OutputStream");
        CLASS_MAP.put("java.io.InputStream", "std.io.InputStream");
        CLASS_MAP.put("java.io.IOException", "std.io.IOException");
        CLASS_MAP.put("java.util.ArrayList", "std.util.ArrayList");
        CLASS_MAP.put("java.util.LinkedList", "std.util.LinkedList");
        CLASS_MAP.put("java.util.HashMap", "std.util.HashMap");
        CLASS_MAP.put("java.util.LinkedHashMap", "std.util.LinkedHashMap");
        CLASS_MAP.put("java.util.HashSet", "std.util.HashSet");
        CLASS_MAP.put("java.util.TreeMap", "std.util.TreeMap");
        CLASS_MAP.put("java.util.TreeSet", "std.util.TreeSet");
        CLASS_MAP.put("java.util.Arrays", "std.util.Arrays");
        CLASS_MAP.put("java.util.Collections", "std.util.Collections");
        CLASS_MAP.put("java.util.Objects", "std.util.Objects");
        CLASS_MAP.put("java.util.Comparator", "std.util.Comparator");
        CLASS_MAP.put("java.util.Iterator", "std.util.Iterator");
        CLASS_MAP.put("java.util.List", "std.util.List");
        CLASS_MAP.put("java.util.Map", "std.util.Map");
        CLASS_MAP.put("java.util.Set", "std.util.Set");
        CLASS_MAP.put("java.util.Optional", "std.util.Optional");

        // String 方法命名差异：Java 驼峰 → Z 内置短名
        METHOD_MAP.put("java.lang.String.toUpperCase", "toUpper");
        METHOD_MAP.put("java.lang.String.toLowerCase", "toLower");
        METHOD_MAP.put("java.lang.String.equalsIgnoreCase", "equalsIgnoreCase");
        METHOD_MAP.put("java.lang.String.toString", "toString");
    }

    private StdlibMapper() {}

    /** 映射类名；返回 null 表示不在受支持映射表内（且非 jar 内类）。 */
    public static String mapClass(String javaName) {
        if (javaName == null || javaName.isEmpty()) return null;
        String name = javaName.replace('/', '.');
        if (CLASS_MAP.containsKey(name)) return CLASS_MAP.get(name);
        if (name.startsWith("java.")) return null;
        // jar 内类以短名纳入统一 Catalog：使 SQL CREATE/ALTER CLASS 与 AST 类名一致。
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1) : name;
    }

    /** 映射方法名；未特别声明时保持原名。 */
    public static String mapMethod(String owner, String name, String descriptor) {
        if (owner == null) return name;
        String key = owner + "." + name;
        String mapped = METHOD_MAP.get(key);
        return mapped == null ? name : mapped;
    }

    /** 将 JVM 描述符转为 ZType；不认识的 Java 标准类统一退化为 OBJECT。 */
    public static ZType descriptorToType(String desc) {
        if (desc == null || desc.isEmpty()) return ZType.VOID;
        int pos = 0;
        ZType t = readType(desc, pos);
        return t == null ? ZType.OBJECT : t;
    }

    private static ZType readType(String desc, int pos) {
        if (pos >= desc.length()) return null;
        char c = desc.charAt(pos);
        switch (c) {
            case 'B': return ZType.BYTE;
            case 'S': return ZType.SHORT;
            case 'I': return ZType.INT;
            case 'J': return ZType.LONG;
            case 'F': return ZType.FLOAT;
            case 'D': return ZType.DOUBLE;
            case 'C': return ZType.CHAR;
            case 'Z': return ZType.BOOLEAN;
            case 'V': return ZType.VOID;
            case '[': {
                ZType elem = readType(desc, pos + 1);
                return elem == null ? null : ZType.array(elem);
            }
            case 'L': {
                int semi = desc.indexOf(';', pos + 1);
                if (semi < 0) return null;
                String raw = desc.substring(pos + 1, semi).replace('/', '.');
                String mapped = mapClass(raw);
                if (mapped == null || "Object".equals(mapped)) return ZType.OBJECT;
                return ZType.ref(mapped);
            }
            default: return null;
        }
    }

    public static List<ZType> descriptorToParams(String desc) {
        List<ZType> out = new ArrayList<>();
        if (desc == null) return out;
        int lp = desc.indexOf('(');
        int rp = desc.indexOf(')');
        if (lp < 0 || rp <= lp) return out;
        int pos = lp + 1;
        while (pos < rp) {
            int start = pos;
            while (pos < rp && desc.charAt(pos) == '[') pos++;
            if (pos >= rp) break;
            char c = desc.charAt(pos);
            if (c == 'L') {
                int semi = desc.indexOf(';', pos);
                pos = semi < 0 ? rp : semi + 1;
            } else {
                pos++;
            }
            ZType t = readType(desc, start);
            if (t != null) out.add(t);
        }
        return out;
    }

    public static ZType descriptorToReturn(String desc) {
        if (desc == null) return ZType.VOID;
        int rp = desc.indexOf(')');
        return rp < 0 ? ZType.VOID : descriptorToType(desc.substring(rp + 1));
    }

    /** 将类/字段/方法描述符中的 Java 类名替换为 Z 映射名。 */
    public static String mapDescriptor(String desc) {
        if (desc == null) return null;
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < desc.length()) {
            char c = desc.charAt(i);
            if (c == 'L') {
                int semi = desc.indexOf(';', i + 1);
                if (semi < 0) { sb.append(desc.substring(i)); break; }
                String raw = desc.substring(i + 1, semi).replace('/', '.');
                String mapped = mapClass(raw);
                sb.append('L').append(mapped == null ? raw : mapped.replace('.', '/')).append(';');
                i = semi + 1;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    /** 返回受支持的 java.* 映射清单（用于兼容报告）。 */
    public static Map<String, String> supportedClasses() {
        return java.util.Collections.unmodifiableMap(CLASS_MAP);
    }

    /**
     * 将未纳入 Z 标准类的 java.* 静态方法降级为原生白名单 extern。
     * 返回 null 表示无对应白名单；所有返回值必须再经 NativeRegistry.find 校验。
     */
    public static String externFor(String owner, String name, String descriptor) {
        if (owner == null || name == null) return null;
        if ("java.lang.Math".equals(owner)) {
            if ("abs".equals(name) && "(I)I".equals(descriptor)) return "math.abs";
            if ("min".equals(name) && "(II)I".equals(descriptor)) return "math.min";
            if ("max".equals(name) && "(II)I".equals(descriptor)) return "math.max";
            if ("sqrt".equals(name) && "(D)D".equals(descriptor)) return "math.sqrt";
            if ("pow".equals(name) && "(DD)D".equals(descriptor)) return "math.pow";
            if ("sin".equals(name) && "(D)D".equals(descriptor)) return "math.sin";
            if ("cos".equals(name) && "(D)D".equals(descriptor)) return "math.cos";
            if ("tan".equals(name) && "(D)D".equals(descriptor)) return "math.tan";
            if ("log".equals(name) && "(D)D".equals(descriptor)) return "math.log";
            if ("exp".equals(name) && "(D)D".equals(descriptor)) return "math.exp";
            if ("random".equals(name) && "()D".equals(descriptor)) return "math.random";
        }
        if ("java.lang.System".equals(owner)) {
            if ("currentTimeMillis".equals(name) && "()J".equals(descriptor)) return "time.millis";
            if ("nanoTime".equals(name) && "()J".equals(descriptor)) return "time.nanos";
        }
        return null;
    }
}
