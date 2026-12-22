package z.runtime;

import z.lang.TokenType;
import z.lang.ZType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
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
        public final AnnotationStore annotations;

        public Context(Consumer<String> out, ObjectTable table) {
            this(out, table, new AnnotationStore());
        }

        public Context(Consumer<String> out, ObjectTable table, AnnotationStore annotations) {
            this.out = out;
            this.table = table;
            this.annotations = annotations == null ? new AnnotationStore() : annotations;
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
    private final Random random = new Random();
    private AnnotationStore annotations = new AnnotationStore();

    public NativeRegistry() {}

    /** 未装配线程启动器时的占位实现：编译与类库加载可用，真正启动线程给出明确诊断。 */
    private static final ThreadLauncher NO_THREADS = new ThreadLauncher() {
        private IllegalStateException unsupported() {
            return new IllegalStateException("当前宿主未装配 Z 线程启动器；请通过 ZEngine 运行");
        }
        @Override public long start(String target) { throw unsupported(); }
        @Override public void join(long threadId) { throw unsupported(); }
        @Override public boolean isAlive(long threadId) { return false; }
        @Override public int activeCount() { return 0; }
    };

    /** 默认安全原生库：math / time / io / str / concurrent，不含文件系统与任意反射。 */
    public static NativeRegistry standard() {
        return create(NO_THREADS);
    }

    /** 在标准白名单上装配真实的 Z 线程启动器（由引擎注入）。 */
    public static NativeRegistry withThreads(ThreadLauncher launcher) {
        return create(launcher == null ? NO_THREADS : launcher);
    }

    private static NativeRegistry create(ThreadLauncher launcher) {
        NativeRegistry r = new NativeRegistry();
        r.register("math", "abs", ZType.INT, ZType.INT, (a, c) -> Math.abs(intArg(a, 0)));
        r.register("math", "min", Arrays.asList(ZType.INT, ZType.INT), ZType.INT, (a, c) -> Math.min(intArg(a, 0), intArg(a, 1)));
        r.register("math", "max", Arrays.asList(ZType.INT, ZType.INT), ZType.INT, (a, c) -> Math.max(intArg(a, 0), intArg(a, 1)));
        r.register("math", "sqrt", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.sqrt(doubleArg(a, 0)));
        r.register("math", "pow", Arrays.asList(ZType.DOUBLE, ZType.DOUBLE), ZType.DOUBLE, (a, c) -> Math.pow(doubleArg(a, 0), doubleArg(a, 1)));
        r.register("math", "sin", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.sin(doubleArg(a, 0)));
        r.register("math", "cos", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.cos(doubleArg(a, 0)));
        r.register("math", "random", ZType.VOID, ZType.DOUBLE, (a, c) -> r.random.nextDouble());
        r.register("math", "seed", ZType.LONG, ZType.VOID, (a, c) -> {
            r.random.setSeed(((Number) a.get(0)).longValue());
            return null;
        });
        r.register("math", "floor", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.floor(doubleArg(a, 0)));
        r.register("math", "ceil", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.ceil(doubleArg(a, 0)));
        r.register("math", "round", ZType.DOUBLE, ZType.LONG, (a, c) -> Math.round(doubleArg(a, 0)));
        r.register("math", "log", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.log(doubleArg(a, 0)));
        r.register("math", "exp", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.exp(doubleArg(a, 0)));
        r.register("math", "tan", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.tan(doubleArg(a, 0)));
        r.register("math", "absd", ZType.DOUBLE, ZType.DOUBLE, (a, c) -> Math.abs(doubleArg(a, 0)));
        r.register("math", "sign", ZType.DOUBLE, ZType.INT, (a, c) -> (int) Math.signum(doubleArg(a, 0)));
        r.register("time", "now", ZType.VOID, ZType.LONG, (a, c) -> System.currentTimeMillis());
        r.register("time", "millis", ZType.VOID, ZType.LONG, (a, c) -> System.currentTimeMillis());
        r.register("time", "nanos", ZType.VOID, ZType.LONG, (a, c) -> System.nanoTime());
        r.register("io", "print", ZType.STRING, ZType.VOID, (a, c) -> {
            if (c.out != null) c.out.accept(Values.print(a.get(0)));
            return null;
        });
        r.register("str", "valueOf", ZType.INT, ZType.STRING, (a, c) -> newString(c, Values.print(a.get(0))));
        r.register("str", "valueOfLong", ZType.LONG, ZType.STRING, (a, c) -> newString(c, Values.print(a.get(0))));
        r.register("str", "valueOfBoolean", ZType.BOOLEAN, ZType.STRING, (a, c) -> newString(c, Values.print(a.get(0))));
        r.register("str", "valueOfChar", ZType.CHAR, ZType.STRING, (a, c) -> newString(c, Values.print(a.get(0))));
        r.register("str", "fromDouble", ZType.DOUBLE, ZType.STRING, (a, c) -> newString(c, Values.print(a.get(0))));
        r.register("str", "parseLong", ZType.STRING, ZType.LONG,
                (a, c) -> Long.parseLong(stringArg(a, 0)));
        r.register("str", "parseDouble", ZType.STRING, ZType.DOUBLE,
                (a, c) -> Double.parseDouble(stringArg(a, 0)));
        r.register("str", "parseBoolean", ZType.STRING, ZType.BOOLEAN,
                (a, c) -> Boolean.parseBoolean(stringArg(a, 0)));
        r.register("str", "length", ZType.STRING, ZType.INT, (a, c) -> stringArg(a, 0).length());
        r.register("str", "charAt", Arrays.asList(ZType.STRING, ZType.INT), ZType.CHAR,
                (a, c) -> stringArg(a, 0).charAt(intArg(a, 1)));
        r.register("str", "substring", Arrays.asList(ZType.STRING, ZType.INT, ZType.INT), ZType.STRING,
                (a, c) -> newString(c, stringArg(a, 0).substring(intArg(a, 1), intArg(a, 2))));
        r.register("str", "indexOf", Arrays.asList(ZType.STRING, ZType.STRING), ZType.INT,
                (a, c) -> stringArg(a, 0).indexOf(stringArg(a, 1)));
        r.register("str", "contains", Arrays.asList(ZType.STRING, ZType.STRING), ZType.BOOLEAN,
                (a, c) -> stringArg(a, 0).contains(stringArg(a, 1)));
        r.register("str", "trim", ZType.STRING, ZType.STRING,
                (a, c) -> newString(c, stringArg(a, 0).trim()));
        r.register("str", "toUpper", ZType.STRING, ZType.STRING,
                (a, c) -> newString(c, stringArg(a, 0).toUpperCase(java.util.Locale.ROOT)));
        r.register("str", "toLower", ZType.STRING, ZType.STRING,
                (a, c) -> newString(c, stringArg(a, 0).toLowerCase(java.util.Locale.ROOT)));
        r.register("str", "replace", Arrays.asList(ZType.STRING, ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, stringArg(a, 0).replace(stringArg(a, 1), stringArg(a, 2))));
        r.register("concurrent", "mutexLock", ZType.OBJECT, ZType.VOID, (a, c) -> {
            Monitors.enter(a.get(0));
            return null;
        });
        r.register("concurrent", "mutexUnlock", ZType.OBJECT, ZType.VOID, (a, c) -> {
            Monitors.exit(a.get(0));
            return null;
        });
        r.register("concurrent", "mutexTryLock", ZType.OBJECT, ZType.BOOLEAN,
                (a, c) -> {
                    Object lock = a.get(0);
                    if (lock instanceof ZObject) return ((ZObject) lock).monitor.tryLock();
                    if (lock instanceof ZArray) return ((ZArray) lock).monitor.tryLock();
                    throw new IllegalArgumentException("mutex 需要对象或数组作为锁");
                });
        r.register("concurrent", "threadStart", ZType.STRING, ZType.LONG,
                (a, c) -> launcher.start(stringArg(a, 0)));
        r.register("concurrent", "threadJoin", ZType.LONG, ZType.VOID,
                (a, c) -> {
                    launcher.join(((Number) a.get(0)).longValue());
                    return null;
                });
        r.register("concurrent", "threadAlive", ZType.LONG, ZType.BOOLEAN,
                (a, c) -> launcher.isAlive(((Number) a.get(0)).longValue()));
        r.register("concurrent", "threadActiveCount", ZType.VOID, ZType.INT,
                (a, c) -> launcher.activeCount());
        r.register("concurrent", "sleep", ZType.LONG, ZType.VOID, (a, c) -> {
            try {
                Thread.sleep(Math.max(0L, ((Number) a.get(0)).longValue()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("线程休眠被中断", e);
            }
            return null;
        });
        r.register("concurrent", "yield", ZType.VOID, ZType.VOID, (a, c) -> {
            Thread.yield();
            return null;
        });
        ZType stringArray = ZType.array(ZType.STRING);
        r.register("object", "hash", ZType.OBJECT, ZType.INT,
                (a, c) -> objectHash(a.get(0)));
        r.register("object", "equals", Arrays.asList(ZType.OBJECT, ZType.OBJECT), ZType.BOOLEAN,
                (a, c) -> objectEquals(a.get(0), a.get(1)));
        r.register("object", "toString", ZType.OBJECT, ZType.STRING,
                (a, c) -> newString(c, Values.print(a.get(0))));
        r.register("annotation", "classNames", ZType.VOID, stringArray,
                (a, c) -> newStringArray(c, c.annotations.classNames()));
        r.register("annotation", "classAnnotations", ZType.STRING, stringArray,
                (a, c) -> newStringArray(c, c.annotations.namesOf(stringArg(a, 0))));
        r.register("annotation", "methodAnnotations",
                Arrays.asList(ZType.STRING, ZType.STRING), stringArray,
                (a, c) -> newStringArray(c, c.annotations.namesOf(stringArg(a, 0) + "#" + stringArg(a, 1))));
        r.register("annotation", "fieldAnnotations",
                Arrays.asList(ZType.STRING, ZType.STRING), stringArray,
                (a, c) -> newStringArray(c, c.annotations.namesOf(stringArg(a, 0) + "." + stringArg(a, 1))));
        r.register("annotation", "hasClass",
                Arrays.asList(ZType.STRING, ZType.STRING), ZType.BOOLEAN,
                (a, c) -> c.annotations.has(stringArg(a, 0), stringArg(a, 1)));
        r.register("annotation", "hasMethod",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.STRING), ZType.BOOLEAN,
                (a, c) -> c.annotations.has(stringArg(a, 0) + "#" + stringArg(a, 1), stringArg(a, 2)));
        r.register("annotation", "hasField",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.STRING), ZType.BOOLEAN,
                (a, c) -> c.annotations.has(stringArg(a, 0) + "." + stringArg(a, 1), stringArg(a, 2)));
        r.register("annotation", "value",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, orEmpty(c.annotations.valueOf(stringArg(a, 0), stringArg(a, 1), stringArg(a, 2)))));
        r.register("annotation", "methodValue",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, orEmpty(c.annotations.valueOf(
                        stringArg(a, 0) + "#" + stringArg(a, 1), stringArg(a, 2), stringArg(a, 3)))));
        r.register("annotation", "fieldValue",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, orEmpty(c.annotations.valueOf(
                        stringArg(a, 0) + "." + stringArg(a, 1), stringArg(a, 2), stringArg(a, 3)))));
        return r;
    }

    /**
     * 在标准白名单之上显式授权受根目录约束的文件读写；默认 standard() 不含文件能力。
     * 所有路径必须解析到 root 之内，禁止 ../ 路径穿越。
     */
    public static NativeRegistry withFileSystem(Path root) {
        NativeRegistry r = standard();
        Path base = root.toAbsolutePath().normalize();
        r.register("io", "fileRead", ZType.STRING, ZType.STRING, (a, c) -> {
            try {
                return newString(c, Files.readString(within(base, stringArg(a, 0)), StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new IllegalStateException("读取文件失败: " + stringArg(a, 0), e);
            }
        });
        r.register("io", "fileWrite", Arrays.asList(ZType.STRING, ZType.STRING), ZType.VOID, (a, c) -> {
            try {
                Path target = within(base, stringArg(a, 0));
                if (target.getParent() != null) Files.createDirectories(target.getParent());
                Files.writeString(target, stringArg(a, 1), StandardCharsets.UTF_8);
                return null;
            } catch (IOException e) {
                throw new IllegalStateException("写入文件失败: " + stringArg(a, 0), e);
            }
        });
        r.register("io", "fileExists", ZType.STRING, ZType.BOOLEAN,
                (a, c) -> Files.exists(within(base, stringArg(a, 0))));
        r.register("io", "fileDelete", ZType.STRING, ZType.BOOLEAN, (a, c) -> {
            try {
                return Files.deleteIfExists(within(base, stringArg(a, 0)));
            } catch (IOException e) {
                throw new IllegalStateException("删除文件失败: " + stringArg(a, 0), e);
            }
        });
        return r;
    }

    private static Path within(Path base, String raw) {
        Path target = base.resolve(raw).normalize();
        if (!target.startsWith(base)) throw new SecurityException("禁止越出授权目录: " + raw);
        return target;
    }

    private static String stringArg(List<Object> args, int index) {
        Object value = args.get(index);
        if (value instanceof ZString) return ((ZString) value).value();
        return value == null ? "" : value.toString();
    }

    private static ZString newString(Context c, String text) {
        return c.table == null ? new ZString(0, text) : c.table.intern(text);
    }

    private static int objectHash(Object value) {
        if (value == null) return 0;
        Object unwrapped = Values.unbox(value);
        if (unwrapped != value) return objectHash(unwrapped);
        if (value instanceof ZString) return ((ZString) value).value().hashCode();
        if (value instanceof ZObject) return (int) (((ZObject) value).oid & 0x7fffffffL);
        return value.hashCode();
    }

    private static boolean objectEquals(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        Object ua = Values.unbox(a);
        Object ub = Values.unbox(b);
        if (ua != a || ub != b) return objectEquals(ua, ub);
        if (a instanceof ZString || b instanceof ZString) {
            return a instanceof ZString && b instanceof ZString
                    && ((ZString) a).value().equals(((ZString) b).value());
        }
        if (a instanceof ZObject || b instanceof ZObject) return false;
        if (a instanceof Number && b instanceof Number) {
            return Boolean.TRUE.equals(Values.binary(TokenType.EQ, a, b));
        }
        return a.equals(b);
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static ZArray newStringArray(Context c, List<String> values) {
        List<Object> items = new ArrayList<>();
        for (String value : values) items.add(newString(c, value));
        return new ZArray(ZType.STRING, items);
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

    public AnnotationStore annotations() {
        return annotations;
    }

    public void setAnnotations(AnnotationStore store) {
        this.annotations = store == null ? new AnnotationStore() : store;
    }
}
