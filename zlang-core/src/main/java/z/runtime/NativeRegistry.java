package z.runtime;

import z.lang.ZType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 原生函数白名单注册表：Z 源码只能通过 extern 声明调用已注册的宿主函数。
 *
 * <p>解释器与虚拟机共用同一张表，禁止任意反射或无白名单的宿主调用。</p>
 */
public final class NativeRegistry {
    public interface NativeFn {
        Object invoke(List<Object> args, Context ctx);
    }

    public static final class Context {
        public final Consumer<String> out;
        public final ObjectTable table;

        public Context(Consumer<String> out, ObjectTable table) {
            this.out = out;
            this.table = table;
        }
    }

    public static final class Entry {
        public final String fullName;
        public final List<ZType> paramTypes;
        public final ZType returnType;
        public final NativeFn fn;

        Entry(String fullName, List<ZType> paramTypes, ZType returnType, NativeFn fn) {
            this.fullName = fullName;
            this.paramTypes = Collections.unmodifiableList(paramTypes);
            this.returnType = returnType;
            this.fn = fn;
        }
    }

    private final Map<String, Entry> entries = new HashMap<>();

    public NativeRegistry() {}

    /** 默认安全原生库：math / time / io / str，不含文件系统与任意反射。 */
    public static NativeRegistry standard() {
        NativeRegistry r = new NativeRegistry();
        r.register("math", "abs", ZType.INT, ZType.INT, (a, c) -> Math.abs(intArg(a, 0)));
        r.register("math", "min", Arrays.asList(ZType.INT, ZType.INT), ZType.INT, (a, c) -> Math.min(intArg(a, 0), intArg(a, 1)));
        r.register("math", "max", Arrays.asList(ZType.INT, ZType.INT), ZType.INT, (a, c) -> Math.max(intArg(a, 0), intArg(a, 1)));
        r.register("math", "sqrt", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.sqrt(doubleArg(a, 0)));
        r.register("math", "pow", Arrays.asList(ZType.DOUBLE, ZType.DOUBLE), ZType.DOUBLE, (a, c) -> Math.pow(doubleArg(a, 0), doubleArg(a, 1)));
        r.register("math", "sin", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.sin(doubleArg(a, 0)));
        r.register("math", "cos", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.cos(doubleArg(a, 0)));
        r.register("math", "random", ZType.VOID, ZType.DOUBLE, (a, c) -> Math.random());
        r.register("time", "now", ZType.VOID, ZType.LONG, (a, c) -> System.currentTimeMillis());
        r.register("time", "millis", ZType.VOID, ZType.LONG, (a, c) -> System.currentTimeMillis());
        r.register("io", "print", ZType.STRING, ZType.VOID, (a, c) -> {
            if (c.out != null) c.out.accept(Values.print(a.get(0)));
            return null;
        });
        r.register("str", "valueOf", ZType.INT, ZType.STRING, (a, c) -> newString(c, Values.print(a.get(0))));
        r.register("str", "fromDouble", ZType.DOUBLE, ZType.STRING, (a, c) -> newString(c, Values.print(a.get(0))));
        return r;
    }

    private static ZString newString(Context c, String text) {
        return c.table == null ? new ZString(0, text) : c.table.intern(text);
    }

    private static int intArg(List<Object> args, int index) {
        return ((Number) args.get(index)).intValue();
    }

    private static double doubleArg(List<Object> args, int index) {
        return ((Number) args.get(index)).doubleValue();
    }

    /** 单参数注册；传 ZType.VOID 表示无参原生函数。 */
    public void register(String namespace, String name, ZType paramType, ZType returnType, NativeFn fn) {
        List<ZType> params = paramType == null || paramType.isVoid()
                ? Collections.emptyList() : Collections.singletonList(paramType);
        register(namespace, name, params, returnType, fn);
    }

    public void register(String namespace, String name, List<ZType> paramTypes, ZType returnType, NativeFn fn) {
        String full = namespace == null || namespace.isEmpty() ? name : namespace + "." + name;
        if (entries.put(full, new Entry(full, new ArrayList<>(paramTypes), returnType, fn)) != null) {
            throw new IllegalArgumentException("原生函数重复注册: " + full);
        }
    }

    public Entry find(String fullName) {
        return entries.get(fullName);
    }

    public boolean contains(String fullName) {
        return entries.containsKey(fullName);
    }
}
