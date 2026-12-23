package z.runtime;

import z.lang.TokenType;
import z.lang.ZType;

import java.util.HashMap;
import java.util.Map;

public final class Values {
    private Values() {}

    /** 8 个标准包装类到基本类型的映射，支撑自动装箱拆箱。 */
    private static final Map<String, ZType> WRAPPER_PRIMITIVES = new HashMap<>();
    static {
        WRAPPER_PRIMITIVES.put("std.lang.Boolean", ZType.BOOLEAN);
        WRAPPER_PRIMITIVES.put("std.lang.Byte", ZType.BYTE);
        WRAPPER_PRIMITIVES.put("std.lang.Short", ZType.SHORT);
        WRAPPER_PRIMITIVES.put("std.lang.Character", ZType.CHAR);
        WRAPPER_PRIMITIVES.put("std.lang.Integer", ZType.INT);
        WRAPPER_PRIMITIVES.put("std.lang.Long", ZType.LONG);
        WRAPPER_PRIMITIVES.put("std.lang.Float", ZType.FLOAT);
        WRAPPER_PRIMITIVES.put("std.lang.Double", ZType.DOUBLE);
    }
    private static final Map<String, String> WRAPPER_SHORT = new HashMap<>();
    static {
        for (String full : WRAPPER_PRIMITIVES.keySet()) {
            WRAPPER_SHORT.put(full.substring(full.lastIndexOf('.') + 1), full);
        }
    }

    /** 兼容未解析的短类名（Integer）与全限定名（std.lang.Integer），统一返回全限定名。 */
    private static String canonicalWrapper(String className) {
        if (className == null) return null;
        if (WRAPPER_PRIMITIVES.containsKey(className)) return className;
        int dot = className.lastIndexOf('.');
        String shortName = dot < 0 ? className : className.substring(dot + 1);
        return WRAPPER_SHORT.get(shortName);
    }

    public static ZType primitiveOfWrapper(String className) {
        String canonical = canonicalWrapper(className);
        return canonical == null ? null : WRAPPER_PRIMITIVES.get(canonical);
    }

    public static String wrapperOfPrimitive(ZType primitive) {
        for (Map.Entry<String, ZType> e : WRAPPER_PRIMITIVES.entrySet()) {
            if (e.getValue().equals(primitive)) return e.getKey();
        }
        return null;
    }

    /** 拆箱：包装类 ZObject 返回其 value 字段；其他值原样返回。 */
    public static Object unbox(Object value) {
        if (!(value instanceof ZObject)) return value;
        ZObject obj = (ZObject) value;
        if (primitiveOfWrapper(obj.className) == null) return value;
        return obj.fields.get("value");
    }

    /**
     * 按目标类型执行隐式装箱/拆箱与数值转换；装箱对象进入统一对象表并占用 oid。
     */
    public static Object convertWithTable(Object value, ZType target, ObjectTable table) {
        Object unwrapped = unbox(value);
        if (unwrapped != value) value = unwrapped;
        if (target.kind == ZType.Kind.REF && primitiveOfWrapper(target.className) != null) {
            return boxInto(value, target.className, table);
        }
        if (target.kind == ZType.Kind.REF && target.className == null) {
            String wrapper = wrapperClassName(value);
            if (wrapper != null) return boxInto(value, wrapper, table);
        }
        return convert(value, target);
    }

    private static String wrapperClassName(Object value) {
        if (value instanceof Boolean) return "std.lang.Boolean";
        if (value instanceof Byte) return "std.lang.Byte";
        if (value instanceof Short) return "std.lang.Short";
        if (value instanceof Character) return "std.lang.Character";
        if (value instanceof Integer) return "std.lang.Integer";
        if (value instanceof Long) return "std.lang.Long";
        if (value instanceof Float) return "std.lang.Float";
        if (value instanceof Double) return "std.lang.Double";
        return null;
    }

    private static Object boxInto(Object value, String wrapper, ObjectTable table) {
        String canonical = canonicalWrapper(wrapper);
        if (canonical == null) throw new IllegalArgumentException("未知包装类: " + wrapper);
        if (value instanceof ZObject && ((ZObject) value).isInstanceOf(canonical)) return value;
        ZType primitive = WRAPPER_PRIMITIVES.get(canonical);
        Object boxed = convert(value, primitive);
        long oid = table == null ? 0 : table.allocateOid();
        ZObject obj = new ZObject(oid, canonical);
        obj.fields.put("value", boxed);
        if (table != null) table.put(obj);
        return obj;
    }

    /** SQL 层使用的 checked 转换：先判断可否转换，溢出返回 null，绝不回绕。 */
    public static Object convertSafe(Object value, ZType target) {
        try {
            return checked(value, target);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** SQL 层使用的 checked 转换：失败抛带上下文的异常，供命令回滚。 */
    public static Object convertChecked(String context, Object value, ZType target) {
        try {
            return checked(value, target);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(context + " 转换到 " + target + " 失败: " + e.getMessage(), e);
        }
    }

    private static Object checked(Object value, ZType target) {
        if (target.kind == ZType.Kind.ARRAY) {
            if (value == null) return null;
            if (!(value instanceof ZArray)) throw new IllegalArgumentException("不是数组");
            ZArray arr = (ZArray) value;
            if (!arr.elementType.equals(target.elementType.erase())) {
                throw new IllegalArgumentException("数组元素类型不匹配: 期望 " + target.elementType + "，实际 " + arr.elementType);
            }
            return value;
        }
        if (target.kind == ZType.Kind.REF) {
            if (value == null) return null;
            if (value instanceof ZObject) {
                if (target.className != null && !((ZObject) value).isInstanceOf(target.className)) {
                    throw new IllegalArgumentException("引用类型不匹配: 期望 " + target.className + "，实际 " + ((ZObject) value).className);
                }
                return value;
            }
            if (target.className == null && value instanceof ZArray) return value;
            throw new IllegalArgumentException("不是引用");
        }
        if (target.kind == ZType.Kind.BOOLEAN) {
            if (!(value instanceof Boolean)) throw new IllegalArgumentException("不是 boolean");
            return value;
        }
        if (target.kind == ZType.Kind.CHAR) {
            int v = exactInt(value);
            if (v < Character.MIN_VALUE || v > Character.MAX_VALUE) throw new IllegalArgumentException("char 溢出");
            return (char) v;
        }
        if (target.kind == ZType.Kind.BYTE) {
            int v = exactInt(value);
            if (v < Byte.MIN_VALUE || v > Byte.MAX_VALUE) throw new IllegalArgumentException("byte 溢出");
            return (byte) v;
        }
        if (target.kind == ZType.Kind.SHORT) {
            int v = exactInt(value);
            if (v < Short.MIN_VALUE || v > Short.MAX_VALUE) throw new IllegalArgumentException("short 溢出");
            return (short) v;
        }
        if (target.kind == ZType.Kind.INT) return Math.toIntExact(exactLong(value));
        if (target.kind == ZType.Kind.LONG) return exactLong(value);
        if (target.kind == ZType.Kind.FLOAT) {
            float f = ((Number) value).floatValue();
            if (Float.isInfinite(f)) throw new IllegalArgumentException("float 溢出");
            return f;
        }
        if (target.kind == ZType.Kind.DOUBLE) return ((Number) value).doubleValue();
        throw new IllegalArgumentException("不能转换为 " + target);
    }

    private static int exactInt(Object value) {
        long v = exactLong(value);
        return Math.toIntExact(v);
    }

    private static long exactLong(Object value) {
        if (value instanceof Character) return (Character) value;
        if (value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long) return ((Number) value).longValue();
        if (value instanceof Float || value instanceof Double) {
            double d = ((Number) value).doubleValue();
            if (d != Math.rint(d) || d < Long.MIN_VALUE || d > Long.MAX_VALUE) {
                throw new IllegalArgumentException("浮点不能精确转整数");
            }
            return (long) d;
        }
        throw new IllegalArgumentException("不是数值: " + value);
    }

    public static Object convert(Object value, ZType target) {
        if (target.kind == ZType.Kind.ARRAY) {
            if (value == null) return null;
            if (!(value instanceof ZArray)) throw new IllegalArgumentException("数组类型赋值失败: " + value);
            ZArray arr = (ZArray) value;
            if (!arr.elementType.equals(target.elementType.erase())) {
                throw new IllegalArgumentException("数组元素类型不匹配: 期望 " + target.elementType + "，实际 " + arr.elementType);
            }
            return value;
        }
        if (target.kind == ZType.Kind.REF) {
            if (value == null) return null;
            if (value instanceof ZArray) {
                if (target.className == null) return value;
                throw new IllegalArgumentException("引用类型不匹配: 期望 " + target.className + "，实际数组");
            }
            if (!(value instanceof ZObject)) throw new IllegalArgumentException("引用类型赋值失败: " + value);
            if (target.className != null && !((ZObject) value).isInstanceOf(target.className)) {
                throw new IllegalArgumentException("引用类型不匹配: 期望 " + target.className + "，实际 " + ((ZObject) value).className);
            }
            return value;
        }
        if (target.kind == ZType.Kind.BOOLEAN) {
            if (!(value instanceof Boolean)) throw new IllegalArgumentException("boolean 赋值失败: " + value);
            return value;
        }
        if (target.kind == ZType.Kind.CHAR) {
            int v = toInt(value);
            if (v < Character.MIN_VALUE || v > Character.MAX_VALUE) throw new IllegalArgumentException("char 转换溢出: " + v);
            return (char) v;
        }
        if (target.kind == ZType.Kind.BYTE) {
            int v = toInt(value);
            if (v < Byte.MIN_VALUE || v > Byte.MAX_VALUE) throw new IllegalArgumentException("byte 转换溢出: " + v);
            return (byte) v;
        }
        if (target.kind == ZType.Kind.SHORT) {
            int v = toInt(value);
            if (v < Short.MIN_VALUE || v > Short.MAX_VALUE) throw new IllegalArgumentException("short 转换溢出: " + v);
            return (short) v;
        }
        if (target.kind == ZType.Kind.INT) return toInt(value);
        if (target.kind == ZType.Kind.LONG) return toLong(value);
        if (target.kind == ZType.Kind.FLOAT) return toFloat(value);
        if (target.kind == ZType.Kind.DOUBLE) return toDouble(value);
        throw new IllegalArgumentException("不能转换为 " + target);
    }

    /**
     * 显式强转：窄化整数按 Java 语义截断回绕，其余走隐式装箱/拆箱与数值转换。
     * 与 convert 的区别：convert 用于赋值/传参等需要溢出检查的场景。
     */
    public static Object cast(Object value, ZType target, ObjectTable table) {
        if (target.kind == ZType.Kind.REF) {
            if (primitiveOfWrapper(target.className) != null) {
                return boxInto(unbox(value), target.className, table);
            }
            // 向 Object / 未绑定泛型引用转型时保留装箱对象，避免拆箱后无法赋给引用类型
            if (value instanceof ZObject) return convert(value, target);
            String wrapper = wrapperClassName(value);
            if (wrapper != null && (target.className == null
                    || "Object".equals(target.className)
                    || "java.lang.Object".equals(target.className))) {
                return boxInto(value, wrapper, table);
            }
            return convert(value, target);
        }
        Object unwrapped = unbox(value);
        if (unwrapped != value) value = unwrapped;
        if (target.kind == ZType.Kind.BYTE) return (byte) toInt(value);
        if (target.kind == ZType.Kind.SHORT) return (short) toInt(value);
        if (target.kind == ZType.Kind.CHAR) return (char) toInt(value);
        if (target.kind == ZType.Kind.INT) return (int) toLong(value);
        return convert(value, target);
    }

    public static Object[] promote(Object left, Object right) {
        if (isDouble(left) || isDouble(right)) return new Object[]{toDouble(left), toDouble(right)};
        if (isFloat(left) || isFloat(right)) return new Object[]{toFloat(left), toFloat(right)};
        if (isLong(left) || isLong(right)) return new Object[]{toLong(left), toLong(right)};
        return new Object[]{toInt(left), toInt(right)};
    }

    public static Object binary(TokenType op, Object left, Object right) {
        return binary(op, left, right, null);
    }

    /** 带统一对象表的二元运算：支持 String 拼接、内容相等与包装类拆箱。 */
    public static Object binary(TokenType op, Object left, Object right, ObjectTable table) {
        left = unbox(left);
        right = unbox(right);
        switch (op) {
            case AND_AND:
                return ((Boolean) left) && ((Boolean) right);
            case OR_OR:
                return ((Boolean) left) || ((Boolean) right);
            case EQ:
            case NE:
                boolean equal = valueEquals(left, right);
                return op == TokenType.EQ ? equal : !equal;
            case PLUS:
                if (left instanceof ZString || right instanceof ZString) {
                    return StringMethods.concat(table, left, right);
                }
                break;
            default:
                break;
        }

        if (left instanceof Boolean || right instanceof Boolean) {
            if (!(left instanceof Boolean) || !(right instanceof Boolean)) {
                throw new IllegalArgumentException("boolean 不能与数值运算: " + op);
            }
            boolean a = (Boolean) left;
            boolean b = (Boolean) right;
            switch (op) {
                case BIT_AND: return a & b;
                case BIT_OR: return a | b;
                case BIT_XOR: return a ^ b;
                default: throw new IllegalArgumentException("不支持的 boolean 运算: " + op);
            }
        }

        if (isShift(op)) {
            int a = toInt(left);
            int distance = toInt(right) & 0x1f;
            switch (op) {
                case SHL: return a << distance;
                case SHR: return a >> distance;
                case USHR: return a >>> distance;
                default: throw new IllegalStateException();
            }
        }

        Object[] p = promote(left, right);
        Object a = p[0];
        Object b = p[1];
        if (a instanceof Double) {
            double x = (Double) a;
            double y = (Double) b;
            switch (op) {
                case PLUS: return x + y;
                case MINUS: return x - y;
                case STAR: return x * y;
                case SLASH: return x / y;
                case PERCENT: return x % y;
                case LT: return x < y;
                case LE: return x <= y;
                case GT: return x > y;
                case GE: return x >= y;
                default: throw new IllegalArgumentException("不支持的 double 运算: " + op);
            }
        }
        if (a instanceof Float) {
            float x = (Float) a;
            float y = (Float) b;
            switch (op) {
                case PLUS: return x + y;
                case MINUS: return x - y;
                case STAR: return x * y;
                case SLASH: return x / y;
                case PERCENT: return x % y;
                case LT: return x < y;
                case LE: return x <= y;
                case GT: return x > y;
                case GE: return x >= y;
                default: throw new IllegalArgumentException("不支持的 float 运算: " + op);
            }
        }
        if (a instanceof Long) {
            long x = (Long) a;
            long y = (Long) b;
            switch (op) {
                case PLUS: return x + y;
                case MINUS: return x - y;
                case STAR: return x * y;
                case SLASH: return x / requireNonZero(y);
                case PERCENT: return x % requireNonZero(y);
                case BIT_AND: return x & y;
                case BIT_OR: return x | y;
                case BIT_XOR: return x ^ y;
                case LT: return x < y;
                case LE: return x <= y;
                case GT: return x > y;
                case GE: return x >= y;
                default: throw new IllegalArgumentException("不支持的 long 运算: " + op);
            }
        }
        int x = (Integer) a;
        int y = (Integer) b;
        switch (op) {
            case PLUS: return x + y;
            case MINUS: return x - y;
            case STAR: return x * y;
            case SLASH: return x / requireNonZero(y);
            case PERCENT: return x % requireNonZero(y);
            case BIT_AND: return x & y;
            case BIT_OR: return x | y;
            case BIT_XOR: return x ^ y;
            case LT: return x < y;
            case LE: return x <= y;
            case GT: return x > y;
            case GE: return x >= y;
            default: throw new IllegalArgumentException("不支持的 int 运算: " + op);
        }
    }

    public static Object unary(TokenType op, Object value) {
        value = unbox(value);
        switch (op) {
            case BANG:
                if (!(value instanceof Boolean)) throw new IllegalArgumentException("! 只能用于 boolean");
                return !(Boolean) value;
            case BIT_NOT:
                return ~toInt(value);
            case PLUS:
                return promote(value, 0)[0];
            case MINUS:
                Object[] p = promote(value, 0);
                if (p[0] instanceof Double) return -(Double) p[0];
                if (p[0] instanceof Float) return -(Float) p[0];
                if (p[0] instanceof Long) return -(Long) p[0];
                return -(Integer) p[0];
            default:
                throw new IllegalArgumentException("不支持的一元运算: " + op);
        }
    }

    public static String print(Object value) {
        if (value == null) return "null";
        Object unwrapped = unbox(value);
        if (unwrapped != value) return print(unwrapped);
        if (value instanceof Boolean) return ((Boolean) value) ? "true" : "false";
        return String.valueOf(value);
    }

    private static boolean isShift(TokenType op) {
        return op == TokenType.SHL || op == TokenType.SHR || op == TokenType.USHR;
    }

    private static boolean valueEquals(Object a, Object b) {
        a = unbox(a);
        b = unbox(b);
        if (a == null || b == null) return a == b;
        if (a instanceof ZString || b instanceof ZString) {
            return a instanceof ZString && b instanceof ZString
                    && ((ZString) a).value().equals(((ZString) b).value());
        }
        if ((a instanceof Number || a instanceof Character)
                && (b instanceof Number || b instanceof Character)) {
            Object[] p = promote(a, b);
            if (p[0] instanceof Double) return ((Double) p[0]).doubleValue() == ((Double) p[1]).doubleValue();
            if (p[0] instanceof Float) return ((Float) p[0]).floatValue() == ((Float) p[1]).floatValue();
            if (p[0] instanceof Long) return ((Long) p[0]).longValue() == ((Long) p[1]).longValue();
            return ((Integer) p[0]).intValue() == ((Integer) p[1]).intValue();
        }
        return a.equals(b);
    }

    private static boolean isDouble(Object v) { return v instanceof Double; }
    private static boolean isFloat(Object v) { return v instanceof Float; }
    private static boolean isLong(Object v) { return v instanceof Long; }

    private static int toInt(Object v) {
        if (v instanceof Byte) return (Byte) v;
        if (v instanceof Short) return (Short) v;
        if (v instanceof Character) return (Character) v;
        if (v instanceof Integer) return (Integer) v;
        if (v instanceof Long) return Math.toIntExact((Long) v);
        if (v instanceof Float) return (int) ((Float) v).floatValue();
        if (v instanceof Double) return (int) ((Double) v).doubleValue();
        throw new IllegalArgumentException("不是数值: " + v);
    }

    private static long toLong(Object v) {
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof Character) return (Character) v;
        throw new IllegalArgumentException("不是数值: " + v);
    }

    private static float toFloat(Object v) {
        if (v instanceof Number) return ((Number) v).floatValue();
        if (v instanceof Character) return (Character) v;
        throw new IllegalArgumentException("不是数值: " + v);
    }

    private static double toDouble(Object v) {
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof Character) return (Character) v;
        throw new IllegalArgumentException("不是数值: " + v);
    }

    private static long requireNonZero(long v) {
        if (v == 0) throw new ArithmeticException("除零");
        return v;
    }

    private static int requireNonZero(int v) {
        if (v == 0) throw new ArithmeticException("除零");
        return v;
    }
}
