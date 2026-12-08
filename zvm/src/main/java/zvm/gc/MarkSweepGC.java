package zvm.gc;

import zvm.runtime.Frame;
import zvm.runtime.Heap;
import zvm.runtime.ZClass;
import zvm.runtime.ZObject;
import zvm.runtime.ZStack;

import java.util.Map;

/**
 * 标记-清除 GC。
 * 根集：所有帧的 locals / 操作数栈，以及所有类的静态字段。
 */
public final class MarkSweepGC {
    private final Heap heap;
    private final ZStack stack;
    private final Map<String, ZClass> classes;

    public MarkSweepGC(Heap heap, ZStack stack, Map<String, ZClass> classes) {
        this.heap = heap;
        this.stack = stack;
        this.classes = classes;
    }

    public void collect() {
        for (ZObject obj : heap.objects()) {
            if (obj != null) obj.marked = false;
        }

        for (Frame frame : stack.frames()) {
            for (Object value : frame.locals) mark(value);
            for (int i = 0; i < frame.sp; i++) mark(frame.stack[i]);
        }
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
