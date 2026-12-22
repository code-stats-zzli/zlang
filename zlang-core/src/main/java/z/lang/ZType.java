package z.lang;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class ZType implements Serializable {
    public enum Kind { BYTE, SHORT, INT, LONG, FLOAT, DOUBLE, CHAR, BOOLEAN, VOID, REF, ARRAY }

    public final Kind kind;
    public final String className;
    /** 数组元素类型；仅 kind == ARRAY 时非空。 */
    public final ZType elementType;
    /** 泛型实参；仅带类型实参的 REF 非空。 */
    public final List<ZType> typeArgs;

    private ZType(Kind kind, String className, ZType elementType, List<ZType> typeArgs) {
        this.kind = kind;
        this.className = className;
        this.elementType = elementType;
        this.typeArgs = typeArgs == null ? Collections.emptyList() : Collections.unmodifiableList(typeArgs);
    }

    public static final ZType BYTE = new ZType(Kind.BYTE, null, null, null);
    public static final ZType SHORT = new ZType(Kind.SHORT, null, null, null);
    public static final ZType INT = new ZType(Kind.INT, null, null, null);
    public static final ZType LONG = new ZType(Kind.LONG, null, null, null);
    public static final ZType FLOAT = new ZType(Kind.FLOAT, null, null, null);
    public static final ZType DOUBLE = new ZType(Kind.DOUBLE, null, null, null);
    public static final ZType CHAR = new ZType(Kind.CHAR, null, null, null);
    public static final ZType BOOLEAN = new ZType(Kind.BOOLEAN, null, null, null);
    public static final ZType VOID = new ZType(Kind.VOID, null, null, null);
    public static final ZType NULL = new ZType(Kind.REF, null, null, null);
    /** 标准库 String 类：是引用类型，不新增 Kind，保持八基本类型边界。 */
    public static final ZType STRING = ref("String");
    /** 泛型擦除后的对象引用类型（对应 Object）。 */
    public static final ZType OBJECT = ref(null);

    public static ZType ref(String className) {
        return new ZType(Kind.REF, className, null, null);
    }

    public static ZType generic(String className, List<ZType> args) {
        if (className == null || args == null || args.isEmpty()) return ref(className);
        return new ZType(Kind.REF, className, null, new ArrayList<>(args));
    }

    public static ZType array(ZType elementType) {
        if (elementType == null) throw new IllegalArgumentException("数组元素类型不能为空");
        return new ZType(Kind.ARRAY, null, elementType, null);
    }

    /** 类型擦除：泛型实参退化为无类名引用，数组元素递归擦除。 */
    public ZType erase() {
        if (kind == Kind.ARRAY) return array(elementType.erase());
        if (kind == Kind.REF && !typeArgs.isEmpty()) return ref(className);
        return this;
    }

    /** 从文本还原类型：八类型 / void / null / array:T / ref:ClassName<...>。 */
    public static ZType parse(String text) {
        if (text == null) throw new IllegalArgumentException("类型文本为空");
        String t = text.trim();
        if (t.startsWith("array:")) return array(parse(t.substring(6)));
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

    private static ZType parseRef(String text) {
        if ("Object".equals(text)) return OBJECT;
        int lt = text.indexOf('<');
        if (lt < 0 || !text.endsWith(">")) return ref(text);
        String name = text.substring(0, lt);
        String[] parts = text.substring(lt + 1, text.length() - 1).split(",");
        List<ZType> args = new ArrayList<>();
        for (String part : parts) args.add(parse(part));
        return generic(name, args);
    }

    /** 持久化用的稳定文本形式。 */
    public String persist() {
        if (kind == Kind.ARRAY) return "array:" + elementType.persist();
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
                && Objects.equals(typeArgs, other.typeArgs);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, className, elementType, typeArgs);
    }

    @Override
    public String toString() {
        return descriptor();
    }
}
