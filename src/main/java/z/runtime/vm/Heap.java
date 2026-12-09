package z.runtime.vm;

import z.runtime.gc.MarkSweepGC;

import java.util.ArrayList;
import java.util.List;

/** 对象堆：ZObject 列表 + 空闲槽复用；分配触发 stop-the-world GC。 */
public final class Heap {
    /** v1 为演示目的按分配次数触发；正式实现应按空闲块不足触发。 */
    private static final int GC_INTERVAL = 128;

    private final List<ZObject> objects = new ArrayList<>();
    private final List<Integer> freeList = new ArrayList<>();
    private MarkSweepGC gc;
    private int sinceGC = 0;
    private int gcCount = 0;

    public void setGC(MarkSweepGC gc) {
        this.gc = gc;
    }

    public ZObject alloc(ZClass cls) {
        if (gc != null && freeList.isEmpty() && ++sinceGC >= GC_INTERVAL) {
            gc.collect();
            sinceGC = 0;
            gcCount++;
        }
        ZObject obj = new ZObject(cls);
        if (freeList.isEmpty()) {
            objects.add(obj);
        } else {
            objects.set(freeList.remove(freeList.size() - 1), obj);
        }
        return obj;
    }

    /** 标记-清除的清除阶段：未标记对象置空并把槽位放回 free list。 */
    public void reclaimUnmarked() {
        for (int i = 0; i < objects.size(); i++) {
            ZObject obj = objects.get(i);
            if (obj == null) continue;
            if (!obj.marked) {
                objects.set(i, null);
                freeList.add(i);
            } else {
                obj.marked = false;
            }
        }
    }

    public List<ZObject> objects() { return objects; }
    public int gcCount() { return gcCount; }
    public int freeSlotCount() { return freeList.size(); }

    public int liveCount() {
        int n = 0;
        for (ZObject obj : objects) if (obj != null) n++;
        return n;
    }
}
