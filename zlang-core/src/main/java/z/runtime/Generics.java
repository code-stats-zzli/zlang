package z.runtime;

import z.lang.ZType;

import java.util.List;

/** 泛型类型擦除：把类类型变量（如 T）替换为无类名引用。 */
public final class Generics {
    private Generics() {}

    public static ZType erase(ZType type, List<String> typeParams) {
        if (type == null || typeParams == null || typeParams.isEmpty()) return type;
        if (type.isArray()) return ZType.array(erase(type.elementType, typeParams));
        if (type.kind == ZType.Kind.REF && type.className != null && typeParams.contains(type.className)) {
            return ZType.OBJECT;
        }
        if (!type.typeArgs.isEmpty()) {
            java.util.List<ZType> args = new java.util.ArrayList<>();
            for (ZType arg : type.typeArgs) args.add(erase(arg, typeParams));
            return ZType.generic(type.className, args);
        }
        return type;
    }
}
