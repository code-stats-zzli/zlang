package z.compiler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 有序类路径：按加入顺序解析，{@code failOnDuplicate=true} 时重复类名直接报冲突，
 * 否则按 first-wins 保留先出现的定义并记录覆盖。
 *
 * <p>典型顺序：PROJECT → DEPENDENCY → STDLIB。</p>
 */
public final class Classpath {
    private final List<ClasspathEntry> entries = new ArrayList<>();
    private boolean failOnDuplicate = true;

    public Classpath add(ClasspathEntry entry) {
        if (entry == null) throw new IllegalArgumentException("类路径条目不能为空");
        entries.add(entry);
        return this;
    }

    public Classpath failOnDuplicate(boolean value) {
        this.failOnDuplicate = value;
        return this;
    }

    public List<ClasspathEntry> entries() { return Collections.unmodifiableList(entries); }
    public boolean failOnDuplicate() { return failOnDuplicate; }

    /** 按类来源优先级稳定排序：STDLIB → EXTENSION → APP；高优先级先占位。 */
    public List<ClasspathEntry> byPriority() {
        List<ClasspathEntry> sorted = new ArrayList<>(entries);
        sorted.sort(java.util.Comparator.comparingInt(e -> e.origin.priority()));
        return Collections.unmodifiableList(sorted);
    }

    public static Classpath of(ClasspathEntry... items) {
        Classpath cp = new Classpath();
        for (ClasspathEntry e : items) cp.add(e);
        return cp;
    }
}
