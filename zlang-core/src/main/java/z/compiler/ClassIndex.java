package z.compiler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 类路径索引：以「包路径.类名」为全类空间唯一键，按 STDLIB → EXTENSION → APP 优先级占位。
 *
 * <p>索引只保留来源元数据（类路径条目、文件位置、哈希），不保留 AST 与字节码；
 * 真正的类解析发生在运行时 {@link ZClassLoader#resolve(ClassIndex, String)}，
 * 用完后可以卸载，不随引擎常驻。</p>
 */
public final class ClassIndex {
    /** 单个类在类路径中的定位句柄。 */
    public static final class Ref {
        public final String fullName;
        public final ClasspathEntry from;
        public final String file;
        public final String sourceHash;

        public Ref(String fullName, ClasspathEntry from, String file, String sourceHash) {
            this.fullName = fullName;
            this.from = from;
            this.file = file;
            this.sourceHash = sourceHash;
        }

        @Override public String toString() {
            return fullName + " <- " + from.origin + " " + from.location + "!/" + file;
        }
    }

    private final Map<String, Ref> refs;
    private final List<String> shadowed;

    public ClassIndex(Map<String, Ref> refs, List<String> shadowed) {
        this.refs = Collections.unmodifiableMap(new LinkedHashMap<>(refs));
        this.shadowed = Collections.unmodifiableList(new ArrayList<>(shadowed));
    }

    public Ref get(String fullName) { return refs.get(fullName); }
    public boolean contains(String fullName) { return refs.containsKey(fullName); }
    public Map<String, Ref> all() { return refs; }
    public List<String> shadowed() { return shadowed; }
    public int size() { return refs.size(); }

    public List<Ref> ofOrigin(ClasspathEntry.Origin origin) {
        List<Ref> out = new ArrayList<>();
        for (Ref r : refs.values()) if (r.from.origin == origin) out.add(r);
        return out;
    }

    public Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("classes", refs.size());
        m.put("classNames", new ArrayList<>(refs.keySet()));
        m.put("shadowed", new ArrayList<>(shadowed));
        return m;
    }
}
