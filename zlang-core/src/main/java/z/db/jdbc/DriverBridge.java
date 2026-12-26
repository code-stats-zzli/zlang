package z.db.jdbc;

import z.runtime.NativeRegistry;

import java.util.Arrays;
import java.util.function.Function;

/**
 * Java ↔ Z 数据库桥接：Z 服务在启动时通过 zdb.bridge.register 注册静态分发入口，
 * Java JDBC 驱动通过本桥把 SQL/事务操作委托给 Z 语言实现的数据库服务。
 */
public final class DriverBridge {
    private static volatile NativeRegistry.Reflector reflector;
    private static volatile String className;
    private static volatile String methodName;
    private static volatile Function<String, Object> stringWrapper;

    private DriverBridge() {
    }

    public static void register(String className, String methodName,
                                NativeRegistry.Reflector reflector,
                                Function<String, Object> stringWrapper) {
        DriverBridge.className = className;
        DriverBridge.methodName = methodName;
        DriverBridge.reflector = reflector;
        DriverBridge.stringWrapper = stringWrapper;
    }

    public static boolean isRegistered() {
        return reflector != null && className != null && methodName != null;
    }

    public static String call(String op, String json) {
        NativeRegistry.Reflector r = reflector;
        if (r == null) {
            throw new IllegalStateException("Z 数据库服务尚未注册（缺少 zdb.bridge.register）");
        }
        Function<String, Object> wrap = stringWrapper;
        Object opArg = wrap == null ? op : wrap.apply(op);
        Object jsonArg = wrap == null ? json : wrap.apply(json);
        Object result = r.invokeStatic(className, methodName, Arrays.asList(opArg, jsonArg));
        if (result == null) throw new IllegalStateException("Z 数据库服务返回空响应: " + op);
        return String.valueOf(result);
    }

    public static void unregister() {
        reflector = null;
        className = null;
        methodName = null;
        stringWrapper = null;
    }
}
