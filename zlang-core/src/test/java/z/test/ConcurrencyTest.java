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
import z.runtime.ExecutionGate;
import z.runtime.Interpreter;
import z.runtime.NativeRegistry;
import z.runtime.ObjectTable;
import z.runtime.ZObject;
import z.vm.Vm;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 多线程与并发：synchronized 双模式、宿主安全点、线程安全对象表与 std.concurrent 端到端。 */
class ConcurrencyTest {

    private static final String SYNC_SOURCE =
            "public class Box {\n" +
            "  private int value;\n" +
            "  public void add(int n) { synchronized (this) { this.value = this.value + n; } }\n" +
            "  public int get() { synchronized (this) { return this.value; } }\n" +
            "  public void nested() {\n" +
            "    synchronized (this) {\n" +
            "      synchronized (this) { this.value = this.value + 10; }\n" +
            "    }\n" +
            "  }\n" +
            "  public void fail() {\n" +
            "    synchronized (this) {\n" +
            "      this.value = this.value + 1;\n" +
            "      throw new IllegalStateException(\"boom\");\n" +
            "    }\n" +
            "  }\n" +
            "  public int loopBreak() {\n" +
            "    int sum = 0;\n" +
            "    synchronized (this) {\n" +
            "      for (int i = 0; i < 5; i++) {\n" +
            "        if (i == 3) break;\n" +
            "        sum = sum + i;\n" +
            "      }\n" +
            "    }\n" +
            "    return sum;\n" +
            "  }\n" +
            "  public int earlyReturn() { synchronized (this) { return 99; } }\n" +
            "}\n" +
            "public static void main() {\n" +
            "  Box b = new Box();\n" +
            "  b.add(2);\n" +
            "  b.nested();\n" +
            "  print(b.get());\n" +
            "  try { b.fail(); } catch (IllegalStateException e) { print(b.get()); }\n" +
            "  print(b.loopBreak());\n" +
            "  print(b.earlyReturn());\n" +
            "  b.add(1);\n" +
            "  print(b.get());\n" +
            "}\n";

    private static final List<String> SYNC_EXPECTED = Arrays.asList("12", "13", "3", "99", "14");

    @Test
    void synchronizedDualModeReentrantAndExceptionSafe() throws java.io.IOException {
        ZbcLibrary libs = buildStdlib();
        Ast.Program program = Parser.parse(SYNC_SOURCE);
        NativeRegistry natives = NativeRegistry.standard();
        Sema.check(program, libs.signatures(), natives);
        Bytecode.ProgramCode restored = Bytecode.read(
                Bytecode.write(Compiler.compile(program, natives, libs.signatures())));

        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> {
            List<String> interpreted = new ArrayList<>();
            ZEngine engine = ZEngine.withOutput(interpreted::add);
            engine.loadLibrary(libs);
            engine.loadSource(SYNC_SOURCE);
            engine.runMain();
            assertEquals(SYNC_EXPECTED, interpreted, "源码直跑输出不符");

            List<String> compiled = new ArrayList<>();
            new Vm(restored, compiled::add, null, null, natives, libs.classes(), new z.runtime.StaticStore())
                    .runMain(Collections.emptyList());
            assertEquals(SYNC_EXPECTED, compiled, "编译执行输出不符");
        });
    }

    @Test
    void synchronizedOnArrayWorksInBothModes() {
        String source = "public static void main() {\n" +
                "  int[] data = new int[2];\n" +
                "  synchronized (data) { data[0] = 7; print(data[0]); }\n" +
                "  synchronized (data) { print(data[0] + 1); }\n" +
                "}\n";
        Ast.Program program = Parser.parse(source);
        Sema.check(program);
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(Compiler.compile(program)));

        List<String> interpreted = new ArrayList<>();
        new Interpreter(program, interpreted::add).runMain(Collections.emptyList());
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add).runMain(Collections.emptyList());
        assertEquals(Arrays.asList("7", "8"), interpreted);
        assertEquals(interpreted, compiled);
    }

    @Test
    void semaRejectsPrimitiveLock() {
        String source = "public static void main() { synchronized (1) { print(1); } }\n";
        Ast.Program program = Parser.parse(source);
        assertThrows(IllegalArgumentException.class, () -> Sema.check(program));
    }

    @Test
    void executionGateAllowsConcurrentReadersAndExclusiveSafepoint() throws Exception {
        ExecutionGate gate = new ExecutionGate();
        int readers = 4;
        CountDownLatch entered = new CountDownLatch(readers);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(readers + 1);
        List<Future<Boolean>> futures = new ArrayList<>();
        for (int i = 0; i < readers; i++) {
            futures.add(pool.submit(() -> gate.read(() -> {
                entered.countDown();
                try {
                    release.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
                return true;
            })));
        }
        assertTrue(entered.await(3, TimeUnit.SECONDS), "读锁应允许并发进入");
        assertFalse(gate.isWriteLocked());
        Future<Boolean> safepoint = pool.submit(() -> {
            gate.atSafepoint(() -> {});
            return true;
        });
        Thread.sleep(50);
        assertFalse(safepoint.isDone(), "安全点应等待读锁释放");
        release.countDown();
        for (Future<Boolean> f : futures) assertTrue(f.get(3, TimeUnit.SECONDS));
        assertTrue(safepoint.get(3, TimeUnit.SECONDS));
        pool.shutdownNow();
    }

    @Test
    void objectStoreAllocatesUniqueOidsConcurrently() throws Exception {
        ObjectTable table = new ObjectStore();
        int threads = 8;
        int perThread = 500;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<Set<Long>>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            futures.add(pool.submit(() -> {
                Set<Long> ids = new HashSet<>();
                for (int i = 0; i < perThread; i++) {
                    ZObject obj = new ZObject(table.allocateOid(), "Item");
                    table.put(obj);
                    ids.add(obj.oid);
                }
                return ids;
            }));
        }
        Set<Long> all = new HashSet<>();
        for (Future<Set<Long>> f : futures) all.addAll(f.get(5, TimeUnit.SECONDS));
        assertEquals(threads * perThread, all.size());
        assertEquals(threads * perThread, table.all().size());
        pool.shutdownNow();
    }

    private static ZbcLibrary buildStdlib() throws IOException {
        List<Path> sources;
        try (Stream<Path> paths = Files.walk(Paths.get("stdlib"))) {
            sources = paths.filter(Files::isRegularFile)
                    .filter(p -> !p.toString().replace('\\', '/').contains("/tests/"))
                    .filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted().collect(Collectors.toList());
        }
        java.util.Map<String, Bytecode.ClassCode> classes = new java.util.LinkedHashMap<>();
        java.util.Map<String, Ast.ClassDecl> signatures = new java.util.LinkedHashMap<>();
        NativeRegistry natives = NativeRegistry.standard();
        // 标准库类间存在前向引用，先收集签名再完整编译。
        for (int pass = 0; pass < 4; pass++) {
            for (Path source : sources) {
                try {
                    String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
                    java.util.List<Ast.ClassDecl> own = z.lang.Parser.parse(text).classes;
                    java.util.List<Ast.ClassDecl> visible = signatures.values().stream()
                            .filter(c -> own.stream().noneMatch(o -> o.qualifiedName().equals(c.qualifiedName())))
                            .collect(Collectors.toList());
                    byte[] bytes = Compiler.compileClassSource(text, visible, natives);
                    Bytecode.ClassCode cls = Zbc3.readClass(bytes);
                    classes.put(cls.name, cls);
                    signatures.put(cls.name, Zbc3.signature(cls));
                } catch (IllegalArgumentException e) {
                    if (pass == 1) throw e;
                }
            }
        }
        return ZbcLibrary.of(classes);
    }

    private static final String THREADS_SOURCE =
            "import std.concurrent.AtomicInt;\n" +
            "import std.concurrent.Mutex;\n" +
            "import std.concurrent.Thread;\n" +
            "public class Shared {\n" +
            "  public static AtomicInt counter = new AtomicInt(0);\n" +
            "  public static Mutex gate = new Mutex();\n" +
            "}\n" +
            "public static void worker() {\n" +
            "  for (int i = 0; i < 200; i++) {\n" +
            "    Shared.counter.incrementAndGet();\n" +
            "  }\n" +
            "}\n" +
            "public static void probe() {\n" +
            "  print(Shared.gate.tryLock());\n" +
            "}\n" +
            "public static void main() {\n" +
            "  int n = 4;\n" +
            "  Thread[] ts = new Thread[n];\n" +
            "  for (int i = 0; i < n; i++) {\n" +
            "    ts[i] = new Thread(\"worker\");\n" +
            "    ts[i].start();\n" +
            "  }\n" +
            "  for (int i = 0; i < n; i++) ts[i].join();\n" +
            "  print(Shared.counter.get());\n" +
            "  Shared.gate.lock();\n" +
            "  print(Shared.gate.tryLock());\n" +
            "  Thread p = new Thread(\"probe\");\n" +
            "  p.start();\n" +
            "  p.join();\n" +
            "  Shared.gate.unlock();\n" +
            "  Shared.gate.unlock();\n" +
            "  print(Thread.activeCount());\n" +
            "}\n";

    @Test
    void stdlibThreadsShareAtomicIntAndMutex(@TempDir Path temp) throws IOException {
        ZbcLibrary library = buildStdlib();
        Path libDir = temp.resolve("lib");
        for (java.util.Map.Entry<String, Bytecode.ClassCode> e : library.classes().entrySet()) {
            Path target = libDir.resolve(e.getKey().replace('.', '/') + ".zbc");
            Files.createDirectories(target.getParent());
            Files.write(target, Zbc3.writeClass(e.getValue()));
        }
        List<String> output = new ArrayList<>();
        ObjectTable table = new ObjectStore();
        ZEngine engine = ZEngine.withStore(output::add, () -> table);
        engine.loadLibrary(libDir);
        engine.loadSource(THREADS_SOURCE);
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), engine::runMain);
        assertEquals(Arrays.asList("800", "true", "false", "0"), output);
    }
}
