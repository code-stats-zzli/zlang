package z.lang;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class ZType implements Serializable {
    public enum Kind { BYTE, SHORT, INT, LONG, FLOAT, DOUBLE, CHAR, BOOLEAN, VOID, REF, ARRAY, WILDCARD }

    public final Kind kind;
    public final String className;
    /** 数组元素类型；仅 kind == ARRAY 时非空。 */
    public final ZType elementType;
    /** 泛型实参；仅带类型实参的 REF 非空。 */
    public final List<ZType> typeArgs;
    /** 通配符上界（? extends T）；kind == WILDCARD 时可为 null（表示 ? 无上界，等价 Object）。 */
    public final ZType wildUpper;
    /** 通配符下界（? super T）；kind == WILDCARD 时可为 null。 */
    public final ZType wildLower;

    private ZType(Kind kind, String className, ZType elementType, List<ZType> typeArgs,
                  ZType wildUpper, ZType wildLower) {
        this.kind = kind;
        this.className = className;
        this.elementType = elementType;
        this.typeArgs = typeArgs == null ? Collections.emptyList() : Collections.unmodifiableList(typeArgs);
        this.wildUpper = wildUpper;
        this.wildLower = wildLower;
    }

    public static final ZType BYTE = new ZType(Kind.BYTE, null, null, null, null, null);
    public static final ZType SHORT = new ZType(Kind.SHORT, null, null, null, null, null);
    public static final ZType INT = new ZType(Kind.INT, null, null, null, null, null);
    public static final ZType LONG = new ZType(Kind.LONG, null, null, null, null, null);
    public static final ZType FLOAT = new ZType(Kind.FLOAT, null, null, null, null, null);
    public static final ZType DOUBLE = new ZType(Kind.DOUBLE, null, null, null, null, null);
    public static final ZType CHAR = new ZType(Kind.CHAR, null, null, null, null, null);
    public static final ZType BOOLEAN = new ZType(Kind.BOOLEAN, null, null, null, null, null);
    public static final ZType VOID = new ZType(Kind.VOID, null, null, null, null, null);
    public static final ZType NULL = new ZType(Kind.REF, null, null, null, null, null);
    /** 标准库 String 类：是引用类型，不新增 Kind，保持八基本类型边界。 */
    public static final ZType STRING = ref("String");
    /** 泛型擦除后的对象引用类型（对应 Object）。 */
    public static final ZType OBJECT = ref(null);

    public static ZType ref(String className) {
        return new ZType(Kind.REF, className, null, null, null, null);
    }

    public static ZType generic(String className, List<ZType> args) {
        if (className == null || args == null || args.isEmpty()) return ref(className);
        return new ZType(Kind.REF, className, null, new ArrayList<>(args), null, null);
    }

    public static ZType array(ZType elementType) {
        if (elementType == null) throw new IllegalArgumentException("数组元素类型不能为空");
        return new ZType(Kind.ARRAY, null, elementType, null, null, null);
    }

    /** 仅替换引用类名，保留泛型实参（用于内部类短名展开）。 */
    public ZType rename(String newClassName) {
        if (kind != Kind.REF) return this;
        return generic(newClassName, typeArgs);
    }

    /** 通配符类型：?、? extends T（upper）、? super T（lower）。 */
    public static ZType wildcard(ZType upper, ZType lower) {
        return new ZType(Kind.WILDCARD, null, null, null, upper, lower);
    }

    /** 无界通配符 ?，等价于 ? extends Object。 */
    public static final ZType UNBOUNDED_WILDCARD = wildcard(null, null);

    /** 类型擦除：泛型实参退化为无类名引用，数组元素递归擦除，通配符退化为上界（无上界为 Object）。 */
    public ZType erase() {
        if (kind == Kind.ARRAY) return array(elementType.erase());
        if (kind == Kind.WILDCARD) return wildUpper != null ? wildUpper.erase() : OBJECT;
        if (kind == Kind.REF && !typeArgs.isEmpty()) return ref(className);
        return this;
    }

    /** 从文本还原类型：八类型 / void / null / array:T / ref:ClassName<...> / wild:U:L。 */
    public static ZType parse(String text) {
        if (text == null) throw new IllegalArgumentException("类型文本为空");
        String t = text.trim();
        if (t.startsWith("array:")) return array(parse(t.substring(6)));
        if (t.startsWith("wild:")) return parseWild(t.substring(5));
        if (t.startsWith("ref:")) return parseRef(t.substring(4));
        switch (t) {
            case "byte": return BYTE;
            case "short": return SHORT;
            case "int": return INT;
            case "long": return LONG;
            case "float": return FLOAT;
            case "double": return DOUBLE;
            case "char": return CHAR;
            case "boolean": return BOOLEAN;
            case "void": return VOID;
            case "null": return NULL;
            default: return parseRef(t);
        }
    }

    /** wild: 后接上界与下界，两个都用空串表示无。形如 wild:Number: 或 wild::Comparable 或 wild::。 */
    private static ZType parseWild(String text) {
        int colon = text.indexOf(':');
        String upper = colon < 0 ? text : text.substring(0, colon);
        String lower = colon < 0 ? "" : text.substring(colon + 1);
        ZType u = upper.isEmpty() ? null : parse(upper);
        ZType l = lower.isEmpty() ? null : parse(lower);
        return wildcard(u, l);
    }

    private static ZType parseRef(String text) {
        if ("Object".equals(text)) return OBJECT;
        if ("?".equals(text)) return UNBOUNDED_WILDCARD;
        int lt = text.indexOf('<');
        if (lt < 0 || !text.endsWith(">")) return ref(text);
        String name = text.substring(0, lt);
        String inner = text.substring(lt + 1, text.length() - 1);
        List<ZType> args = new ArrayList<>();
        for (String part : splitTypeArgs(inner)) args.add(parse(part.trim()));
        return generic(name, args);
    }

    /** 按顶层逗号切分类型实参（泛型可嵌套）。 */
    private static List<String> splitTypeArgs(String inner) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            if (c == '<') depth++;
            else if (c == '>') depth--;
            else if (c == ',' && depth == 0) { out.add(cur.toString()); cur.setLength(0); continue; }
            cur.append(c);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    /** 持久化用的稳定文本形式。 */
    public String persist() {
        if (kind == Kind.ARRAY) return "array:" + elementType.persist();
        if (kind == Kind.WILDCARD) {
            return "wild:" + (wildUpper == null ? "" : wildUpper.persist())
                    + ":" + (wildLower == null ? "" : wildLower.persist());
        }
        if (kind == Kind.REF && className == null) return "Object";
        if (kind == Kind.REF && className != null) {
            if (typeArgs.isEmpty()) return "ref:" + className;
            StringBuilder sb = new StringBuilder("ref:").append(className).append('<');
            for (int i = 0; i < typeArgs.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(typeArgs.get(i).persist());
            }
            return sb.append('>').toString();
        }
        return toString();
    }

    public static ZType from(TokenType token) {
        switch (token) {
            case BYTE: return BYTE;
            case SHORT: return SHORT;
            case INT: return INT;
            case LONG: return LONG;
            case FLOAT: return FLOAT;
            case DOUBLE: return DOUBLE;
            case CHAR: return CHAR;
            case BOOLEAN: return BOOLEAN;
            case VOID: return VOID;
            default: throw new IllegalArgumentException("不是类型 token: " + token);
        }
    }

    public boolean isNumeric() {
        return isIntegral() || kind == Kind.FLOAT || kind == Kind.DOUBLE;
    }

    public boolean isIntegral() {
        return kind == Kind.BYTE || kind == Kind.SHORT || kind == Kind.INT
                || kind == Kind.LONG || kind == Kind.CHAR;
    }

    public boolean isReference() {
        return kind == Kind.REF || kind == Kind.ARRAY;
    }

    public boolean isArray() { return kind == Kind.ARRAY; }

    public boolean isString() {
        return Kind.REF == kind && "String".equals(className);
    }

    public boolean isVoid() {
        return kind == Kind.VOID;
    }

    public int rank() {
        switch (kind) {
            case BYTE: case SHORT: case CHAR: return 1;
            case INT: return 2;
            case LONG: return 3;
            case FLOAT: return 4;
            case DOUBLE: return 5;
            default: return -1;
        }
    }

    public Object zeroValue() {
        switch (kind) {
            case BYTE: return (byte) 0;
            case SHORT: return (short) 0;
            case INT: return 0;
            case LONG: return 0L;
            case FLOAT: return 0.0f;
            case DOUBLE: return 0.0d;
            case CHAR: return '\0';
            case BOOLEAN: return false;
            case REF: case ARRAY: return null;
            default: throw new IllegalStateException("void 没有零值");
        }
    }

    public String descriptor() {
        if (kind == Kind.ARRAY) return elementType.descriptor() + "[]";
        if (kind == Kind.WILDCARD) {
            if (wildLower != null) return "? super " + wildLower.descriptor();
            if (wildUpper != null) return "? extends " + wildUpper.descriptor();
            return "?";
        }
        if (className == null) return kind.name().toLowerCase();
        if (typeArgs.isEmpty()) return className;
        StringBuilder sb = new StringBuilder(className).append('<');
        for (int i = 0; i < typeArgs.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(typeArgs.get(i).descriptor());
        }
        return sb.append('>').toString();
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof ZType)) return false;
        ZType other = (ZType) o;
        return kind == other.kind && Objects.equals(className, other.className)
                && Objects.equals(elementType, other.elementType)
                && Objects.equals(typeArgs, other.typeArgs)
                && Objects.equals(wildUpper, other.wildUpper)
                && Objects.equals(wildLower, other.wildLower);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, className, elementType, typeArgs, wildUpper, wildLower);
    }

    @Override
    public String toString() {
        return descriptor();
    }
}
