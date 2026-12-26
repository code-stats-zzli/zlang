package z.runtime;

import java.util.List;

/**
 * 源码解释器与已编译类库之间的调用桥。
 *
 * <p>由宿主层（z.engine）基于虚拟机实现并注入，使 runtime 不依赖 compiler / vm。
 * 两端共享同一 ObjectTable 与 NativeRegistry，从而保证统一 OID 与双模式一致。</p>
 */
public interface LibraryBridge {
    /** 是否为已编译类库中的类。 */
    boolean hasClass(String fullName);

    /** 按当前包与 import 解析已加载类库的类名（用于兼容引导类与标准库同名时消歧）。 */
    default String resolveClassName(String raw, String packageName, List<String> imports) { return null; }

    /** 调用库对象的实例方法。 */
    Object callMethod(ZObject object, String name, List<Object> args);

    /** 调用库类的静态方法。 */
    Object callStatic(String className, String name, List<Object> args);

    /** 构造库类对象。 */
    ZObject newObject(String className, List<Object> args);

    /** 类库继承/接口实现关系（全限定名 -> 直接父类名列表），供解释器计算完整类型链。 */
    default java.util.Map<String, List<String>> libraryParents() { return java.util.Collections.emptyMap(); }

    /** 类库是否存在指定静态字段。 */
    default boolean hasStaticField(String className, String name) { return false; }

    /** 读取类库静态字段。 */
    default Object getStaticField(String className, String name) {
        throw new UnsupportedOperationException("类库不支持读取静态字段: " + className + "." + name);
    }

    /** 写入类库静态字段。 */
    default Object putStaticField(String className, String name, Object value) {
        throw new UnsupportedOperationException("类库不支持写入静态字段: " + className + "." + name);
    }
}
