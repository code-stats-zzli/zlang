package z.lang;

import java.io.Serializable;
import java.util.Objects;

public final class ZType implements Serializable {
    public enum Kind { BYTE, SHORT, INT, LONG, FLOAT, DOUBLE, CHAR, BOOLEAN, VOID, REF }

    public final Kind kind;
    public final String className;

    private ZType(Kind kind, String className) {
        this.kind = kind;
        this.className = className;
    }

    public static final ZType BYTE = new ZType(Kind.BYTE, null);
    public static final ZType SHORT = new ZType(Kind.SHORT, null);
    public static final ZType INT = new ZType(Kind.INT, null);
    public static final ZType LONG = new ZType(Kind.LONG, null);
    public static final ZType FLOAT = new ZType(Kind.FLOAT, null);
    public static final ZType DOUBLE = new ZType(Kind.DOUBLE, null);
    public static final ZType CHAR = new ZType(Kind.CHAR, null);
    public static final ZType BOOLEAN = new ZType(Kind.BOOLEAN, null);
    public static final ZType VOID = new ZType(Kind.VOID, null);
    public static final ZType NULL = new ZType(Kind.REF, null);
    /** 标准库 String 类：是引用类型，不新增 Kind，保持八基本类型边界。 */
    public static final ZType STRING = ref("String");

    public static ZType ref(String className) {
        return new ZType(Kind.REF, className);
    }

    /** 从文本还原类型：八类型 / void / null / ref:ClassName。 */
    public static ZType parse(String text) {
        if (text == null) throw new IllegalArgumentException("类型文本为空");
        String t = text.trim();
        if (t.startsWith("ref:")) return ref(t.substring(4));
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
            default: return ref(t);
        }
    }

    /** 持久化用的稳定文本形式。 */
    public String persist() {
        return isReference() ? "ref:" + className : toString();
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
        return kind == Kind.REF;
    }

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
            case REF: return null;
            default: throw new IllegalStateException("void 没有零值");
        }
    }

    public String descriptor() {
        return className == null ? kind.name().toLowerCase() : className;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof ZType)) return false;
        ZType other = (ZType) o;
        return kind == other.kind && Objects.equals(className, other.className);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, className);
    }

    @Override
    public String toString() {
        return className == null ? kind.name().toLowerCase() : className;
    }
}
