package z.runtime;

import z.db.jdbc.DriverBridge;
import z.db.jdbc.JavaDriverDelegate;
import z.host.DemoHost;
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
import java.util.LinkedHashMap;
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
        public final NativeRegistry registry;

        public Context(Consumer<String> out, ObjectTable table) {
            this(out, table, new AnnotationStore(), null);
        }

        public Context(Consumer<String> out, ObjectTable table, AnnotationStore annotations) {
            this(out, table, annotations, null);
        }

        public Context(Consumer<String> out, ObjectTable table, AnnotationStore annotations,
                       NativeRegistry registry) {
            this.out = out;
            this.table = table;
            this.annotations = annotations == null ? new AnnotationStore() : annotations;
            this.registry = registry;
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
    private FsService fs;
    private CodecService codec = new CodecService();
    private NetService net = new NetService(false, null);
    private ProcessService process = new ProcessService(null, false);
    /** 已加载类的实例字段声明（供序列化/反序列化安全构造对象，禁止任意宿主类反射）。 */
    private Map<String, Map<String, ZType>> typeFields = Collections.emptyMap();
    /** 已加载类的方法名与字段名清单（供 Z 层反射查询）。 */
    private Map<String, List<String>> typeMethods = Collections.emptyMap();
    private Map<String, List<String>> typeMemberNames = Collections.emptyMap();
    /** 已加载类的方法返回类型描述符（className#methodName -> 描述符），供 Mapper 反射映射。 */
    private Map<String, String> typeReturnTypes = Collections.emptyMap();
    /** 动态构造与方法调用回调；由宿主引擎注入，避免反射触达任意 Java 类。 */
    private Reflector reflector;

    /** 受限反射回调：仅允许操作已加载的 Z 类与 ZObject。 */
    public interface Reflector {
        ZObject newInstance(String className, List<Object> args);
        Object invoke(ZObject object, String methodName, List<Object> args);
        Object invokeStatic(String className, String methodName, List<Object> args);
        /** 原子替换当前引擎中的单个类定义，返回旧类源码；不存在时返回空串。 */
        default String replaceClass(String className, String source) {
            throw new UnsupportedOperationException("当前宿主未启用类替换");
        }
        /** 删除当前引擎中的单个动态类，用于新增类发布失败回滚。 */
        default void dropClass(String className) {
            throw new UnsupportedOperationException("当前宿主未启用类删除");
        }
        /** 原子提交一组类定义（支持类间互相依赖），返回各类旧源码（新类为空串）。 */
        default List<String> commitClasses(List<String> classNames, List<String> sources) {
            throw new UnsupportedOperationException("当前宿主未启用批量类提交");
        }
        /** 批量删除动态类，用于变更集发布失败回滚。 */
        default void dropClasses(List<String> classNames) {
            throw new UnsupportedOperationException("当前宿主未启用批量类删除");
        }
    }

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

    /** 默认安全原生库：含全部官方签名，但文件系统与网络默认未授权。 */
    public static NativeRegistry standard() {
        return create(NO_THREADS, null, null, false);
    }

    /** 在标准白名单上装配真实的 Z 线程启动器（由引擎注入）。 */
    public static NativeRegistry withThreads(ThreadLauncher launcher) {
        return create(launcher == null ? NO_THREADS : launcher, null, null, false);
    }

    /** 在标准白名单之上显式授权受根目录约束的文件与流能力。 */
    public static NativeRegistry withFileSystem(Path root) {
        return create(NO_THREADS, root, null, false);
    }

    public static NativeRegistry withFileSystem(Path root, String[] args) {
        return create(NO_THREADS, root, args, false);
    }

    /** 同时装配线程启动器、受根目录约束的文件系统与命令行参数。 */
    public static NativeRegistry withCapabilities(ThreadLauncher launcher, Path fsRoot, String[] args) {
        return create(launcher == null ? NO_THREADS : launcher, fsRoot, args, false);
    }

    /** 完整能力装配：线程、文件系统、CLI 参数与网络授权。 */
    public static NativeRegistry withCapabilities(ThreadLauncher launcher, Path fsRoot,
                                                  String[] args, boolean allowNetwork) {
        return create(launcher == null ? NO_THREADS : launcher, fsRoot, args, allowNetwork, false);
    }

    /** 完整能力装配：线程、文件系统、CLI 参数、网络与外部进程授权。 */
    public static NativeRegistry withCapabilities(ThreadLauncher launcher, Path fsRoot,
                                                  String[] args, boolean allowNetwork, boolean allowProcess) {
        return create(launcher == null ? NO_THREADS : launcher, fsRoot, args, allowNetwork, allowProcess);
    }

    /** 便捷入口：授权网络（可同时授权下载目标根目录）。 */
    public static NativeRegistry withNetwork(boolean allowNetwork, Path fsRoot, String[] args) {
        return create(NO_THREADS, fsRoot, args, allowNetwork);
    }

    /** 复制既有白名单并装配真实线程启动器，保留文件/网络等已授权能力。 */
    public static NativeRegistry withThreads(ThreadLauncher launcher, NativeRegistry base) {
        NativeRegistry r = new NativeRegistry();
        if (base != null) {
            for (Map.Entry<String, Entry> e : base.entries.entrySet()) {
                if (!e.getKey().startsWith("concurrent.")) r.entries.put(e.getKey(), e.getValue());
            }
            r.annotations = base.annotations;
            r.fs = base.fs;
            r.codec = base.codec;
            r.net = base.net;
        }
        registerConcurrent(r, launcher == null ? NO_THREADS : launcher);
        return r;
    }

    private static NativeRegistry create(ThreadLauncher launcher, Path fsRoot, String[] args, boolean allowNetwork) {
        return create(launcher, fsRoot, args, allowNetwork, false);
    }

    private static NativeRegistry create(ThreadLauncher launcher, Path fsRoot, String[] args,
                                         boolean allowNetwork, boolean allowProcess) {
        NativeRegistry r = new NativeRegistry();
        r.fs = fsRoot == null ? null : new FsService(fsRoot, args);
        r.net = new NetService(allowNetwork, r.fs);
        r.process = new ProcessService(fsRoot, allowProcess);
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
        r.register("time", "threadName", ZType.VOID, ZType.STRING,
                (a, c) -> newString(c, Thread.currentThread().getName()));
        r.register("time", "localOffsetMillis", ZType.VOID, ZType.LONG,
                (a, c) -> (long) java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()));
        r.register("io", "print", ZType.STRING, ZType.VOID, (a, c) -> {
            if (c.out != null) c.out.accept(Values.print(a.get(0)));
            else System.out.println(Values.print(a.get(0)));
            return null;
        });
        r.register("io", "err", ZType.STRING, ZType.VOID, (a, c) -> {
            System.err.println(Values.print(a.get(0)));
            return null;
        });
        r.register("io", "readln", ZType.VOID, ZType.STRING,
                (a, c) -> newString(c, r.fs == null ? "" : r.fs.readLine()));
        r.register("io", "args", ZType.VOID, ZType.array(ZType.STRING),
                (a, c) -> newStringArray(c, r.fs == null
                        ? java.util.Collections.emptyList()
                        : java.util.Arrays.asList(r.fs.args())));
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
        r.register("str", "startsWith", Arrays.asList(ZType.STRING, ZType.STRING), ZType.BOOLEAN,
                (a, c) -> stringArg(a, 0).startsWith(stringArg(a, 1)));
        r.register("str", "endsWith", Arrays.asList(ZType.STRING, ZType.STRING), ZType.BOOLEAN,
                (a, c) -> stringArg(a, 0).endsWith(stringArg(a, 1)));
        r.register("str", "lastIndexOf", Arrays.asList(ZType.STRING, ZType.STRING), ZType.INT,
                (a, c) -> stringArg(a, 0).lastIndexOf(stringArg(a, 1)));
        r.register("str", "compareTo", Arrays.asList(ZType.STRING, ZType.STRING), ZType.INT,
                (a, c) -> stringArg(a, 0).compareTo(stringArg(a, 1)));
        r.register("str", "repeat", Arrays.asList(ZType.STRING, ZType.INT), ZType.STRING,
                (a, c) -> newString(c, repeatString(stringArg(a, 0), intArg(a, 1))));
        r.register("str", "split", Arrays.asList(ZType.STRING, ZType.STRING), ZType.array(ZType.STRING),
                (a, c) -> newStringArray(c, Arrays.asList(
                        stringArg(a, 0).split(java.util.regex.Pattern.quote(stringArg(a, 1)), -1))));
        r.register("str", "join", Arrays.asList(ZType.STRING, ZType.array(ZType.STRING)), ZType.STRING,
                (a, c) -> newString(c, joinString(stringArg(a, 0), (ZArray) a.get(1))));
        r.register("str", "format", Arrays.asList(ZType.STRING, ZType.OBJECT), ZType.STRING,
                (a, c) -> newString(c, formatString(stringArg(a, 0), a.get(1))));
        r.register("str", "fromChars", Arrays.asList(ZType.array(ZType.CHAR), ZType.INT), ZType.STRING,
                (a, c) -> newString(c, fromChars((ZArray) a.get(0), intArg(a, 1))));
        registerConcurrent(r, launcher);
        ZType stringArray = ZType.array(ZType.STRING);
        r.register("object", "hash", ZType.OBJECT, ZType.INT,
                (a, c) -> objectHash(a.get(0)));
        r.register("object", "equals", Arrays.asList(ZType.OBJECT, ZType.OBJECT), ZType.BOOLEAN,
                (a, c) -> objectEquals(a.get(0), a.get(1)));
        r.register("object", "toString", ZType.OBJECT, ZType.STRING,
                (a, c) -> newString(c, Values.print(a.get(0))));
        r.register("object", "instanceOf", Arrays.asList(ZType.OBJECT, ZType.STRING), ZType.BOOLEAN,
                (a, c) -> instanceOf(a.get(0), stringArg(a, 1)));
        // 序列化/反序列化白名单：仅读写 Z 对象的实例字段，不触碰任何宿主 Java 对象
        r.register("object", "unbox", ZType.OBJECT, ZType.OBJECT,
                (a, c) -> Values.unbox(a.get(0)));
        r.register("object", "typeOf", ZType.OBJECT, ZType.STRING,
                (a, c) -> newString(c, typeTag(a.get(0))));
        r.register("object", "fieldNames", ZType.OBJECT, stringArray,
                (a, c) -> newStringArray(c, instanceFieldNames(a.get(0))));
        r.register("object", "fieldType", Arrays.asList(ZType.OBJECT, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, fieldTypeTag(a.get(0), stringArg(a, 1), c)));
        r.register("object", "getField", Arrays.asList(ZType.OBJECT, ZType.STRING), ZType.OBJECT,
                (a, c) -> getField(a.get(0), stringArg(a, 1)));
        r.register("object", "setField", Arrays.asList(ZType.OBJECT, ZType.STRING, ZType.OBJECT), ZType.VOID,
                (a, c) -> {
                    setField(a.get(0), stringArg(a, 1), a.get(2), c);
                    return null;
                });
        r.register("object", "alloc", ZType.STRING, ZType.OBJECT,
                (a, c) -> allocZObject(stringArg(a, 0), c));
        r.register("array", "length", ZType.OBJECT, ZType.INT,
                (a, c) -> ((ZArray) a.get(0)).length());
        r.register("array", "elementType", ZType.OBJECT, ZType.STRING,
                (a, c) -> newString(c, descriptorOf(((ZArray) a.get(0)).elementType)));
        r.register("array", "get", Arrays.asList(ZType.OBJECT, ZType.INT), ZType.OBJECT,
                (a, c) -> ((ZArray) a.get(0)).get(intArg(a, 1)));
        r.register("array", "set", Arrays.asList(ZType.OBJECT, ZType.INT, ZType.OBJECT), ZType.VOID,
                (a, c) -> {
                    ((ZArray) a.get(0)).set(intArg(a, 1), a.get(2));
                    return null;
                });
        r.register("array", "allocate", Arrays.asList(ZType.STRING, ZType.INT), ZType.OBJECT,
                (a, c) -> {
                    ZType elem = ZType.parse(stringArg(a, 0));
                    int len = intArg(a, 1);
                    if (len < 0 || len > 1_000_000) throw new IllegalArgumentException("非法数组长度: " + len);
                    return new ZArray(elem, len);
                });
        r.register("system", "arraycopy",
                Arrays.asList(ZType.OBJECT, ZType.INT, ZType.OBJECT, ZType.INT, ZType.INT), ZType.VOID,
                (a, c) -> {
                    ZArray src = (ZArray) a.get(0);
                    ZArray dst = (ZArray) a.get(2);
                    int srcPos = intArg(a, 1);
                    int dstPos = intArg(a, 3);
                    int len = intArg(a, 4);
                    if (len < 0 || srcPos < 0 || dstPos < 0
                            || srcPos + len > src.length() || dstPos + len > dst.length()) {
                        throw new IndexOutOfBoundsException("arraycopy 越界");
                    }
                    for (int i = 0; i < len; i++) dst.set(dstPos + i, src.get(srcPos + i));
                    return null;
                });
        r.register("system", "assertionsEnabled", Collections.emptyList(), ZType.BOOLEAN,
                (a, c) -> Assertions.enabled());
        r.register("system", "property", ZType.STRING, ZType.STRING, (a, c) -> {
            String key = stringArg(a, 0);
            if (!java.util.Arrays.asList("user.dir", "user.home", "java.io.tmpdir",
                    "file.separator", "line.separator", "os.name", "java.version")
                    .contains(key)) {
                return newString(c, "");
            }
            String value = System.getProperty(key, "");
            return newString(c, value == null ? "" : value);
        });
        r.register("ast", "parse", ZType.STRING, ZType.STRING,
                (a, c) -> newString(c, z.lang.AstJson.parse(stringArg(a, 0))));
        r.register("ast", "tree", ZType.STRING, ZType.STRING,
                (a, c) -> newString(c, z.lang.AstJson.tree(r.fs, stringArg(a, 0))));
        r.register("reflect", "classNames", ZType.VOID, stringArray,
                (a, c) -> newStringArray(c, c.annotations.classNames()));
        r.register("reflect", "methodNames", ZType.STRING, stringArray,
                (a, c) -> newStringArray(c, c.registry.typeMethods.getOrDefault(stringArg(a, 0),
                        Collections.emptyList())));
        r.register("reflect", "methodType",
                Arrays.asList(ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, c.registry.typeReturnTypes.getOrDefault(
                        stringArg(a, 0) + "#" + stringArg(a, 1), "")));
        r.register("reflect", "fieldNames", ZType.STRING, stringArray,
                (a, c) -> newStringArray(c, c.registry.typeMemberNames.getOrDefault(stringArg(a, 0),
                        Collections.emptyList())));
        r.register("reflect", "newInstance",
                Arrays.asList(ZType.STRING, ZType.array(ZType.OBJECT)), ZType.OBJECT,
                (a, c) -> requireReflector(c).newInstance(stringArg(a, 0), objectList(a.get(1))));
        r.register("reflect", "invoke",
                Arrays.asList(ZType.OBJECT, ZType.STRING, ZType.array(ZType.OBJECT)), ZType.OBJECT,
                (a, c) -> requireReflector(c).invoke(asZObject(a.get(0)), stringArg(a, 1),
                        objectList(a.get(2))));
        r.register("reflect", "invokeStatic",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.array(ZType.OBJECT)), ZType.OBJECT,
                (a, c) -> requireReflector(c).invokeStatic(stringArg(a, 0), stringArg(a, 1),
                        objectList(a.get(2))));
        r.register("reflect", "proxy",
                Arrays.asList(ZType.STRING, ZType.OBJECT), ZType.OBJECT,
                (a, c) -> newProxy(stringArg(a, 0), a.get(1), c, null));
        r.register("reflect", "proxyFor",
                Arrays.asList(ZType.STRING, ZType.array(ZType.STRING), ZType.OBJECT), ZType.OBJECT,
                (a, c) -> newProxy(stringArg(a, 0), a.get(2), c, stringList(a.get(1))));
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
        r.register("annotation", "paramHas",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.INT, ZType.STRING), ZType.BOOLEAN,
                (a, c) -> c.annotations.has(paramKey(a), stringArg(a, 3)));
        r.register("annotation", "paramValue",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.INT, ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, orEmpty(c.annotations.valueOf(paramKey(a), stringArg(a, 3), stringArg(a, 4)))));
        registerZdb(r);
        registerFileSystem(r);
        registerCodec(r);
        registerNetwork(r);
        registerProcess(r);
        registerHost(r);
        registerClass(r);
        return r;
    }

    /** 宿主会话引擎门面：供 std.host.Host 标准类管理会话级 ZHost 与 SQL/Shell/补全等能力。 */
    private static final DemoHost DEMO_HOST = new DemoHost();

    public static DemoHost demoHost() {
        return DEMO_HOST;
    }

    private static void registerHost(NativeRegistry r) {
        r.register("host", "session", ZType.VOID, ZType.STRING,
                (a, c) -> newString(c, DEMO_HOST.newSession()));
        r.register("host", "call",
                Arrays.asList(ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, DEMO_HOST.call(stringArg(a, 0), stringArg(a, 1))));
    }

    /** 当前引擎单类替换：供内嵌框架执行受控业务发布，返回旧类源码用于回滚。 */
    private static void registerClass(NativeRegistry r) {
        r.register("zclass", "replace", Arrays.asList(ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> {
                    requireReflector(c);
                    return newString(c, c.registry.reflector.replaceClass(
                            stringArg(a, 0), stringArg(a, 1)));
                });
        r.register("zclass", "drop", ZType.STRING, ZType.VOID,
                (a, c) -> {
                    requireReflector(c);
                    c.registry.reflector.dropClass(stringArg(a, 0));
                    return null;
                });
        r.register("zclass", "commit", Arrays.asList(ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> {
                    requireReflector(c);
                    try {
                        List<String> old = c.registry.reflector.commitClasses(
                                stringArrayArg(a, 0), stringArrayArg(a, 1));
                        return newString(c, z.db.data.store.Json.stringify(old));
                    } catch (RuntimeException e) {
                        Map<String, Object> err = new LinkedHashMap<>();
                        err.put("ok", Boolean.FALSE);
                        err.put("error", e.getMessage() == null ? e.toString() : e.getMessage());
                        return newString(c, z.db.data.store.Json.stringify(err));
                    }
                });
        r.register("zclass", "dropAll", ZType.STRING, ZType.VOID,
                (a, c) -> {
                    requireReflector(c);
                    c.registry.reflector.dropClasses(stringArrayArg(a, 0));
                    return null;
                });
    }

    /** 解析字符串数组 JSON（如 ["a","b"]）；非数组或元素非字符串时抛出明确错误。 */
    private static List<String> stringArrayArg(List<Object> args, int index) {
        Object parsed = z.db.data.store.Json.parse(stringArg(args, index));
        List<Object> raw = z.db.data.store.Json.asArray(parsed);
        if (raw == null) throw new IllegalArgumentException("需要 JSON 字符串数组");
        List<String> out = new ArrayList<>();
        for (Object item : raw) {
            if (!(item instanceof String)) throw new IllegalArgumentException("数组元素必须是字符串");
            out.add((String) item);
        }
        return out;
    }

    /** zdb 驱动桥接：Z 服务注册分发入口，Java JDBC 驱动与 Z 内存库双向互通。 */
    private static void registerZdb(NativeRegistry r) {
        r.register("zdb", "bridge.register",
                Arrays.asList(ZType.STRING, ZType.STRING), ZType.VOID,
                (a, c) -> {
                    requireReflector(c);
                    DriverBridge.register(stringArg(a, 0), stringArg(a, 1),
                            c.registry.reflector, text -> newString(c, text));
                    return null;
                });
        r.register("zdb", "java.execute",
                Arrays.asList(ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, JavaDriverDelegate.execute(stringArg(a, 0), stringArg(a, 1))));
        r.register("zdb", "java.close", ZType.STRING, ZType.VOID,
                (a, c) -> {
                    JavaDriverDelegate.close(stringArg(a, 0));
                    return null;
                });
        /** 自测入口：从 Z 侧经 java.sql.DriverManager 执行一次 SQL，返回 JSON 结果数组。 */
        r.register("zdb", "jdbc.check",
                Arrays.asList(ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, JavaDriverDelegate.execute(stringArg(a, 0), stringArg(a, 1))));
        registerJdbc(r);
    }

    /** 底层 JDBC 句柄原生：供 Z 侧连接池与 JdbcTemplate 复用真实 java.sql.Connection。 */
    private static void registerJdbc(NativeRegistry r) {
        r.register("jdbc", "open",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.STRING), ZType.LONG,
                (a, c) -> z.db.jdbc.NativeJdbc.open(stringArg(a, 0), stringArg(a, 1), stringArg(a, 2)));
        r.register("jdbc", "close", ZType.LONG, ZType.VOID,
                (a, c) -> {
                    z.db.jdbc.NativeJdbc.close(longArg(a, 0));
                    return null;
                });
        r.register("jdbc", "isValid", ZType.LONG, ZType.BOOLEAN,
                (a, c) -> z.db.jdbc.NativeJdbc.isValid(longArg(a, 0)));
        r.register("jdbc", "prepare",
                Arrays.asList(ZType.LONG, ZType.STRING), ZType.LONG,
                (a, c) -> z.db.jdbc.NativeJdbc.prepare(longArg(a, 0), stringArg(a, 1)));
        r.register("jdbc", "closeStatement", ZType.LONG, ZType.VOID,
                (a, c) -> {
                    z.db.jdbc.NativeJdbc.closeStatement(longArg(a, 0));
                    return null;
                });
        r.register("jdbc", "setObject",
                Arrays.asList(ZType.LONG, ZType.INT, ZType.OBJECT), ZType.VOID,
                (a, c) -> {
                    z.db.jdbc.NativeJdbc.setObject(longArg(a, 0), intArg(a, 1), a.get(2));
                    return null;
                });
        r.register("jdbc", "setNull",
                Arrays.asList(ZType.LONG, ZType.INT), ZType.VOID,
                (a, c) -> {
                    z.db.jdbc.NativeJdbc.setNull(longArg(a, 0), intArg(a, 1));
                    return null;
                });
        r.register("jdbc", "setQueryTimeout",
                Arrays.asList(ZType.LONG, ZType.INT), ZType.VOID,
                (a, c) -> {
                    z.db.jdbc.NativeJdbc.setQueryTimeout(longArg(a, 0), intArg(a, 1));
                    return null;
                });
        r.register("jdbc", "clearParameters", ZType.LONG, ZType.VOID,
                (a, c) -> {
                    z.db.jdbc.NativeJdbc.clearParameters(longArg(a, 0));
                    return null;
                });
        r.register("jdbc", "addBatch", ZType.LONG, ZType.VOID,
                (a, c) -> {
                    z.db.jdbc.NativeJdbc.addBatch(longArg(a, 0));
                    return null;
                });
        r.register("jdbc", "execute", ZType.LONG, ZType.STRING,
                (a, c) -> newString(c, z.db.jdbc.NativeJdbc.execute(longArg(a, 0))));
        r.register("jdbc", "executeBatch", ZType.LONG, ZType.STRING,
                (a, c) -> newString(c, z.db.jdbc.NativeJdbc.executeBatch(longArg(a, 0))));
    }

    /** 外部进程原生签名；默认未授权，需显式开启进程能力。 */
    private static void registerProcess(NativeRegistry r) {
        r.register("process", "exec",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.INT), ZType.STRING,
                (a, c) -> newString(c, r.process.exec(stringArg(a, 0), stringArg(a, 1), intArg(a, 2))));
    }

    /** 并发原语注册：在标准白名单上注入宿主线程启动器。 */
    private static void registerConcurrent(NativeRegistry r, ThreadLauncher launcher) {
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
        r.register("concurrent", "threadId", ZType.VOID, ZType.LONG,
                (a, c) -> Thread.currentThread().getId());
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
    }

    /** 受根目录约束的文件与流原生签名；运行期未授权文件系统时抛 SecurityException。 */
    private static void registerFileSystem(NativeRegistry r) {
        ZType bytes = ZType.array(ZType.BYTE);
        ZType strings = ZType.array(ZType.STRING);
        r.register("io", "fileRead", ZType.STRING, ZType.STRING,
                (a, c) -> newString(c, requireFs(r).readAllText(stringArg(a, 0))));
        r.register("io", "fileWrite", Arrays.asList(ZType.STRING, ZType.STRING), ZType.VOID, (a, c) -> {
            requireFs(r).writeAllText(stringArg(a, 0), stringArg(a, 1));
            return null;
        });
        r.register("io", "fileExists", ZType.STRING, ZType.BOOLEAN,
                (a, c) -> requireFs(r).exists(stringArg(a, 0)));
        r.register("io", "fileDelete", ZType.STRING, ZType.BOOLEAN,
                (a, c) -> requireFs(r).delete(stringArg(a, 0)));
        r.register("io", "fileAppend", Arrays.asList(ZType.STRING, ZType.STRING), ZType.VOID, (a, c) -> {
            requireFs(r).appendText(stringArg(a, 0), stringArg(a, 1));
            return null;
        });
        r.register("io", "fileReadBytes", ZType.STRING, bytes,
                (a, c) -> FsService.toZBytes(requireFs(r).readAllBytes(stringArg(a, 0))));
        r.register("io", "fileWriteBytes", Arrays.asList(ZType.STRING, bytes), ZType.VOID, (a, c) -> {
            requireFs(r).writeAllBytes(stringArg(a, 0), FsService.toJavaBytes((ZArray) a.get(1)));
            return null;
        });
        r.register("io", "fileIsFile", ZType.STRING, ZType.BOOLEAN,
                (a, c) -> requireFs(r).isFile(stringArg(a, 0)));
        r.register("io", "fileIsDirectory", ZType.STRING, ZType.BOOLEAN,
                (a, c) -> requireFs(r).isDirectory(stringArg(a, 0)));
        r.register("io", "fileSize", ZType.STRING, ZType.LONG,
                (a, c) -> requireFs(r).size(stringArg(a, 0)));
        r.register("io", "fileLastModified", ZType.STRING, ZType.LONG,
                (a, c) -> requireFs(r).lastModified(stringArg(a, 0)));
        r.register("io", "fileList", ZType.STRING, strings,
                (a, c) -> newStringArray(c, requireFs(r).list(stringArg(a, 0))));
        r.register("io", "fileWalk", ZType.STRING, strings,
                (a, c) -> newStringArray(c, requireFs(r).walk(stringArg(a, 0))));
        r.register("io", "fileMkdirs", ZType.STRING, ZType.VOID, (a, c) -> {
            requireFs(r).createDirectories(stringArg(a, 0));
            return null;
        });
        r.register("io", "fileCopy", Arrays.asList(ZType.STRING, ZType.STRING), ZType.VOID, (a, c) -> {
            requireFs(r).copy(stringArg(a, 0), stringArg(a, 1));
            return null;
        });
        r.register("io", "fileMove", Arrays.asList(ZType.STRING, ZType.STRING), ZType.VOID, (a, c) -> {
            requireFs(r).move(stringArg(a, 0), stringArg(a, 1));
            return null;
        });
        r.register("io", "openRead", Arrays.asList(ZType.STRING, ZType.BOOLEAN), ZType.LONG,
                (a, c) -> requireFs(r).openRead(stringArg(a, 0), Boolean.TRUE.equals(a.get(1))));
        r.register("io", "openWrite", Arrays.asList(ZType.STRING, ZType.BOOLEAN, ZType.BOOLEAN), ZType.LONG,
                (a, c) -> requireFs(r).openWrite(stringArg(a, 0),
                        Boolean.TRUE.equals(a.get(1)), Boolean.TRUE.equals(a.get(2))));
        r.register("io", "readByte", ZType.LONG, ZType.INT,
                (a, c) -> requireFs(r).readByte(longArg(a, 0)));
        r.register("io", "readBytes", Arrays.asList(ZType.LONG, ZType.INT), bytes,
                (a, c) -> FsService.toZBytes(requireFs(r).readBytes(longArg(a, 0), intArg(a, 1))));
        r.register("io", "readChar", ZType.LONG, ZType.INT,
                (a, c) -> requireFs(r).readChar(longArg(a, 0)));
        r.register("io", "readText", Arrays.asList(ZType.LONG, ZType.INT), ZType.STRING,
                (a, c) -> newString(c, requireFs(r).readText(longArg(a, 0), intArg(a, 1))));
        r.register("io", "writeByte", Arrays.asList(ZType.LONG, ZType.INT), ZType.VOID, (a, c) -> {
            requireFs(r).writeByte(longArg(a, 0), intArg(a, 1));
            return null;
        });
        r.register("io", "writeBytes", Arrays.asList(ZType.LONG, bytes), ZType.VOID, (a, c) -> {
            requireFs(r).writeBytes(longArg(a, 0), FsService.toJavaBytes((ZArray) a.get(1)));
            return null;
        });
        r.register("io", "writeChar", Arrays.asList(ZType.LONG, ZType.INT), ZType.VOID, (a, c) -> {
            requireFs(r).writeChar(longArg(a, 0), intArg(a, 1));
            return null;
        });
        r.register("io", "writeText", Arrays.asList(ZType.LONG, ZType.STRING), ZType.VOID, (a, c) -> {
            requireFs(r).writeText(longArg(a, 0), stringArg(a, 1));
            return null;
        });
        r.register("io", "flush", ZType.LONG, ZType.VOID, (a, c) -> {
            requireFs(r).flush(longArg(a, 0));
            return null;
        });
        r.register("io", "close", ZType.LONG, ZType.VOID, (a, c) -> {
            requireFs(r).close(longArg(a, 0));
            return null;
        });
    }

    private static FsService requireFs(NativeRegistry r) {
        if (r.fs == null) {
            throw new SecurityException("当前宿主未授权文件系统；请通过 --fs-root 或 ZEngine.withFileSystem 授权");
        }
        return r.fs;
    }

    /** 编解码与正则原生签名（无安全边界限制，句柄由宿主持有）。 */
    private static void registerCodec(NativeRegistry r) {
        ZType bytes = ZType.array(ZType.BYTE);
        ZType strings = ZType.array(ZType.STRING);
        r.register("codec", "base64Encode", ZType.STRING, ZType.STRING,
                (a, c) -> newString(c, r.codec.base64Encode(stringArg(a, 0))));
        r.register("codec", "base64EncodeBytes", bytes, ZType.STRING,
                (a, c) -> newString(c, r.codec.base64EncodeBytes(CodecService.toJavaBytes((ZArray) a.get(0)))));
        r.register("codec", "base64Decode", ZType.STRING, bytes,
                (a, c) -> CodecService.toZBytes(r.codec.base64Decode(stringArg(a, 0))));
        r.register("codec", "hexEncode", bytes, ZType.STRING,
                (a, c) -> newString(c, r.codec.hexEncode(CodecService.toJavaBytes((ZArray) a.get(0)))));
        r.register("codec", "hexDecode", ZType.STRING, bytes,
                (a, c) -> CodecService.toZBytes(r.codec.hexDecode(stringArg(a, 0))));
        r.register("codec", "urlEncode", ZType.STRING, ZType.STRING,
                (a, c) -> newString(c, r.codec.urlEncode(stringArg(a, 0))));
        r.register("codec", "urlDecode", ZType.STRING, ZType.STRING,
                (a, c) -> newString(c, r.codec.urlDecode(stringArg(a, 0))));
        r.register("codec", "encode", Arrays.asList(ZType.STRING, ZType.STRING), bytes,
                (a, c) -> CodecService.toZBytes(r.codec.encode(stringArg(a, 0), stringArg(a, 1))));
        r.register("codec", "decode", Arrays.asList(bytes, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, r.codec.decode(CodecService.toJavaBytes((ZArray) a.get(0)), stringArg(a, 1))));
        r.register("codec", "zip", bytes, bytes,
                (a, c) -> CodecService.toZBytes(r.codec.zip(CodecService.toJavaBytes((ZArray) a.get(0)))));
        r.register("codec", "unzip", bytes, bytes,
                (a, c) -> CodecService.toZBytes(r.codec.unzip(CodecService.toJavaBytes((ZArray) a.get(0)))));
        r.register("regex", "compile", ZType.STRING, ZType.LONG,
                (a, c) -> r.codec.compile(stringArg(a, 0)));
        r.register("regex", "matcher", Arrays.asList(ZType.LONG, ZType.STRING), ZType.LONG,
                (a, c) -> r.codec.matcher(longArg(a, 0), stringArg(a, 1)));
        r.register("regex", "find", ZType.LONG, ZType.BOOLEAN,
                (a, c) -> r.codec.find(longArg(a, 0)));
        r.register("regex", "matchesHandle", ZType.LONG, ZType.BOOLEAN,
                (a, c) -> r.codec.matches(longArg(a, 0)));
        r.register("regex", "lookingAt", ZType.LONG, ZType.BOOLEAN,
                (a, c) -> r.codec.lookingAt(longArg(a, 0)));
        r.register("regex", "group", Arrays.asList(ZType.LONG, ZType.INT), ZType.STRING,
                (a, c) -> newString(c, orEmpty(r.codec.group(longArg(a, 0), intArg(a, 1)))));
        r.register("regex", "groupCount", ZType.LONG, ZType.INT,
                (a, c) -> r.codec.groupCount(longArg(a, 0)));
        r.register("regex", "start", Arrays.asList(ZType.LONG, ZType.INT), ZType.INT,
                (a, c) -> r.codec.start(longArg(a, 0), intArg(a, 1)));
        r.register("regex", "end", Arrays.asList(ZType.LONG, ZType.INT), ZType.INT,
                (a, c) -> r.codec.end(longArg(a, 0), intArg(a, 1)));
        r.register("regex", "replaceAllHandle", Arrays.asList(ZType.LONG, ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, r.codec.replaceAll(longArg(a, 0), stringArg(a, 1), stringArg(a, 2))));
        r.register("regex", "splitHandle", Arrays.asList(ZType.LONG, ZType.STRING), strings,
                (a, c) -> newStringArray(c, r.codec.split(longArg(a, 0), stringArg(a, 1))));
        r.register("regex", "matches", Arrays.asList(ZType.STRING, ZType.STRING), ZType.BOOLEAN,
                (a, c) -> r.codec.matches(stringArg(a, 0), stringArg(a, 1)));
        r.register("regex", "replaceAll", Arrays.asList(ZType.STRING, ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, r.codec.replaceAll(stringArg(a, 0), stringArg(a, 1), stringArg(a, 2))));
        r.register("regex", "split", Arrays.asList(ZType.STRING, ZType.STRING), strings,
                (a, c) -> newStringArray(c, r.codec.split(stringArg(a, 0), stringArg(a, 1))));
        r.register("regex", "close", ZType.LONG, ZType.VOID, (a, c) -> {
            r.codec.close(longArg(a, 0));
            return null;
        });
    }

    /** 网络原生签名；默认未授权，需显式开启网络能力。 */
    private static void registerNetwork(NativeRegistry r) {
        ZType bytes = ZType.array(ZType.BYTE);
        r.register("net", "httpGet", ZType.STRING, ZType.STRING,
                (a, c) -> newString(c, requireNet(r).httpGet(stringArg(a, 0))));
        r.register("net", "httpGetBytes", ZType.STRING, bytes,
                (a, c) -> CodecService.toZBytes(requireNet(r).httpGetBytes(stringArg(a, 0))));
        r.register("net", "httpPost",
                Arrays.asList(ZType.STRING, ZType.STRING, ZType.STRING), ZType.STRING,
                (a, c) -> newString(c, requireNet(r).httpPost(stringArg(a, 0), stringArg(a, 1), stringArg(a, 2))));
        r.register("net", "httpStatus", ZType.STRING, ZType.INT,
                (a, c) -> requireNet(r).httpStatus(stringArg(a, 0)));
        r.register("net", "httpDownload", Arrays.asList(ZType.STRING, ZType.STRING), ZType.LONG,
                (a, c) -> requireNet(r).httpDownload(stringArg(a, 0), stringArg(a, 1)));
        r.register("net", "socketConnect", Arrays.asList(ZType.STRING, ZType.INT), ZType.LONG,
                (a, c) -> requireNet(r).socketConnect(stringArg(a, 0), intArg(a, 1)));
        r.register("net", "socketRead", Arrays.asList(ZType.LONG, ZType.INT), bytes,
                (a, c) -> CodecService.toZBytes(requireNet(r).socketRead(longArg(a, 0), intArg(a, 1))));
        r.register("net", "socketWrite", Arrays.asList(ZType.LONG, bytes), ZType.VOID, (a, c) -> {
            requireNet(r).socketWrite(longArg(a, 0), CodecService.toJavaBytes((ZArray) a.get(1)));
            return null;
        });
        r.register("net", "socketReadSome", Arrays.asList(ZType.LONG, ZType.INT), bytes,
                (a, c) -> CodecService.toZBytes(requireNet(r).socketReadSome(longArg(a, 0), intArg(a, 1))));
        r.register("net", "socketTimeout", Arrays.asList(ZType.LONG, ZType.INT), ZType.VOID, (a, c) -> {
            requireNet(r).socketTimeout(longArg(a, 0), intArg(a, 1));
            return null;
        });
        r.register("net", "socketClose", ZType.LONG, ZType.VOID, (a, c) -> {
            requireNet(r).socketClose(longArg(a, 0));
            return null;
        });
        r.register("net", "serverBind", Arrays.asList(ZType.STRING, ZType.INT), ZType.LONG,
                (a, c) -> requireNet(r).serverSocketBind(stringArg(a, 0), intArg(a, 1)));
        r.register("net", "serverPort", ZType.LONG, ZType.INT,
                (a, c) -> requireNet(r).serverSocketPort(longArg(a, 0)));
        r.register("net", "serverAccept", ZType.LONG, ZType.LONG,
                (a, c) -> requireNet(r).serverSocketAccept(longArg(a, 0)));
        r.register("net", "serverClose", ZType.LONG, ZType.VOID, (a, c) -> {
            requireNet(r).serverSocketClose(longArg(a, 0));
            return null;
        });
    }

    private static NetService requireNet(NativeRegistry r) {
        if (r.net == null || !r.net.allowed()) {
            throw new SecurityException("当前宿主未授权网络；请通过 --net 或 ZEngine.withNetwork 开启");
        }
        return r.net;
    }

    public CodecService codec() { return codec; }
    public NetService network() { return net; }

    public FsService fileSystem() { return fs; }

    private static long longArg(List<Object> args, int index) {
        return ((Number) args.get(index)).longValue();
    }

    private static String stringArg(List<Object> args, int index) {
        Object value = args.get(index);
        if (value instanceof ZString) return ((ZString) value).value();
        return value == null ? "" : value.toString();
    }

    private static ZString newString(Context c, String text) {
        return c.table == null ? new ZString(0, text) : c.table.intern(text);
    }

    private static Reflector requireReflector(Context c) {
        Reflector r = c.registry != null ? c.registry.reflector : null;
        if (r == null) throw new IllegalStateException("当前宿主未装配受限反射回调");
        return r;
    }

    private static ZObject asZObject(Object value) {
        if (value instanceof ZObject) return (ZObject) value;
        throw new IllegalArgumentException("反射调用目标必须是 Z 对象");
    }

    private static List<Object> objectList(Object raw) {
        if (!(raw instanceof ZArray)) return Collections.emptyList();
        ZArray arr = (ZArray) raw;
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) out.add(Values.unbox(arr.get(i)));
        return out;
    }

    private static int objectHash(Object value) {
        if (value == null) return 0;
        Object unwrapped = Values.unbox(value);
        if (unwrapped != value) return objectHash(unwrapped);
        if (value instanceof ZString) return ((ZString) value).value().hashCode();
        if (value instanceof ZObject) return (int) (((ZObject) value).oid & 0x7fffffffL);
        return value.hashCode();
    }

    /** 运行期类型判断：支持 Z 对象、字符串、数组、包装类与 Object。 */
    private static boolean instanceOf(Object raw, String typeName) {
        if (raw == null) return false;
        if ("Object".equals(typeName)) return true;
        Object value = Values.unbox(raw);
        if (value instanceof ZString) {
            return "String".equals(typeName) || "java.lang.String".equals(typeName);
        }
        if (value instanceof ZArray) return "Array".equals(typeName) || typeName.endsWith("[]");
        if (value instanceof ZObject) {
            ZObject obj = (ZObject) value;
            if (obj.isInstanceOf(typeName)) return true;
            String wrapper = Values.primitiveOfWrapper(typeName) == null ? null : typeName;
            return false;
        }
        String simple = typeName.substring(typeName.lastIndexOf('.') + 1);
        if (value instanceof Boolean) return "Boolean".equals(simple) || "boolean".equals(simple);
        if (value instanceof Character) return "Character".equals(simple) || "char".equals(simple);
        if (value instanceof Byte) return "Byte".equals(simple) || "byte".equals(simple);
        if (value instanceof Short) return "Short".equals(simple) || "short".equals(simple);
        if (value instanceof Integer) return "Integer".equals(simple) || "int".equals(simple);
        if (value instanceof Long) return "Long".equals(simple) || "long".equals(simple);
        if (value instanceof Float) return "Float".equals(simple) || "float".equals(simple);
        if (value instanceof Double) return "Double".equals(simple) || "double".equals(simple);
        return false;
    }

    /** 运行期精确类型标签：null / 基本类型 / String / T[] / Z 类名。 */
    private static String typeTag(Object value) {
        if (value == null) return "null";
        Object unwrapped = Values.unbox(value);
        if (unwrapped != value) return typeTag(unwrapped);
        if (value instanceof ZString) return "String";
        if (value instanceof ZArray) return ((ZArray) value).elementType.descriptor() + "[]";
        if (value instanceof ZObject) return ((ZObject) value).className;
        if (value instanceof Boolean) return "boolean";
        if (value instanceof Byte) return "byte";
        if (value instanceof Short) return "short";
        if (value instanceof Character) return "char";
        if (value instanceof Integer) return "int";
        if (value instanceof Long) return "long";
        if (value instanceof Float) return "float";
        if (value instanceof Double) return "double";
        throw new IllegalArgumentException("不支持的 Z 值类型: " + value.getClass().getName());
    }

    private static String descriptorOf(ZType type) {
        if (type.kind == ZType.Kind.REF && type.className == null) return "Object";
        return type.descriptor();
    }

    private static List<String> instanceFieldNames(Object value) {
        if (!(value instanceof ZObject)) return Collections.emptyList();
        List<String> names = new ArrayList<>(((ZObject) value).fields.keySet());
        Collections.sort(names);
        return names;
    }

    private static String fieldTypeTag(Object value, String field, Context c) {
        if (value instanceof ZObject) {
            ZObject obj = (ZObject) value;
            Map<String, ZType> declared = c.registry == null
                    ? null : c.registry.typeFields().get(obj.className);
            if (declared != null && declared.containsKey(field)) return descriptorOf(declared.get(field));
            if (obj.fields.containsKey(field)) return typeTag(obj.fields.get(field));
        }
        return "";
    }

    private static Object getField(Object value, String field) {
        if (!(value instanceof ZObject)) {
            throw new IllegalArgumentException("getField 仅支持 Z 对象: " + typeTag(value));
        }
        ZObject obj = (ZObject) value;
        if (!obj.fields.containsKey(field)) {
            throw new IllegalArgumentException("对象没有字段: " + obj.className + "." + field);
        }
        return obj.fields.get(field);
    }

    private static void setField(Object value, String field, Object raw, Context c) {
        if (!(value instanceof ZObject)) {
            throw new IllegalArgumentException("setField 仅支持 Z 对象: " + typeTag(value));
        }
        ZObject obj = (ZObject) value;
        Object target = raw;
        Map<String, ZType> declared = c.registry == null
                ? null : c.registry.typeFields().get(obj.className);
        if (declared != null) {
            ZType type = declared.get(field);
            if (type == null) throw new IllegalArgumentException("未知字段: " + obj.className + "." + field);
            target = convertForField(raw, type, c.table);
        } else if (obj.fields.containsKey(field)) {
            ZType inferred = inferType(obj.fields.get(field));
            if (inferred != null) target = convertForField(raw, inferred, c.table);
        }
        obj.fields.put(field, target);
    }

    private static Object convertForField(Object raw, ZType type, ObjectTable table) {
        if (type.kind == ZType.Kind.REF && Values.primitiveOfWrapper(type.className) != null) {
            return Values.convertWithTable(raw, type, table);
        }
        if (type.kind == ZType.Kind.REF || type.kind == ZType.Kind.ARRAY) {
            return Values.convert(raw, type);
        }
        return Values.convertWithTable(Values.unbox(raw), type, table);
    }

    private static ZType inferType(Object value) {
        if (value == null) return ZType.OBJECT;
        if (value instanceof ZString) return ZType.STRING;
        if (value instanceof ZArray) return ZType.array(((ZArray) value).elementType);
        if (value instanceof ZObject) {
            ZObject obj = (ZObject) value;
            ZType primitive = Values.primitiveOfWrapper(obj.className);
            return primitive == null ? ZType.ref(obj.className) : primitive;
        }
        if (value instanceof Boolean) return ZType.BOOLEAN;
        if (value instanceof Byte) return ZType.BYTE;
        if (value instanceof Short) return ZType.SHORT;
        if (value instanceof Character) return ZType.CHAR;
        if (value instanceof Integer) return ZType.INT;
        if (value instanceof Long) return ZType.LONG;
        if (value instanceof Float) return ZType.FLOAT;
        if (value instanceof Double) return ZType.DOUBLE;
        return null;
    }

    /** 按已知 Z 类声明分配空对象并填充字段零值；严禁构造任意宿主类。 */
    private static ZObject allocZObject(String className, Context c) {
        Map<String, ZType> declared = c.registry == null
                ? null : c.registry.typeFields().get(className);
        if (declared == null) throw new IllegalArgumentException("未知 Z 类，无法反序列化: " + className);
        ZObject obj = c.table == null ? new ZObject(0, className)
                : new ZObject(c.table.allocateOid(), className);
        for (Map.Entry<String, ZType> e : declared.entrySet()) {
            obj.fields.put(e.getKey(), e.getValue().zeroValue());
        }
        if (c.table != null) c.table.put(obj);
        return obj;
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

    private static String repeatString(String text, int count) {
        if (count < 0) throw new IllegalArgumentException("String.repeat 次数不能为负: " + count);
        StringBuilder sb = new StringBuilder(text.length() * count);
        for (int i = 0; i < count; i++) sb.append(text);
        return sb.toString();
    }

    private static String joinString(String sep, ZArray parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(Values.print(parts.get(i)));
        }
        return sb.toString();
    }

    private static String fromChars(ZArray data, int count) {
        if (count < 0 || count > data.length()) {
            throw new IllegalArgumentException("fromChars 长度越界: " + count);
        }
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) sb.append((Character) data.get(i));
        return sb.toString();
    }

    /** 轻量格式化：支持 %s %d %f %.Nf %b %c %x %% 与顺序参数。 */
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
                    else sb.append(String.valueOf(Values.print(arg)).charAt(0));
                    break;
                case 'f':
                    double d = ((Number) arg).doubleValue();
                    sb.append(precision >= 0
                            ? String.format(java.util.Locale.ROOT, "%." + precision + "f", d)
                            : Double.toString(d));
                    break;
                default: throw new IllegalArgumentException("String.format 不支持的转换: %" + conv);
            }
            i = j;
        }
        return sb.toString();
    }

    private static ZArray newStringArray(Context c, List<String> values) {
        List<Object> items = new ArrayList<>();
        for (String value : values) items.add(newString(c, value));
        return new ZArray(ZType.STRING, items);
    }

    private static List<String> stringList(Object raw) {
        if (!(raw instanceof ZArray)) return Collections.emptyList();
        ZArray arr = (ZArray) raw;
        List<String> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) out.add(stringArg(Collections.singletonList(arr.get(i)), 0));
        return out;
    }

    private static String paramKey(List<Object> a) {
        return stringArg(a, 0) + "#" + stringArg(a, 1) + "@" + intArg(a, 2);
    }

    /** 构造接口动态代理对象：className 即接口全限定名，调用转发给 Z 侧处理器。 */
    private static Object newProxy(String interfaceName, Object handler, Context c, List<String> interfaces) {
        if (interfaceName == null || interfaceName.trim().isEmpty()) {
            throw new IllegalArgumentException("动态代理接口名不能为空");
        }
        if (!(handler instanceof ZObject)) {
            throw new IllegalArgumentException("动态代理处理器必须是 Z 对象");
        }
        List<String> all = new ArrayList<>();
        all.add(interfaceName);
        if (interfaces != null) for (String name : interfaces) if (!all.contains(name)) all.add(name);
        ObjectTable table = c.table;
        ZObject proxy = table == null ? new ZObject(0, interfaceName, all)
                : new ZObject(table.allocateOid(), interfaceName, all);
        proxy.proxyHandler = handler;
        if (table != null) table.put(proxy);
        return proxy;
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

    public Map<String, Map<String, ZType>> typeFields() { return typeFields; }

    /** 注入已加载源码与类库的实例字段声明；仅白名单内的 Z 类可被反序列化分配。 */
    public void setTypeFields(Map<String, Map<String, ZType>> fields) {
        this.typeFields = fields == null ? Collections.emptyMap() : Collections.unmodifiableMap(fields);
    }

    public void setReflectMetadata(Map<String, List<String>> methods,
                                   Map<String, List<String>> memberNames) {
        setReflectMetadata(methods, memberNames, Collections.emptyMap());
    }

    /** 装配源码/类库反射元数据，包含方法返回类型（供 reflect.methodType 使用）。 */
    public void setReflectMetadata(Map<String, List<String>> methods,
                                   Map<String, List<String>> memberNames,
                                   Map<String, String> returnTypes) {
        this.typeMethods = methods == null ? Collections.emptyMap()
                : Collections.unmodifiableMap(methods);
        this.typeMemberNames = memberNames == null ? Collections.emptyMap()
                : Collections.unmodifiableMap(memberNames);
        this.typeReturnTypes = returnTypes == null ? Collections.emptyMap()
                : Collections.unmodifiableMap(returnTypes);
    }

    /**
     * 合并反射元数据：调用方已注入的条目优先保留，新条目补齐其在册信息。
     * 用于共享同一 NativeRegistry 的源码解释器与字节码 VM 协同暴露完整类清单。
     */
    public void mergeReflectMetadata(Map<String, List<String>> methods,
                                     Map<String, List<String>> memberNames) {
        mergeReflectMetadata(methods, memberNames, Collections.emptyMap());
    }

    public void mergeReflectMetadata(Map<String, List<String>> methods,
                                     Map<String, List<String>> memberNames,
                                     Map<String, String> returnTypes) {
        Map<String, List<String>> mergedMethods = new LinkedHashMap<>(typeMethods);
        if (methods != null) mergedMethods.putAll(methods);
        Map<String, List<String>> mergedMembers = new LinkedHashMap<>(typeMemberNames);
        if (memberNames != null) mergedMembers.putAll(memberNames);
        Map<String, String> mergedReturns = new LinkedHashMap<>(typeReturnTypes);
        if (returnTypes != null) mergedReturns.putAll(returnTypes);
        this.typeMethods = Collections.unmodifiableMap(mergedMethods);
        this.typeMemberNames = Collections.unmodifiableMap(mergedMembers);
        this.typeReturnTypes = Collections.unmodifiableMap(mergedReturns);
    }

    public void setReflector(Reflector reflector) { this.reflector = reflector; }

    public Reflector reflector() { return reflector; }

    /** 仅在当前未装配反射回调时补默认实现，避免覆盖宿主已注入的源码反射通道。 */
    public void setReflectorIfAbsent(Reflector reflector) {
        if (this.reflector == null) this.reflector = reflector;
    }

    /** 从源码 AST 与无源码类库签名汇总实例字段声明（static 字段不参与对象序列化）。 */
    public static Map<String, Map<String, ZType>> typeFieldsOf(List<z.lang.ast.Ast.ClassDecl> classes) {
        Map<String, Map<String, ZType>> result = new java.util.LinkedHashMap<>();
        if (classes == null) return result;
        for (z.lang.ast.Ast.ClassDecl cls : classes) {
            Map<String, ZType> fields = new java.util.LinkedHashMap<>();
            for (z.lang.ast.Ast.FieldDecl f : cls.fields) {
                if (!f.isStatic) fields.put(f.name, f.type.erase());
            }
            result.put(cls.qualifiedName(), fields);
        }
        return result;
    }
}
