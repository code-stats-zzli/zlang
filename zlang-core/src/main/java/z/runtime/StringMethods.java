package z.runtime;

import java.util.List;

/** Z2 标准库 String 类的宿主原生方法实现；解释器与虚拟机共用，保证双模式一致。 */
public final class StringMethods {
    private StringMethods() {}

    /** 分配非驻留 ZString（拼接与方法返回的新串），走统一对象表的 oid。 */
    public static ZString newString(ObjectTable table, String value) {
        if (table == null) return new ZString(0, value);
        ZString s = new ZString(table.allocateOid(), value);
        table.put(s);
        return s;
    }

    public static ZString concat(ObjectTable table, Object left, Object right) {
        return newString(table, Values.print(left) + Values.print(right));
    }

    public static Object invoke(ObjectTable table, ZString receiver, String name, List<Object> args) {
        String v = receiver.value();
        switch (name) {
            case "length":
                requireArgs(name, args, 0);
                return v.length();
            case "charAt":
                requireArgs(name, args, 1);
                int idx = (Integer) Values.convert(args.get(0), z.lang.ZType.INT);
                if (idx < 0 || idx >= v.length()) throw new IllegalArgumentException("String.charAt 索引越界: " + idx);
                return v.charAt(idx);
            case "substring":
                requireArgs(name, args, 2);
                int begin = (Integer) Values.convert(args.get(0), z.lang.ZType.INT);
                int end = (Integer) Values.convert(args.get(1), z.lang.ZType.INT);
                if (begin < 0 || end < begin || end > v.length()) {
                    throw new IllegalArgumentException("String.substring 范围越界: " + begin + ", " + end);
                }
                return newString(table, v.substring(begin, end));
            case "equals":
                requireArgs(name, args, 1);
                return args.get(0) instanceof ZString && v.equals(((ZString) args.get(0)).value());
            case "isEmpty":
                requireArgs(name, args, 0);
                return v.isEmpty();
            case "indexOf":
                requireArgs(name, args, 1);
                if (!(args.get(0) instanceof ZString)) throw new IllegalArgumentException("String.indexOf 需要 String 参数");
                return v.indexOf(((ZString) args.get(0)).value());
            case "concat":
                requireArgs(name, args, 1);
                return concat(table, receiver, args.get(0));
            case "parseInt":
                requireArgs(name, args, 0);
                try {
                    return Integer.parseInt(v);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("String.parseInt 非法整数: " + v);
                }
            case "toString":
                requireArgs(name, args, 0);
                return receiver;
            default:
                throw new IllegalArgumentException("String 没有方法 " + name);
        }
    }

    private static void requireArgs(String name, List<Object> args, int expected) {
        if (args.size() != expected) {
            throw new IllegalArgumentException("String." + name + " 需要 " + expected + " 个参数，实际 " + args.size());
        }
    }
}
