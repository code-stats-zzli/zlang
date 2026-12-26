package z.engine;

import z.compiler.Bytecode;
import z.compiler.ClassIndex;
import z.compiler.ClassSource;
import z.compiler.Compiler;
import z.compiler.Zbc3;
import z.compiler.ZbcLibrary;
import z.compiler.ZClassLoader;
import z.lang.Parser;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;

import java.io.IOException;
import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 依赖按需解析与卸载缓存。
 *
 * <p>常驻部分仅含标准类与 app 项目类（base）；其余扩展/依赖类按包路径索引
 * 在运行时解析，字节码以软引用登记，对象不再存活时可从 Vm 类表卸载。</p>
 */
final class DependencyCache {
    private static final Pattern IMPORT = Pattern.compile(
            "(?m)^\\s*import\\s+([A-Za-z_][\\w$.]*)\\s*;");
    private static final Pattern QUALIFIED = Pattern.compile(
            "\\b([a-z][\\w$]*(?:\\.[a-z][\\w$]*)*\\.[A-Z][\\w$]*)\\b");

    private final ClassIndex index;
    private final ZClassLoader loader;
    private final Map<String, Bytecode.ClassCode> vmClasses = new LinkedHashMap<>();
    private final Map<String, SoftReference<Bytecode.ClassCode>> dynamic = new LinkedHashMap<>();
    private final Set<String> signaturesLoaded = new LinkedHashSet<>();
    private final List<Ast.ClassDecl> extraSignatures = new ArrayList<>();
    private ZbcLibrary base = ZbcLibrary.empty();

    DependencyCache(ClassIndex index, ZClassLoader loader) {
        this.index = index == null ? emptyIndex() : index;
        this.loader = loader == null ? new ZClassLoader() : loader;
        this.vmClasses.putAll(base.classes());
    }

    /** 更新常驻基础类库（标准类 + app），并保留已装载的动态依赖。 */
    void setBaseLibrary(ZbcLibrary base) {
        this.base = base == null ? ZbcLibrary.empty() : base;
        vmClasses.clear();
        vmClasses.putAll(this.base.classes());
        for (Map.Entry<String, SoftReference<Bytecode.ClassCode>> e : dynamic.entrySet()) {
            Bytecode.ClassCode code = e.getValue().get();
            if (code != null) vmClasses.put(e.getKey(), code);
        }
    }

    /** 传给 Vm 的可变类表：运行时装载/卸载直接作用于此表。 */
    Map<String, Bytecode.ClassCode> vmClasses() { return vmClasses; }

    /** Sema 可见的签名集合：base + 已按需解析签名。 */
    List<Ast.ClassDecl> signatures() {
        List<Ast.ClassDecl> all = new ArrayList<>(base.signatures());
        all.addAll(extraSignatures);
        return all;
    }

    /** 从源码中提取被引用且已索引的依赖类，只解析其类型签名，不装载执行字节码。 */
    void ensureSignatures(String source) throws IOException {
        if (source == null || source.isEmpty()) return;
        Set<String> candidates = new LinkedHashSet<>();
        Matcher imports = IMPORT.matcher(source);
        while (imports.find()) {
            String imp = imports.group(1);
            candidates.add(imp);
            if (imp.endsWith(".*")) {
                String pkg = imp.substring(0, imp.length() - 1);
                for (String full : index.all().keySet()) {
                    if (full.startsWith(pkg) && full.lastIndexOf('.') == pkg.length() - 1) {
                        candidates.add(full);
                    }
                }
            }
        }
        Matcher qualified = QUALIFIED.matcher(source);
        while (qualified.find()) candidates.add(qualified.group(1));
        for (String full : candidates) {
            ClassIndex.Ref ref = index.get(full);
            if (ref == null || ref.from.origin != z.compiler.ClasspathEntry.Origin.EXTENSION) continue;
            if (signaturesLoaded.add(full)) {
                ClassSource src = loader.resolve(index, full);
                if (src != null && src.hasCode()) extraSignatures.add(Zbc3.signature(src.code));
                else if (src != null && src.hasSource()) {
                    Ast.Program parsed = Parser.parse(src.source);
                    if (!parsed.classes.isEmpty()) extraSignatures.add(parsed.classes.get(0));
                }
            }
        }
    }

    boolean hasClass(String fullName) {
        if (fullName == null || fullName.isEmpty()) return false;
        if (vmClasses.containsKey(fullName) || base.contains(fullName)) return true;
        return isDynamic(fullName);
    }

    /** 是否为按需解析/可卸载的扩展依赖类（非标准类、非 app 常驻类）。 */
    boolean isDynamic(String fullName) {
        ClassIndex.Ref ref = index.get(fullName);
        return ref != null && ref.from.origin == z.compiler.ClasspathEntry.Origin.EXTENSION
                && !base.contains(fullName);
    }

    /** 与 ZbcLibrary.resolve 同序，但基于包路径索引。 */
    String resolveClassName(String raw, String packageName, List<String> imports) {
        if (raw == null || raw.isEmpty()) return null;
        if (hasClass(raw)) return raw;
        if (raw.contains(".")) return null;
        if (packageName != null && !packageName.isEmpty() && hasClass(packageName + "." + raw)) {
            return packageName + "." + raw;
        }
        if (imports != null) {
            for (String imp : imports) {
                if (imp.endsWith(".*")) {
                    String candidate = imp.substring(0, imp.length() - 1) + raw;
                    if (hasClass(candidate)) return candidate;
                } else if (imp.endsWith("." + raw) && hasClass(imp)) {
                    return imp;
                }
            }
        }
        String unique = null;
        for (String full : index.all().keySet()) {
            if (!hasClass(full)) continue;
            String simple = full.substring(full.lastIndexOf('.') + 1);
            if (simple.equals(raw)) {
                if (unique != null) return null;
                unique = full;
            }
        }
        return unique;
    }

    /** 运行时按需装载单个依赖类；标准类与 app 已常驻。 */
    Bytecode.ClassCode load(String fullName) {
        if (fullName == null || fullName.isEmpty()) return null;
        Bytecode.ClassCode existing = vmClasses.get(fullName);
        if (existing != null) return existing;
        SoftReference<Bytecode.ClassCode> soft = dynamic.get(fullName);
        if (soft != null) {
            existing = soft.get();
            if (existing != null) {
                vmClasses.put(fullName, existing);
                return existing;
            }
        }
        ClassIndex.Ref ref = index.get(fullName);
        if (ref == null || ref.from.origin != z.compiler.ClasspathEntry.Origin.EXTENSION) return null;
        try {
            ClassSource src = loader.resolve(index, fullName);
            if (src == null) return null;
            Bytecode.ClassCode code;
            if (src.hasCode()) {
                code = src.code;
            } else if (src.hasSource()) {
                byte[] bytes = Compiler.compileClassSource(src.source, signatures(), NativeRegistry.standard());
                Map<String, Bytecode.ClassCode> compiled = ZbcLibrary.loadBytes(bytes).classes();
                code = compiled.get(fullName);
                if (code == null && !compiled.isEmpty()) code = compiled.values().iterator().next();
            } else {
                return null;
            }
            if (code == null) return null;
            vmClasses.put(fullName, code);
            dynamic.put(fullName, new SoftReference<>(code));
            return code;
        } catch (IOException e) {
            throw new IllegalStateException("依赖类解析失败: " + fullName + " -> " + e.getMessage(), e);
        }
    }

    /** 卸载无存活对象引用的动态依赖类，返回卸载数量。 */
    int unloadUnused(Set<String> liveClassNames) {
        int removed = 0;
        List<String> dead = new ArrayList<>();
        for (String name : dynamic.keySet()) {
            if (liveClassNames == null || !liveClassNames.contains(name)) dead.add(name);
        }
        for (String name : dead) {
            dynamic.remove(name);
            vmClasses.remove(name);
            signaturesLoaded.remove(name);
            extraSignatures.removeIf(sig -> name.equals(sig.qualifiedName()));
            removed++;
        }
        return removed;
    }

    Set<String> loadedDynamic() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(dynamic.keySet()));
    }

    Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("indexed", index.size());
        m.put("indexedNames", new ArrayList<>(index.all().keySet()));
        m.put("resident", base.size());
        m.put("dynamic", new ArrayList<>(dynamic.keySet()));
        return m;
    }

    private static ClassIndex emptyIndex() {
        return new ClassIndex(Collections.emptyMap(), Collections.emptyList());
    }
}
