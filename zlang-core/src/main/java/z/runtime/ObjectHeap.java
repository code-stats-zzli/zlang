package z.runtime;

import java.util.ArrayList;
import java.util.List;

/**
 * Z2 对象堆：跟踪所有由解释器分配的对象，并按分配次数触发标记-清除 GC。
 *
 * <p>根集由解释器在调用帧中注册（活跃局部变量与求值栈）。GC 采用保守策略：
 * 只要对象能从任一根经字段图到达即存活。未标记对象被回收，槽位置空。</p>
 */
public final class ObjectHeap {
    private static final int GC_INTERVAL = 128;

    private final List<ZObject> objects = new ArrayList<>();
    private final List<Integer> freeList = new ArrayList<>();
    private int sinceGC = 0;
    private int gcCount = 0;

    /** 由解释器提供当前 GC 根（活跃 Env 中的所有对象引用）。 */
    private Iterable<Object> rootSource = java.util.Collections.emptyList();

    public void setRootSource(Iterable<Object> source) {
        this.rootSource = source == null ? java.util.Collections.emptyList() : source;
    }

    /** 分配对象；必要时触发 GC。 */
    public ZObject alloc(String className) {
        maybeCollect();
        ZObject obj = new ZObject(className);
        if (freeList.isEmpty()) {
            objects.add(obj);
        } else {
            objects.set(freeList.remove(freeList.size() - 1), obj);
        }
        return obj;
    }

    /** 以指定 oid 登记（持久化恢复用），不触发 GC。 */
    public ZObject register(long oid, String className) {
        ZObject obj = new ZObject(oid, className);
        objects.add(obj);
        return obj;
    }

    private void maybeCollect() {
        if (++sinceGC >= GC_INTERVAL) {
            collect();
            sinceGC = 0;
            gcCount++;
        }
    }

    public void collect() {
        for (ZObject o : objects) if (o != null) o.marked = false;
        for (Object root : rootSource) mark(root);
        reclaimUnmarked();
    }

    private void mark(Object value) {
        if (!(value instanceof ZObject)) return;
        ZObject obj = (ZObject) value;
        if (obj.marked) return;
        obj.marked = true;
        for (Object field : obj.fields.values()) mark(field);
    }

    private void reclaimUnmarked() {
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

    public int gcCount() { return gcCount; }
    public int liveCount() {
        int n = 0;
        for (ZObject o : objects) if (o != null) n++;
        return n;
    }
    public List<ZObject> objects() { return objects; }
}
