package z.runtime;

import java.util.List;

/**
 * 统一对象表契约：oid 分配、对象存取与 GC 根由同一张表提供。
 *
 * <p>{@code z.db.data.store.ObjectStore} 实现本接口；{@code ObjectHeap} 只依赖本接口，
 * 因此运行时堆不再维护平行的对象身份体系，也不依赖数据库包。</p>
 */
public interface ObjectTable {
    long allocateOid();

    void put(ZObject object);

    ZObject get(long oid);

    List<ZObject> all();

    ZObject remove(long oid);

    /** 永不回收的额外根（例如字符串驻留池）。 */
    default Iterable<Object> roots() {
        return java.util.Collections.emptyList();
    }

    /** 按内容驻留字符串；未实现驻留的表返回 null，由调用方退化分配。 */
    default ZString intern(String value) {
        return null;
    }
}
