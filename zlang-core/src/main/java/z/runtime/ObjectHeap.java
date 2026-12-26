package z.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.function.Supplier;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Z2 对象堆：以统一对象表 {@link ObjectTable} 为唯一对象存储，并在此之上执行标记-清除 GC。
 *
 * <p>根集 = 解释器活跃调用帧中的对象引用 + 对象表自带的常驻根（如字符串驻留池）。
 * 未标记对象会从对象表与本堆索引中一并移除，避免"堆已回收、数据库仍强引用"的分裂。</p>
 */
public final class ObjectHeap {
    private static final int GC_INTERVAL = 128;

    private final Supplier<ObjectTable> tableSupplier;
    private final List<ZObject> objects = new ArrayList<>();
    private final List<Integer> freeList = new ArrayList<>();
    private final AtomicLong fallbackOid = new AtomicLong(1);
    private final AtomicInteger sinceGC = new AtomicInteger(0);
    private final AtomicInteger gcCount = new AtomicInteger(0);

    /** 由各解释器实例提供当前 GC 根（活跃 Env 中的所有对象引用），支持多线程各自注册。 */
    private final List<Iterable<Object>> rootSources = new CopyOnWriteArrayList<>();

    public ObjectHeap() {
        this(null);
    }

    /** 注入统一对象表供给器（每次取当前生效表，兼容事务提交后的表替换）。 */
    public ObjectHeap(Supplier<ObjectTable> tableSupplier) {
        this.tableSupplier = tableSupplier;
    }

    public void setRootSource(Iterable<Object> source) {
        rootSources.clear();
        addRootSource(source);
    }

    public void addRootSource(Iterable<Object> source) {
        if (source != null) rootSources.add(source);
    }

    public void removeRootSource(Iterable<Object> source) {
        if (source != null) rootSources.remove(source);
    }

    public ObjectTable table() {
        return tableSupplier == null ? null : tableSupplier.get();
    }

    /** 分配对象；必要时触发 GC。分配出的对象立即进入统一对象表。 */
    public ZObject alloc(String className) {
        return alloc(className, Collections.emptyList());
    }

    /** 分配对象并写入其接口/父类型列表。 */
    public synchronized ZObject alloc(String className, List<String> interfaces) {
        maybeCollect();
        ObjectTable t = table();
        ZObject obj = t == null
                ? new ZObject(fallbackOid.getAndIncrement(), className, interfaces)
                : new ZObject(t.allocateOid(), className, interfaces);
        if (freeList.isEmpty()) {
            objects.add(obj);
        } else {
            objects.set(freeList.remove(freeList.size() - 1), obj);
        }
        if (t != null) t.put(obj);
        return obj;
    }

    /** 登记非本堆分配的对象（如 Vm 字节码路径创建的对象），使其参与同一标记-清除 GC。 */
    public synchronized void adopt(ZObject obj) {
        if (obj == null) return;
        for (ZObject existing : objects) if (existing == obj) return;
        if (freeList.isEmpty()) {
            objects.add(obj);
        } else {
            objects.set(freeList.remove(freeList.size() - 1), obj);
        }
    }

    private void maybeCollect() {
        if (sinceGC.incrementAndGet() >= GC_INTERVAL) {
            collect();
            sinceGC.set(0);
            gcCount.incrementAndGet();
        }
    }

    public synchronized void collect() {
        for (ZObject o : objects) if (o != null) o.marked = false;
        for (Iterable<Object> source : rootSources) {
            for (Object root : source) mark(root);
        }
        ObjectTable t = table();
        if (t != null) for (Object root : t.roots()) mark(root);
        reclaimUnmarked();
    }

    private void mark(Object value) {
        if (value instanceof ZArray) {
            for (Object item : ((ZArray) value).references()) mark(item);
            return;
        }
        if (!(value instanceof ZObject)) return;
        ZObject obj = (ZObject) value;
        if (obj.marked) return;
        obj.marked = true;
        List<Object> refs;
        synchronized (obj.fields) {
            refs = new ArrayList<>(obj.fields.values());
        }
        for (Object field : refs) mark(field);
    }

    private void reclaimUnmarked() {
        ObjectTable t = table();
        for (int i = 0; i < objects.size(); i++) {
            ZObject obj = objects.get(i);
            if (obj == null) continue;
            if (!obj.marked) {
                if (t != null && t.get(obj.oid) == obj) t.remove(obj.oid);
                objects.set(i, null);
                freeList.add(i);
            } else {
                obj.marked = false;
            }
        }
    }

    public int gcCount() { return gcCount.get(); }

    public synchronized int liveCount() {
        int n = 0;
        for (ZObject o : objects) if (o != null) n++;
        return n;
    }

    /** 返回快照，避免调用方并发遍历与分配/回收互相干扰。 */
    public synchronized List<ZObject> objects() { return new ArrayList<>(objects); }
}
