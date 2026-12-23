package z.runtime;

import z.lang.ZType;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Z 语言数组值：由 ZType.ARRAY 描述的定长引用值，不占 ObjectStore 的 oid。
 *
 * <p>数组元素可以是八基本类型、ZObject 或嵌套 ZArray；作为 GC 根的一部分，
 * 其中持有的对象引用由 ObjectHeap 递归标记。</p>
 */
public final class ZArray implements Serializable {
    public final ZType elementType;
    public final Object[] data;
    /** 语言级 synchronized 使用的可重入数组监视器。 */
    public final transient ReentrantLock monitor = new ReentrantLock(true);

    public ZArray(ZType elementType, int size) {
        if (elementType == null || size < 0) throw new IllegalArgumentException("非法数组分配");
        this.elementType = elementType.erase();
        this.data = new Object[size];
        for (int i = 0; i < size; i++) this.data[i] = this.elementType.zeroValue();
    }

    public ZArray(ZType elementType, List<Object> initial) {
        this(elementType, initial == null ? 0 : initial.size());
        if (initial != null) {
            for (int i = 0; i < initial.size(); i++) set(i, initial.get(i));
        }
    }

    public int length() { return data.length; }

    public Object get(int index) {
        if (index < 0 || index >= data.length) throw new IndexOutOfBoundsException("数组下标越界: " + index);
        return data[index];
    }

    public void set(int index, Object value) {
        if (index < 0 || index >= data.length) throw new IndexOutOfBoundsException("数组下标越界: " + index);
        Object item = elementType.kind == ZType.Kind.REF || elementType.kind == ZType.Kind.ARRAY
                ? value : Values.unbox(value);
        data[index] = Values.convert(item, elementType);
    }

    /** GC 遍历用的元素引用视图。 */
    public List<Object> references() {
        List<Object> refs = new ArrayList<>();
        for (Object item : data) if (item instanceof ZObject || item instanceof ZArray) refs.add(item);
        return refs;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < data.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(Values.print(data[i]));
        }
        return sb.append(']').toString();
    }
}
