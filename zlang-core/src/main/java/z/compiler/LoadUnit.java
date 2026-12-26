package z.compiler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 类加载器的统一产出：源码文本 + 带来源元数据的 .zbc 类库 + 类清单。
 * 供 EngineKernel / ZEngine 与 ZHost 共同消费，消除源码目录、.zbc、.zpak 各自为政的加载路径。
 */
public final class LoadUnit {
    private final Map<String, ClassSource> sources;
    private final ZbcLibrary library;
    private final List<String> sourceTexts;
    private final List<String> sourceNames;
    private final List<String> overrides;
    private final List<String> shadowed;
    private final Map<String, Object> projectManifest;

    public LoadUnit(Map<String, ClassSource> sources, ZbcLibrary library,
                    List<String> sourceTexts, List<String> sourceNames,
                    List<String> overrides, Map<String, Object> projectManifest) {
        this(sources, library, sourceTexts, sourceNames, overrides,
                Collections.emptyList(), projectManifest);
    }

    public LoadUnit(Map<String, ClassSource> sources, ZbcLibrary library,
                    List<String> sourceTexts, List<String> sourceNames,
                    List<String> overrides, List<String> shadowed,
                    Map<String, Object> projectManifest) {
        this.sources = Collections.unmodifiableMap(new LinkedHashMap<>(sources));
        this.library = library == null ? ZbcLibrary.empty() : library;
        this.sourceTexts = Collections.unmodifiableList(new ArrayList<>(sourceTexts));
        this.sourceNames = Collections.unmodifiableList(new ArrayList<>(sourceNames));
        this.overrides = Collections.unmodifiableList(new ArrayList<>(overrides));
        this.shadowed = Collections.unmodifiableList(new ArrayList<>(shadowed));
        this.projectManifest = projectManifest == null
                ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(projectManifest));
    }

    public Map<String, ClassSource> sources() { return sources; }
    public ClassSource get(String fullName) { return sources.get(fullName); }
    public ZbcLibrary library() { return library; }
    public List<String> sourceTexts() { return sourceTexts; }
    public List<String> sourceNames() { return sourceNames; }
    public List<String> overrides() { return overrides; }
    public List<String> shadowed() { return shadowed; }
    public Map<String, Object> projectManifest() { return projectManifest; }

    public List<ClassSource> ofOrigin(ClasspathEntry.Origin origin) {
        List<ClassSource> out = new ArrayList<>();
        for (ClassSource s : sources.values()) if (s.origin == origin) out.add(s);
        return out;
    }

    public Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("classes", sources.size());
        m.put("classNames", new ArrayList<>(sources.keySet()));
        m.put("sources", sourceTexts.size());
        m.put("bytecodeClasses", library.size());
        m.put("overrides", new ArrayList<>(overrides));
        m.put("shadowed", new ArrayList<>(shadowed));
        m.put("manifest", new LinkedHashMap<>(projectManifest));
        return m;
    }
}
