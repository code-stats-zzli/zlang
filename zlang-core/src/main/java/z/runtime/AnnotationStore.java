package z.runtime;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ZBC3 注解元数据的运行期视图：类 / 方法 / 字段上的注解名与常量值。
 *
 * <p>由引擎在源码安装与类库加载时填充，只通过 {@code annotation.*} 白名单原生函数读取。</p>
 */
public final class AnnotationStore {
    private final Map<String, Map<String, Map<String, Object>>> entries = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> defaults = new ConcurrentHashMap<>();
    private final Set<String> classNames = ConcurrentHashMap.newKeySet();

    /** 注册一个类的注解元数据；方法键为方法名，字段键为字段名。 */
    public void register(String className,
                         Map<String, Map<String, Object>> classAnnotations,
                         Map<String, Map<String, Map<String, Object>>> methodAnnotations,
                         Map<String, Map<String, Map<String, Object>>> fieldAnnotations) {
        register(className, classAnnotations, methodAnnotations, fieldAnnotations, null);
    }

    /** 同时注册形参注解；形参键为 {@code 方法名@下标}。 */
    public void register(String className,
                         Map<String, Map<String, Object>> classAnnotations,
                         Map<String, Map<String, Map<String, Object>>> methodAnnotations,
                         Map<String, Map<String, Map<String, Object>>> fieldAnnotations,
                         Map<String, Map<String, Map<String, Object>>> paramAnnotations) {
        if (className == null) return;
        classNames.add(className);
        put(className, classAnnotations);
        if (methodAnnotations != null) {
            for (Map.Entry<String, Map<String, Map<String, Object>>> e : methodAnnotations.entrySet()) {
                put(className + "#" + e.getKey(), e.getValue());
            }
        }
        if (fieldAnnotations != null) {
            for (Map.Entry<String, Map<String, Map<String, Object>>> e : fieldAnnotations.entrySet()) {
                put(className + "." + e.getKey(), e.getValue());
            }
        }
        if (paramAnnotations != null) {
            for (Map.Entry<String, Map<String, Map<String, Object>>> e : paramAnnotations.entrySet()) {
                put(className + "#" + e.getKey(), e.getValue());
            }
        }
    }

    /** 移除单个类的注解元数据（含方法、字段与形参），用于运行期类替换或删除。 */
    public void remove(String className) {
        if (className == null) return;
        classNames.remove(className);
        String methodPrefix = className + "#";
        String fieldPrefix = className + ".";
        entries.keySet().removeIf(key -> key.equals(className)
                || key.startsWith(methodPrefix) || key.startsWith(fieldPrefix));
    }

    private void put(String key, Map<String, Map<String, Object>> annotations) {
        if (annotations == null || annotations.isEmpty()) return;
        Map<String, Map<String, Object>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> e : annotations.entrySet()) {
            copy.put(e.getKey(), e.getValue() == null
                    ? Collections.emptyMap() : new LinkedHashMap<>(e.getValue()));
        }
        entries.put(key, copy);
    }

    /** 注册 @interface 元素的默认值；同时按全限定名与短名索引。 */
    public void registerDefaults(String annotationName, Map<String, Object> elementDefaults) {
        if (annotationName == null || elementDefaults == null || elementDefaults.isEmpty()) return;
        Map<String, Object> copy = new LinkedHashMap<>(elementDefaults);
        defaults.put(annotationName, copy);
        int dot = annotationName.lastIndexOf('.');
        if (dot >= 0) defaults.putIfAbsent(annotationName.substring(dot + 1), copy);
    }

    public List<String> classNames() {
        List<String> out = new ArrayList<>(classNames);
        Collections.sort(out);
        return out;
    }

    public List<String> namesOf(String key) {
        Map<String, Map<String, Object>> map = entries.get(key);
        if (map == null) return Collections.emptyList();
        List<String> out = new ArrayList<>(map.keySet());
        Collections.sort(out);
        return out;
    }

    public boolean has(String key, String annotationName) {
        Map<String, Map<String, Object>> map = entries.get(key);
        return map != null && map.containsKey(annotationName);
    }

    /** 返回注解元素的稳定文本形式；不存在时返回 null。 */
    public String valueOf(String key, String annotationName, String elementName) {
        Map<String, Map<String, Object>> map = entries.get(key);
        if (map == null) return null;
        Map<String, Object> values = map.get(annotationName);
        if (values != null && values.containsKey(elementName)) return render(values.get(elementName));
        Map<String, Object> fallback = defaults.get(annotationName);
        return fallback == null || !fallback.containsKey(elementName)
                ? null : render(fallback.get(elementName));
    }

    private static String render(Object value) {
        if (value == null) return "null";
        if (value instanceof Object[]) return Arrays.deepToString((Object[]) value);
        return String.valueOf(value);
    }
}
