package z.runtime;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Z2 运行时对象。
 *
 * <p>oid 在 v1 中自增生成；持久化层恢复快照时需要显式指定 oid 并推进计数器，
 * 因此这里同时保留自动生成构造器与带 oid 的构造器，并暴露 setNextOid 供恢复使用。</p>
 */
public final class ZObject {
    private static long NEXT_OID = 1;

    public final long oid;
    public final String className;
    public final Map<String, Object> fields = new LinkedHashMap<>();
    /** 标记-清除 GC 的标记位，由 ObjectHeap 管理。 */
    public boolean marked;

    public ZObject(String className) {
        this(NEXT_OID++, className);
    }

    public ZObject(long oid, String className) {
        this.oid = oid;
        this.className = className;
    }

    public static long nextOid() {
        return NEXT_OID;
    }

    public static void resetOid() {
        NEXT_OID = 1;
    }

    public static void setNextOid(long next) {
        NEXT_OID = Math.max(1, next);
    }

    @Override
    public String toString() {
        return className + "@" + oid;
    }
}