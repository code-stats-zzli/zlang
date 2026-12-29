package z.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.Zbc3;
import z.compiler.ZbcLibrary;
import z.db.data.store.ObjectStore;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;
import z.runtime.ObjectTable;
import z.vm.Vm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** stdlib/ 标准类库：ZBC3 编译、无源码符号表、双模式一致与统一 OID 测试。 */
class StdlibLibraryTest {

    private static final String APP_SOURCE = "import std.util.Counter;\n"
            + "import std.util.ArrayUtil;\n"
            + "import std.util.IntList;\n"
            + "import std.math.Math;\n"
            + "import std.time.Time;\n"
            + "import std.io.Console;\n"
            + "public static void main() {\n"
            + "    Counter c = Counter.of(4);\n"
            + "    c.inc();\n"
            + "    print(c.get());\n"
            + "    int[] xs = new int[3];\n"
            + "    xs[0] = 2; xs[1] = 5; xs[2] = 1;\n"
            + "    print(ArrayUtil.sum(xs));\n"
            + "    print(ArrayUtil.max(xs));\n"
            + "    ArrayUtil.reverse(xs);\n"
            + "    print(xs[0]);\n"
            + "    IntList list = new IntList();\n"
            + "    list.add(7); list.add(8);\n"
            + "    print(list.size());\n"
            + "    print(list.get(1));\n"
            + "    print(Math.clamp(99, 0, 10));\n"
            + "    print(Math.sqrt(9.0));\n"
            + "    if (Time.now() > 0L) print(1);\n"
            + "    Console.writeInt(42);\n"
            + "    print(count(std.util.Counter));\n"
            + "    print(std.lang.Integer.toString(123));\n"
            + "    print(std.lang.Integer.parse(\"456\"));\n"
            + "    std.lang.StringBuilder sb = new std.lang.StringBuilder();\n"
            + "    sb.append(\"a\").appendInt(7);\n"
            + "    print(sb.toString());\n"
            + "    print(std.text.Strings.upper(\"ab\"));\n"
            + "    print(std.text.Strings.trim(\"  x  \"));\n"
            + "    print(std.math.MathExt.floor(2.9));\n"
            + "    print(std.math.MathExt.sign(-3.5));\n"
            + "    std.util.StringList sl = new std.util.StringList();\n"
            + "    sl.add(\"p\"); sl.add(\"q\");\n"
            + "    print(sl.get(1));\n"
            + "    std.util.Pair<String, String> pair = new std.util.Pair<String, String>(\"k\", \"v\");\n"
            + "    print(pair.getSecond());\n"
            + "    print(std.json.Json.field(\"a\", \"1\"));\n"
            + "    print(std.time.Clock.now() > 0L ? 1 : 0);\n"
            + "}\n";

    private static final String EXPECTED =
            "5\n8\n5\n1\n2\n8\n10\n3.0\n1\n42\n1\n123\n456\na7\nAB\nx\n2.0\n-1\nq\nv\n\"a\":1\n1";

    /** 直接编译 stdlib/ 下全部 Z 源码，不依赖 build/ 目录是否预先生成。 */
    static ZbcLibrary buildStdlib() throws IOException {
        Map<String, Bytecode.ClassCode> classes = new LinkedHashMap<>();
        NativeRegistry natives = NativeRegistry.standard();
        try (Stream<Path> paths = Files.walk(Paths.get("stdlib"))) {
            List<Path> sources = paths.filter(Files::isRegularFile)
                    .filter(p -> !p.toString().replace('\\', '/').contains("/tests/"))
                    .filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted().collect(Collectors.toList());
            Map<String, Ast.ClassDecl> signatures = new LinkedHashMap<>();
            // 类间存在前向引用（如 HashSet -> HashMap），先收集签名再完整编译。
            for (int pass = 0; pass < 6; pass++) {
                for (Path source : sources) {
                    try {
                        String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
                        List<Ast.ClassDecl> own = Parser.parse(text).classes;
                        List<Ast.ClassDecl> visible = signatures.values().stream()
                                .filter(c -> own.stream().noneMatch(o -> o.qualifiedName().equals(c.qualifiedName())))
                                .collect(Collectors.toList());
                        byte[] bytes = Compiler.compileClassSource(text, visible, natives);
                        Bytecode.ClassCode cls = Zbc3.readClass(bytes);
                        classes.put(cls.name, cls);
                        signatures.put(cls.name, Zbc3.signature(cls));
                    } catch (IllegalArgumentException e) {
                        if (pass == 5) throw e;
                    }
                }
            }
        }
        return ZbcLibrary.of(classes);
    }

    @Test
    void stdlibContainsAllClassesWithSignatures() throws IOException {
        ZbcLibrary library = buildStdlib();
        assertEquals(216, library.size());
        List<String> expected = Arrays.asList(
                "std.codec.Base64", "std.codec.Charsets", "std.codec.Hex", "std.codec.UrlCodec", "std.codec.Zip",
                "std.concurrent.AtomicInt", "std.concurrent.AtomicLong", "std.concurrent.Callable",
                "std.concurrent.ConcurrentHashMap", "std.concurrent.CountDownLatch",
                "std.concurrent.ExecutorService", "std.concurrent.Future", "std.concurrent.Mutex",
                "std.concurrent.ReentrantLock", "std.concurrent.Semaphore", "std.concurrent.Thread",
                "std.concurrent.ThreadLocal", "std.host.Host",
                "std.reflect.InvocationHandler",
                "std.io.AutoCloseable", "std.io.BufferedReader", "std.io.BufferedWriter",
                "std.io.ByteArrayInputStream", "std.io.ByteArrayOutputStream", "std.io.Console", "std.io.File",
                "std.io.FileInputStream", "std.io.FileOutputStream", "std.io.FileReader", "std.io.Files",
                "std.io.FileWriter", "std.io.InputStream", "std.io.ObjectSerializer", "std.io.OutputStream",
                "std.io.Path", "std.io.PrintStream", "std.io.Process", "std.io.RandomAccessFile", "std.io.Resources", "std.io.Reader", "std.io.StderrStream", "std.io.Stdio",
                "std.io.StdoutStream", "std.io.Writer", "std.json.Json", "std.json.JsonParser",
                "std.json.JsonValue", "std.json.ObjectJson", "std.lang.ArithmeticException",
                "std.lang.ArrayIndexOutOfBoundsException", "std.lang.ArrayStoreException", "std.lang.AssertionError",
                "std.lang.Boolean", "std.lang.Byte", "std.lang.CancellationException", "std.lang.Character",
                "std.lang.ClassCastException", "std.lang.ClassNotFoundException",
                "std.lang.CloneNotSupportedException", "std.lang.ConcurrentModificationException",
                "std.lang.Double", "std.lang.EOFException", "std.lang.Error", "std.lang.Exception",
                "std.lang.ExecutionException", "std.lang.FileNotFoundException", "std.lang.Float",
                "std.lang.IllegalAccessException", "std.lang.IllegalArgumentException",
                "std.lang.IllegalMonitorStateException", "std.lang.IllegalStateException",
                "std.lang.IndexOutOfBoundsException", "std.lang.InstantiationException", "std.lang.Integer",
                "std.lang.InterruptedException", "std.lang.IOException", "std.lang.LinkageError", "std.lang.Long",
                "std.lang.NegativeArraySizeException", "std.lang.NoClassDefFoundError",
                "std.lang.NoSuchElementException", "std.lang.NoSuchFieldException", "std.lang.NoSuchMethodException",
                "std.lang.NullPointerException", "std.lang.NumberFormatException", "std.lang.OutOfMemoryError",
                "std.lang.ReflectiveOperationException", "std.lang.RuntimeException", "std.lang.SecurityException",
                "std.lang.Short", "std.lang.StackOverflowError", "std.lang.StringBuilder",
                "std.lang.StringIndexOutOfBoundsException", "std.lang.System", "std.lang.Throwable",
                "std.lang.TimeoutException", "std.lang.UnsupportedEncodingException",
                "std.lang.UnsupportedOperationException", "std.lang.VirtualMachineError",
                "std.lang.annotation.Documented", "std.lang.annotation.ElementType",
                "std.lang.annotation.Inherited", "std.lang.annotation.Repeatable",
                "std.lang.annotation.Retention", "std.lang.annotation.RetentionPolicy",
                "std.lang.annotation.Target", "std.lang.Runnable", "std.log.Logger",
                "std.math.Math", "std.math.MathExt", "std.net.HttpClient", "std.net.ServerSocket", "std.net.Socket", "std.net.Uri",
                "std.reflect.Annotations", "std.reflect.Class",
                "std.reflect.Field", "std.reflect.Method", "std.regex.Matcher", "std.regex.Pattern", "std.regex.Regex",
                "std.test.Assert", "std.text.Strings", "std.time.Clock", "std.time.ChronoUnit",
                "std.time.DateTimeException", "std.time.DateTimeFormatter", "std.time.DayOfWeek", "std.time.Duration",
                "std.time.Instant", "std.time.LocalDate", "std.time.LocalDateTime", "std.time.LocalTime",
                "std.time.Month", "std.time.MonthDay", "std.time.OffsetDateTime", "std.time.OffsetTime",
                "std.time.Period", "std.time.Time", "std.time.Year", "std.time.YearMonth",
                "std.time.ZoneId", "std.time.ZoneOffset", "std.time.ZonedDateTime",
                "std.util.ArrayDeque", "std.util.ArrayIterator", "std.util.ArrayList",
                "std.util.ArrayListIterator", "std.util.Arrays", "std.util.ArrayUtil", "std.util.Collections",
                "std.util.Comparator", "std.util.Counter", "std.util.Deque", "std.util.HashMap",
                "std.util.HashSet", "std.util.HashSetIterator", "std.util.IntList", "std.util.Iterable",
                "std.util.Iterator", "std.util.LinkedHashMap", "std.util.LinkedList", "std.util.List",
                "std.util.Map", "std.util.Objects", "std.util.Optional", "std.util.Pair", "std.util.Queue",
                "std.util.Set", "std.util.Stream", "std.util.StringList", "std.util.TreeMap", "std.util.TreeSet",
                "std.util.function.BiConsumer", "std.util.function.BiFunction", "std.util.function.BiPredicate",
                "std.util.function.BinaryOperator", "std.util.function.BooleanSupplier", "std.util.function.Consumer",
                "std.util.function.DoubleBinaryOperator", "std.util.function.DoubleConsumer",
                "std.util.function.DoubleFunction", "std.util.function.DoublePredicate", "std.util.function.DoubleSupplier",
                "std.util.function.DoubleToIntFunction", "std.util.function.DoubleToLongFunction",
                "std.util.function.DoubleUnaryOperator", "std.util.function.Function",
                "std.util.function.IntBinaryOperator", "std.util.function.IntConsumer", "std.util.function.IntFunction",
                "std.util.function.IntPredicate", "std.util.function.IntSupplier",
                "std.util.function.IntToDoubleFunction", "std.util.function.IntToLongFunction",
                "std.util.function.IntUnaryOperator", "std.util.function.LongBinaryOperator",
                "std.util.function.LongConsumer", "std.util.function.LongFunction", "std.util.function.LongPredicate",
                "std.util.function.LongSupplier", "std.util.function.LongToDoubleFunction",
                "std.util.function.LongToIntFunction", "std.util.function.LongUnaryOperator",
                "std.util.function.ObjDoubleConsumer", "std.util.function.ObjIntConsumer",
                "std.util.function.ObjLongConsumer", "std.util.function.Predicate", "std.util.function.Supplier",
                "std.util.function.ToDoubleBiFunction", "std.util.function.ToDoubleFunction",
                "std.util.function.ToIntBiFunction", "std.util.function.ToIntFunction",
                "std.util.function.ToLongBiFunction", "std.util.function.ToLongFunction",
                "std.util.function.UnaryOperator");
        assertEquals(library.size(), expected.size(), "期望清单与实际标准类数量不一致");
        for (String name : expected) {
            assertTrue(library.contains(name), "缺少标准类: " + name);
            assertEquals(name, Zbc3.signature(library.classes().get(name)).qualifiedName());
        }
    }

    @Test
    void stdlibParityAcrossInterpretedAndCompiled(@TempDir Path temp) throws IOException {
        ZbcLibrary library = buildStdlib();
        Path libDir = temp.resolve("lib");
        for (Map.Entry<String, Bytecode.ClassCode> entry : library.classes().entrySet()) {
            Path target = libDir.resolve(entry.getKey().replace('.', '/') + ".zbc");
            Files.createDirectories(target.getParent());
            Files.write(target, Zbc3.writeClass(entry.getValue()));
        }

        List<String> interpreted = new ArrayList<>();
        ObjectTable interpretedTable = new ObjectStore();
        ZEngine engine = ZEngine.withStore(interpreted::add, () -> interpretedTable);
        engine.loadLibrary(libDir);
        engine.loadSource(APP_SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, String.join("\n", interpreted), "源码直跑输出不符");

        List<String> compiled = new ArrayList<>();
        ObjectTable table = new ObjectStore();
        NativeRegistry natives = NativeRegistry.standard();
        Ast.Program program = Parser.parse(APP_SOURCE);
        Sema.check(program, library.signatures(), natives);
        Bytecode.ProgramCode code = Compiler.compile(program, natives, library.signatures());
        new Vm(code, compiled::add, null, () -> table, natives, library.classes()).runMain(new ArrayList<>());
        assertEquals(EXPECTED, String.join("\n", compiled), "编译执行输出不符");

        int counters = 0;
        for (z.runtime.ZObject obj : table.all()) {
            if ("std.util.Counter".equals(obj.className)) {
                assertTrue(obj.oid > 0);
                counters++;
            }
        }
        assertEquals(1, counters);
    }

    @Test
    void stdlibSignatureRejectsUnknownMethod() throws IOException {
        ZbcLibrary library = buildStdlib();
        String bad = "import std.util.ArrayUtil;\n"
                + "public static void main() { int[] a = new int[1]; ArrayUtil.noSuchMethod(a); }\n";
        Ast.Program program = Parser.parse(bad);
        assertThrows(IllegalArgumentException.class,
                () -> Sema.check(program, library.signatures(), NativeRegistry.standard()));
    }

    @Test
    void zeroArgExternAndPrintNamespaceAreAccepted() {
        String source = "extern double math.random();\n"
                + "extern void io.print(String text);\n"
                + "public static void main() { io.print(\"ok\"); }\n";
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(out::add);
        engine.loadSource(source);
        engine.runMain();
        assertEquals("ok", String.join("\n", out));
    }
}
