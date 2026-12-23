package z.runtime;

import z.lang.ZType;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 泛型类型擦除与类型变量替换：支持类级/方法级类型参数及上界。 */
public final class Generics {
    private Generics() {}

    public static ZType erase(ZType type, List<String> typeParams) {
        return erase(type, typeParams, Collections.emptyMap());
    }

    /** 类型变量擦除为其上界（无上界时为 Object）；数组、泛型实参与通配符递归擦除。 */
    public static ZType erase(ZType type, List<String> typeParams, Map<String, ZType> bounds) {
        if (type == null) return null;
        if (type.kind == ZType.Kind.WILDCARD) {
            // 通配符擦除为上界（无上界 -> Object）；下界对擦除无贡献。
            ZType upper = type.wildUpper;
            return upper == null ? ZType.OBJECT : erase(upper, typeParams, bounds);
        }
        if (typeParams == null || typeParams.isEmpty()) return type.erase();
        if (type.isArray()) return ZType.array(erase(type.elementType, typeParams, bounds));
        if (type.kind == ZType.Kind.REF && type.className != null && typeParams.contains(type.className)) {
            ZType bound = bounds == null ? null : bounds.get(type.className);
            return bound == null ? ZType.OBJECT : bound.erase();
        }
        if (!type.typeArgs.isEmpty()) {
            java.util.List<ZType> args = new java.util.ArrayList<>();
            for (ZType arg : type.typeArgs) args.add(erase(arg, typeParams, bounds));
            return ZType.generic(type.className, args);
        }
        return type.erase();
    }

    /** 按 inferred（类型变量 → 实参类型）替换类型，用于泛型方法调用点的返回值推导；通配符替换其上下界。 */
    public static ZType substitute(ZType type, Map<String, ZType> inferred) {
        if (type == null || inferred == null || inferred.isEmpty()) return type;
        if (type.isArray()) return ZType.array(substitute(type.elementType, inferred));
        if (type.kind == ZType.Kind.WILDCARD) {
            ZType u = type.wildUpper == null ? null : substitute(type.wildUpper, inferred);
            ZType l = type.wildLower == null ? null : substitute(type.wildLower, inferred);
            return ZType.wildcard(u, l);
        }
        if (type.kind == ZType.Kind.REF && type.className != null) {
            ZType replacement = inferred.get(type.className);
            if (replacement != null) return replacement;
            if (!type.typeArgs.isEmpty()) {
                java.util.List<ZType> args = new java.util.ArrayList<>();
                for (ZType arg : type.typeArgs) args.add(substitute(arg, inferred));
                return ZType.generic(type.className, args);
            }
        }
        return type;
    }

    /**
     * 判断给定类型是否为类型变量（裸类型参数名）。用于 Sema 区分类型变量与具体类。
     */
    public static boolean isTypeVariable(ZType type, List<String> typeParams) {
        if (type == null || type.kind != ZType.Kind.REF || type.className == null) return false;
        return typeParams != null && typeParams.contains(type.className);
    }
}
