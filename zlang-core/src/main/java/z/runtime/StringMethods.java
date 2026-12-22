package z.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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

    /** String 类的静态方法（join / format / valueOf）。 */
    public static Object invokeStatic(ObjectTable table, String name, List<Object> args) {
        switch (name) {
            case "join": {
                requireArgs(name, args, 2);
                String sep = stringArg(args.get(0));
                Object raw = args.get(1);
                if (!(raw instanceof ZArray)) throw new IllegalArgumentException("String.join 需要 String[] 参数");
                ZArray arr = (ZArray) raw;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < arr.length(); i++) {
                    if (i > 0) sb.append(sep);
                    sb.append(Values.print(arr.get(i)));
                }
                return newString(table, sb.toString());
            }
            case "format": {
                requireArgs(name, args, 2);
                return newString(table, formatString(stringArg(args.get(0)), args.get(1)));
            }
            case "valueOf": {
                requireArgs(name, args, 1);
                return newString(table, Values.print(args.get(0)));
            }
            default:
                throw new IllegalArgumentException("String 没有静态方法 " + name);
        }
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
                if (args.size() == 1) {
                    int begin = (Integer) Values.convert(args.get(0), z.lang.ZType.INT);
                    if (begin < 0 || begin > v.length()) {
                        throw new IllegalArgumentException("String.substring 范围越界: " + begin);
                    }
                    return newString(table, v.substring(begin));
                }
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
            case "equalsIgnoreCase":
                requireArgs(name, args, 1);
                return args.get(0) instanceof ZString && v.equalsIgnoreCase(((ZString) args.get(0)).value());
            case "isEmpty":
                requireArgs(name, args, 0);
                return v.isEmpty();
            case "indexOf":
                requireArgs(name, args, 1);
                if (!(args.get(0) instanceof ZString)) throw new IllegalArgumentException("String.indexOf 需要 String 参数");
                return v.indexOf(((ZString) args.get(0)).value());
            case "lastIndexOf":
                requireArgs(name, args, 1);
                if (!(args.get(0) instanceof ZString)) throw new IllegalArgumentException("String.lastIndexOf 需要 String 参数");
                return v.lastIndexOf(((ZString) args.get(0)).value());
            case "startsWith":
                requireArgs(name, args, 1);
                return v.startsWith(stringArg(args.get(0)));
            case "endsWith":
                requireArgs(name, args, 1);
                return v.endsWith(stringArg(args.get(0)));
            case "contains":
                requireArgs(name, args, 1);
                return v.contains(stringArg(args.get(0)));
            case "compareTo":
                requireArgs(name, args, 1);
                return v.compareTo(stringArg(args.get(0)));
            case "trim":
                requireArgs(name, args, 0);
                return newString(table, v.trim());
            case "toUpper":
                requireArgs(name, args, 0);
                return newString(table, v.toUpperCase(Locale.ROOT));
            case "toLower":
                requireArgs(name, args, 0);
                return newString(table, v.toLowerCase(Locale.ROOT));
            case "replace":
                requireArgs(name, args, 2);
                return newString(table, v.replace(stringArg(args.get(0)), stringArg(args.get(1))));
            case "repeat": {
                requireArgs(name, args, 1);
                int count = (Integer) Values.convert(args.get(0), z.lang.ZType.INT);
                if (count < 0) throw new IllegalArgumentException("String.repeat 次数不能为负: " + count);
                StringBuilder sb = new StringBuilder(v.length() * count);
                for (int i = 0; i < count; i++) sb.append(v);
                return newString(table, sb.toString());
            }
            case "split": {
                requireArgs(name, args, 1);
                String[] parts = v.split(java.util.regex.Pattern.quote(stringArg(args.get(0))), -1);
                List<Object> out = new ArrayList<>();
                for (String part : parts) out.add(newString(table, part));
                return new ZArray(z.lang.ZType.STRING, out);
            }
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

    private static String stringArg(Object value) {
        return Values.print(value);
    }

    /** 轻量格式化：支持 %s %d %f %.Nf %b %c %x %% 与 Object[] 参数。 */
    private static String formatString(String fmt, Object rawArgs) {
        List<Object> args = new ArrayList<>();
        if (rawArgs instanceof ZArray) {
            ZArray arr = (ZArray) rawArgs;
            for (int i = 0; i < arr.length(); i++) args.add(arr.get(i));
        } else if (rawArgs != null) {
            args.add(rawArgs);
        }
        StringBuilder sb = new StringBuilder();
        int cursor = 0;
        for (int i = 0; i < fmt.length(); i++) {
            char ch = fmt.charAt(i);
            if (ch != '%') {
                sb.append(ch);
                continue;
            }
            if (i + 1 < fmt.length() && fmt.charAt(i + 1) == '%') {
                sb.append('%');
                i++;
                continue;
            }
            int precision = -1;
            int j = i + 1;
            while (j < fmt.length() && (fmt.charAt(j) == '-' || fmt.charAt(j) == '+' || fmt.charAt(j) == ' ')) j++;
            while (j < fmt.length() && Character.isDigit(fmt.charAt(j))) j++;
            if (j < fmt.length() && fmt.charAt(j) == '.') {
                j++;
                int start = j;
                while (j < fmt.length() && Character.isDigit(fmt.charAt(j))) j++;
                precision = Integer.parseInt(fmt.substring(start, j));
            }
            if (j >= fmt.length()) throw new IllegalArgumentException("String.format 格式串不完整: " + fmt);
            char conv = fmt.charAt(j);
            if (cursor >= args.size()) throw new IllegalArgumentException("String.format 参数不足: " + fmt);
            Object arg = Values.unbox(args.get(cursor++));
            switch (conv) {
                case 's': sb.append(Values.print(arg)); break;
                case 'd': sb.append(((Number) arg).longValue()); break;
                case 'x': sb.append(Long.toHexString(((Number) arg).longValue())); break;
                case 'b': sb.append(Boolean.TRUE.equals(arg)); break;
                case 'c':
                    if (arg instanceof Character) sb.append((Character) arg);
                    else if (arg instanceof Number) sb.append((char) ((Number) arg).intValue());
                    else sb.append(Values.print(arg).charAt(0));
                    break;
                case 'f':
                    double d = ((Number) arg).doubleValue();
                    sb.append(precision >= 0
                            ? String.format(Locale.ROOT, "%." + precision + "f", d)
                            : Double.toString(d));
                    break;
                default: throw new IllegalArgumentException("String.format 不支持的转换: %" + conv);
            }
            i = j;
        }
        return sb.toString();
    }

    private static void requireArgs(String name, List<Object> args, int expected) {
        if (args.size() != expected) {
            throw new IllegalArgumentException("String." + name + " 需要 " + expected + " 个参数，实际 " + args.size());
        }
    }
}
