package z.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 类静态字段存储与类初始化状态。
 *
 * <p>解释器、虚拟机与已编译类库共享同一实例，确保静态字段在两种执行模式下
 * 语义一致；其中的对象引用同时作为 GC 根，避免被误回收。</p>
 */
public final class StaticStore {
    private static final Object NULL_VALUE = new Object();

    private final Map<String, Map<String, Object>> fields = new ConcurrentHashMap<>();
    private final Set<String> initialized = ConcurrentHashMap.newKeySet();
    private final Map<String, Object> initLocks = new ConcurrentHashMap<>();

    /** 按类返回初始化互斥量：多线程首次访问同一类时必须等待 <clinit> 完成。 */
    public Object initLock(String owner) {
        return initLocks.computeIfAbsent(owner, k -> new Object());
    }

    public boolean isInitialized(String owner) {
        return owner != null && initialized.contains(owner);
    }

    public void markInitialized(String owner) {
        if (owner != null) initialized.add(owner);
    }

    /** 原子标记已初始化；返回 true 表示本次调用负责执行初始化。 */
    public boolean markIfNeeded(String owner) {
        return owner != null && initialized.add(owner);
    }

    /** 首次初始化类时放入零值或初始值；已存在的字段不会被覆盖。 */
    public void define(String owner, String name, Object value) {
        fields.computeIfAbsent(owner, k -> new ConcurrentHashMap<>())
                .putIfAbsent(name, value == null ? NULL_VALUE : value);
    }

    public Object get(String owner, String name) {
        Map<String, Object> map = fields.get(owner);
        if (map == null || !map.containsKey(name)) {
            throw new IllegalStateException("未初始化静态字段: " + owner + "." + name);
        }
        Object value = map.get(name);
        return value == NULL_VALUE ? null : value;
    }

    public void put(String owner, String name, Object value) {
        Map<String, Object> map = fields.get(owner);
        if (map == null || !map.containsKey(name)) {
            throw new IllegalStateException("未定义静态字段: " + owner + "." + name);
        }
        map.put(name, value == null ? NULL_VALUE : value);
    }

    /** 静态字段中的所有对象引用，供 GC 根集遍历。 */
    public List<Object> allValues() {
        List<Object> all = new ArrayList<>();
        for (Map<String, Object> map : fields.values()) {
            for (Object value : map.values()) {
                if (value != NULL_VALUE && (value instanceof ZObject || value instanceof ZArray)) all.add(value);
            }
        }
        return Collections.unmodifiableList(all);
    }

    public void clear() {
        fields.clear();
        initialized.clear();
    }
}
