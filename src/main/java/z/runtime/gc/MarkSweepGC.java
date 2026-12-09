package z.runtime.gc;

import z.runtime.vm.Frame;
import z.runtime.vm.Heap;
import z.runtime.vm.ZClass;
import z.runtime.vm.ZObject;
import z.runtime.vm.ZStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 标记-清除 GC。
 *
 * <p>根集通过 {@link RootProvider} 抽象，字节码 VM 使用栈帧根集，
 * 源码解释器（zengine）可注册自己的帧根集，从而共享同一套堆与对象模型。</p>
 */
public final class MarkSweepGC {
    /** 根集提供者：把所有可达根引用交给 sink。 */
    @FunctionalInterface
    public interface RootProvider {
        void collect(Consumer<Object> sink);
    }

    private final Heap heap;
    private final RootProvider roots;
    private final Map<String, ZClass> classes;

    /** 字节码 VM 构造器：根为所有帧的 locals / 操作数栈 + 静态字段。 */
    public MarkSweepGC(Heap heap, ZStack stack, Map<String, ZClass> classes) {
        this(heap, classes, sink -> {
            for (Frame frame : stack.frames()) {
                for (Object value : frame.locals) sink.accept(value);
                for (int i = 0; i < frame.sp; i++) sink.accept(frame.stack[i]);
            }
        });
    }

    /** 通用构造器：由调用方定义根集（源码解释器、宿主扩展等）。 */
    public MarkSweepGC(Heap heap, Map<String, ZClass> classes, RootProvider roots) {
        this.heap = heap;
        this.classes = classes;
        this.roots = roots;
    }

    public void collect() {
        for (ZObject obj : heap.objects()) {
            if (obj != null) obj.marked = false;
        }

        List<Object> pending = new ArrayList<>();
        roots.collect(pending::add);
        for (Object root : pending) mark(root);
        for (ZClass cls : classes.values()) {
            for (Object value : cls.staticFields) mark(value);
        }

        heap.reclaimUnmarked();
    }

    private void mark(Object value) {
        if (!(value instanceof ZObject)) return;
        ZObject obj = (ZObject) value;
        if (obj.marked) return;
        obj.marked = true;
        for (Object field : obj.fields) {
            mark(field);
        }
    }
}
