package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.ZbcLibrary;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;
import z.runtime.StaticStore;
import z.vm.Vm;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** N3/N4：并发包、ZIP、随机访问文件与时区日期时间的双模式一致性。 */
class ConcurrentAndExtrasTest {

    private static final String SOURCE =
            "import std.concurrent.AtomicLong;\n" +
            "import std.concurrent.ConcurrentHashMap;\n" +
            "import std.concurrent.CountDownLatch;\n" +
            "import std.concurrent.ExecutorService;\n" +
            "import std.concurrent.Future;\n" +
            "import std.concurrent.ReentrantLock;\n" +
            "import std.concurrent.Semaphore;\n" +
            "import std.concurrent.ThreadLocal;\n" +
            "import std.codec.Zip;\n" +
            "import std.time.LocalDateTime;\n" +
            "import std.time.ZoneId;\n" +
            "import std.time.ZonedDateTime;\n" +
            "public class AddTask implements std.concurrent.Callable {\n" +
            "  public Object call() { return 42; }\n" +
            "}\n" +
            "public static void main() {\n" +
            "  AtomicLong n = new AtomicLong(10L);\n" +
            "  print(n.addAndGet(5L));\n" +
            "  ReentrantLock lock = new ReentrantLock();\n" +
            "  lock.lock(); lock.lock();\n" +
            "  print(lock.getHoldCount());\n" +
            "  lock.unlock(); lock.unlock();\n" +
            "  print(lock.isLocked());\n" +
            "  Semaphore sem = new Semaphore(1);\n" +
            "  print(sem.tryAcquire());\n" +
            "  print(sem.tryAcquire());\n" +
            "  sem.release();\n" +
            "  CountDownLatch latch = new CountDownLatch(2);\n" +
            "  latch.countDown(); latch.countDown();\n" +
            "  print(latch.await(1000L));\n" +
            "  ConcurrentHashMap map = new ConcurrentHashMap();\n" +
            "  map.put(\"k\", 7);\n" +
            "  print(map.get(\"k\"));\n" +
            "  ThreadLocal local = new ThreadLocal();\n" +
            "  local.set(\"v\");\n" +
            "  print(local.get());\n" +
            "  Future f = ExecutorService.newFixedThreadPool(2).submit(new AddTask());\n" +
            "  print(f.get());\n" +
            "  print(Zip.decompressText(Zip.compressText(\"zip-ok\")));\n" +
            "  LocalDateTime localTime = LocalDateTime.of(2026, 12, 23, 20, 0, 0);\n" +
            "  ZonedDateTime sh = ZonedDateTime.of(localTime, ZoneId.shanghai());\n" +
            "  print(sh.withZoneSameInstant(ZoneId.utc()).toLocalDateTime().getHour());\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList(
            "15", "2", "false", "true", "false", "true", "7", "v", "42", "zip-ok", "12");

    @Test
    void concurrentAndExtrasAreConsistentAcrossModes() throws Exception {
        ZbcLibrary lib = ZbcLibrary.loadPath(Paths.get("build/stdlib/lib"));
        NativeRegistry natives = NativeRegistry.standard();
        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(interpreted::add);
        engine.loadLibrary(lib);
        engine.loadSource(SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, interpreted);

        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program, lib.signatures(), natives);
        Bytecode.ProgramCode restored = Bytecode.read(Bytecode.write(
                Compiler.compile(program, natives, lib.signatures())));
        List<String> compiled = new ArrayList<>();
        new Vm(restored, compiled::add, null, null, natives, lib.classes(), new StaticStore())
                .runMain(Collections.emptyList());
        assertEquals(interpreted, compiled);
    }
}
