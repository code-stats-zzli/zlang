package z.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 类型继承/接口实现关系的传递闭包工具（runtime 层不依赖语言前端）。 */
public final class TypeHierarchy {
    private TypeHierarchy() {}

    public static List<String> collect(Map<String, List<String>> directParents, String className) {
        Set<String> result = new LinkedHashSet<>();
        collectInto(directParents, className, result);
        return new ArrayList<>(result);
    }

    private static void collectInto(Map<String, List<String>> directParents, String name, Set<String> out) {
        if (name == null) return;
        List<String> parents = directParents.get(name);
        if (parents == null) return;
        for (String parent : parents) {
            if (out.add(parent)) collectInto(directParents, parent, out);
        }
    }

    public static boolean matches(Object value, String targetType) {
        if (value == null) return false;
        if (!(value instanceof ZObject)) return false;
        return ((ZObject) value).isInstanceOf(targetType);
    }

    public static List<String> empty() { return Collections.emptyList(); }
}
