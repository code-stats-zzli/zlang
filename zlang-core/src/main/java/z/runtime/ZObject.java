package z.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Z2 运行时对象。
 *
 * <p>oid 由统一对象表 {@link ObjectTable}（即 ObjectStore）分配，对象本身不持有
 * 任何全局静态计数器，从而保证运行时堆与 SQL 数据平面共享同一套稳定身份。</p>
 */
public class ZObject {
    public final long oid;
    public final String className;
    /** 类实现的接口与继承的父类型（含传递闭包），支撑多态、catch 匹配与类型检查。 */
    public final List<String> interfaces;
    public final Map<String, Object> fields = Collections.synchronizedMap(new LinkedHashMap<>());
    /** 标记-清除 GC 的标记位，由 ObjectHeap 管理。 */
    public boolean marked;
    /** 语言级 synchronized 使用的可重入对象监视器。 */
    public final ReentrantLock monitor = new ReentrantLock(true);
    /** 动态代理调用处理器（Z 侧 InvocationHandler 对象）；普通对象为 null。 */
    public Object proxyHandler;

    public ZObject(long oid, String className) {
        this(oid, className, Collections.emptyList());
    }

    public ZObject(long oid, String className, List<String> interfaces) {
        this.oid = oid;
        this.className = className;
        this.interfaces = interfaces == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(interfaces));
    }

    /** 是否为某类型（含接口/父类）的实例；同时接受全限定名与短名。 */
    public boolean isInstanceOf(String typeName) {
        if (typeName == null) return false;
        if (equalsName(className, typeName)) return true;
        for (String parent : interfaces) if (equalsName(parent, typeName)) return true;
        return false;
    }

    private static boolean equalsName(String full, String query) {
        if (full == null) return false;
        if (full.equals(query)) return true;
        int dot = full.lastIndexOf('.');
        return dot >= 0 && full.substring(dot + 1).equals(query);
    }

    @Override
    public String toString() {
        return className + "@" + oid;
    }
}
