package z.engine;

import z.lang.ast.Ast;
import z.runtime.ExecutionGate;
import z.runtime.Interpreter;
import z.runtime.LibraryBridge;
import z.runtime.NativeRegistry;
import z.runtime.ObjectHeap;
import z.runtime.ObjectTable;
import z.runtime.StaticStore;
import z.runtime.ThreadLauncher;
import z.runtime.Values;
import z.runtime.ZThrowSignal;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * Z 线程组：每个 Z 线程拥有独立的 Interpreter 调用帧，共享统一对象表、静态字段、
 * 对象监视器与宿主执行门；异常在子线程内被捕获并输出到宿主输出流。
 */
final class ZThreads implements ThreadLauncher {
    private final AtomicLong nextId = new AtomicLong(1);
    private final Map<Long, Thread> threads = new ConcurrentHashMap<>();
    private final Ast.Program program;
    private final Consumer<String> out;
    private final ObjectHeap heap;
    private final ToIntFunction<String> instanceCount;
    private final Supplier<ObjectTable> storeSupplier;
    private final NativeRegistry natives;
    private final Supplier<LibraryBridge> bridgeSupplier;
    private final StaticStore staticStore;
    private final ExecutionGate gate;

    ZThreads(Ast.Program program, Consumer<String> out, ObjectHeap heap,
             ToIntFunction<String> instanceCount, Supplier<ObjectTable> storeSupplier,
             Supplier<LibraryBridge> bridgeSupplier, StaticStore staticStore,
             ExecutionGate gate, NativeRegistry base) {
        this.natives = NativeRegistry.withThreads(this, base);
        this.program = program;
        this.out = out;
        this.heap = heap;
        this.instanceCount = instanceCount;
        this.storeSupplier = storeSupplier;
        this.bridgeSupplier = bridgeSupplier;
        this.staticStore = staticStore;
        this.gate = gate;
    }

    NativeRegistry natives() { return natives; }

    @Override
    public long start(String target) {
        long id = nextId.getAndIncrement();
        Thread thread = new Thread(() -> gate.read(() -> {
            Interpreter child = new Interpreter(program, out, heap, instanceCount,
                    storeSupplier, natives, bridgeSupplier.get(), staticStore);
            try {
                child.callTarget(target);
            } catch (ZThrowSignal sig) {
                if (out != null) out.accept("z-thread-" + id + " 未捕获异常: " + Values.print(sig.payload));
            } catch (RuntimeException e) {
                if (out != null) out.accept("z-thread-" + id + " 执行失败: " + e.getMessage());
            } finally {
                if (heap != null) heap.removeRootSource(child.rootSource());
            }
            return null;
        }), "z-thread-" + id);
        threads.put(id, thread);
        thread.start();
        return id;
    }

    @Override
    public void join(long threadId) {
        Thread thread = threads.get(threadId);
        if (thread == null) throw new IllegalStateException("未知 Z 线程: " + threadId);
        try {
            thread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待 Z 线程被中断: " + threadId, e);
        }
    }

    @Override
    public boolean isAlive(long threadId) {
        Thread thread = threads.get(threadId);
        return thread != null && thread.isAlive();
    }

    @Override
    public int activeCount() {
        int n = 0;
        for (Thread thread : threads.values()) if (thread.isAlive()) n++;
        return n;
    }
}
