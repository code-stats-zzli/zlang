package z.runtime;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Z2 运行时对象。
 *
 * <p>oid 由统一对象表 {@link ObjectTable}（即 ObjectStore）分配，对象本身不持有
 * 任何全局静态计数器，从而保证运行时堆与 SQL 数据平面共享同一套稳定身份。</p>
 */
public class ZObject {
    public final long oid;
    public final String className;
    public final Map<String, Object> fields = new LinkedHashMap<>();
    /** 标记-清除 GC 的标记位，由 ObjectHeap 管理。 */
    public boolean marked;

    public ZObject(long oid, String className) {
        this.oid = oid;
        this.className = className;
    }

    @Override
    public String toString() {
        return className + "@" + oid;
    }
}
