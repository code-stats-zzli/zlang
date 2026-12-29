package z.runtime;

import z.lang.ZType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Z 侧动态代理分发：代理对象的 {@link ZObject#proxyHandler} 指向一个 Z 对象，
 * 该对象实现 {@code invoke(Object proxy, String methodName, Object[] args)}。
 *
 * <p>Vm 与 Interpreter 共用此入口，保证源码直跑与 ZBC3 字节码模式的代理语义一致。</p>
 */
public final class ProxySupport {
    private ProxySupport() {}

    /** 若对象为动态代理，交由处理器分发并返回 {@code true}；否则原样返回 {@code false}。 */
    public static boolean isProxy(ZObject object) {
        return object != null && object.proxyHandler != null;
    }

    public static Object dispatch(ZObject proxy, String methodName, List<Object> args,
                                  NativeRegistry.Reflector reflector, ObjectTable table) {
        Object handler = proxy.proxyHandler;
        if (!(handler instanceof ZObject)) {
            throw new IllegalStateException("动态代理处理器必须是 Z 对象: " + methodName);
        }
        if (reflector == null) {
            throw new IllegalStateException("当前宿主未装配受限反射回调，无法分发动态代理");
        }
        List<Object> callArgs = new ArrayList<>(3);
        callArgs.add(proxy);
        callArgs.add(table == null ? new ZString(0, methodName) : table.intern(methodName));
        List<Object> values = new ArrayList<>();
        if (args != null) {
            for (Object arg : args) {
                values.add(Values.convertWithTable(arg, ZType.OBJECT, table));
            }
        }
        callArgs.add(new ZArray(ZType.OBJECT, values));
        return reflector.invoke((ZObject) handler, "invoke", callArgs);
    }
}
