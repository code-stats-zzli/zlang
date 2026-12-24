package z.compiler;

import z.lang.ast.Ast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 已编译 .zbc 类库：只含 ZBC3 字节码与类型签名，无需任何 .z 源码。
 *
 * <p>既可按单类 .zbc 分发，也可按目录批量加载；Sema 通过 {@link #signatures()}
 * 读取类型契约，Vm 通过 {@link #classes()} 执行方法体。</p>
 */
public final class ZbcLibrary {
    private static final ZbcLibrary EMPTY = new ZbcLibrary(Collections.emptyMap(), ZbcManifest.empty());

    private final Map<String, Bytecode.ClassCode> classes;
    private final List<Ast.ClassDecl> signatures;
    private final ZbcManifest manifest;

    private ZbcLibrary(Map<String, Bytecode.ClassCode> classes, ZbcManifest manifest) {
        this.classes = Collections.unmodifiableMap(new LinkedHashMap<>(classes));
        List<Ast.ClassDecl> sigs = new ArrayList<>();
        for (Bytecode.ClassCode cls : this.classes.values()) sigs.add(Zbc3.signature(cls));
        this.signatures = Collections.unmodifiableList(sigs);
        this.manifest = manifest == null ? ZbcManifest.empty() : manifest;
    }

    public static ZbcLibrary empty() { return EMPTY; }

    public static ZbcLibrary of(Map<String, Bytecode.ClassCode> classes) {
        return of(classes, null);
    }

    public static ZbcLibrary of(Map<String, Bytecode.ClassCode> classes, ZbcManifest manifest) {
        return classes == null || classes.isEmpty() ? EMPTY : new ZbcLibrary(classes, manifest);
    }

    public static ZbcLibrary merge(ZbcLibrary... parts) {
        Map<String, Bytecode.ClassCode> all = new LinkedHashMap<>();
        ZbcManifest primary = null;
        if (parts != null) {
            for (ZbcLibrary part : parts) {
                if (part == null) continue;
                all.putAll(part.classes);
                if (primary == null && part.manifest != null
                        && !part.manifest.name.equals("unnamed")) primary = part.manifest;
            }
        }
        return of(all, primary);
    }

    public Map<String, Bytecode.ClassCode> classes() { return classes; }
    public List<Ast.ClassDecl> signatures() { return signatures; }
    public ZbcManifest manifest() { return manifest; }
    public boolean isEmpty() { return classes.isEmpty(); }
    public int size() { return classes.size(); }

    public boolean contains(String fullName) { return fullName != null && classes.containsKey(fullName); }

    /** 与 Sema.resolve 同序的类名解析：全限定名 > 当前包 > import > 唯一短名。 */
    public String resolve(String raw, String packageName, List<String> imports) {
        if (raw == null || raw.isEmpty()) return null;
        if (classes.containsKey(raw)) return raw;
        if (raw.contains(".")) return null;
        if (packageName != null && !packageName.isEmpty()
                && classes.containsKey(packageName + "." + raw)) {
            return packageName + "." + raw;
        }
        if (imports != null) {
            for (String imp : imports) {
                if (imp.endsWith(".*")) {
                    String candidate = imp.substring(0, imp.length() - 1) + raw;
                    if (classes.containsKey(candidate)) return candidate;
                } else if (imp.endsWith("." + raw) && classes.containsKey(imp)) {
                    return imp;
                }
            }
        }
        String unique = null;
        for (String full : classes.keySet()) {
            String simple = full.substring(full.lastIndexOf('.') + 1);
            if (simple.equals(raw)) {
                if (unique != null) return null;
                unique = full;
            }
        }
        return unique;
    }

    /** 加载单个 .zbc 文件（单类 ZBC3 或多类 ZBC3 库包）。 */
    public static ZbcLibrary load(Path path) throws IOException {
        byte[] data = Files.readAllBytes(path);
        return loadBytes(data);
    }

    /** 从内存字节加载 ZBC3 单类或库包。 */
    public static ZbcLibrary loadBytes(byte[] data) throws IOException {
        Map<String, Bytecode.ClassCode> map = new LinkedHashMap<>();
        try {
            Bytecode.ClassCode single = Zbc3.readClass(data);
            map.put(single.name, single);
            return of(map);
        } catch (IOException singleFailure) {
            // 单类格式失败时再尝试多类库包格式，保留更有信息量的错误。
            try {
                return of(Zbc3.readLibrary(data));
            } catch (IOException libraryFailure) {
                throw new IOException("无法解析 ZBC3 类库: " + singleFailure.getMessage(), singleFailure);
            }
        }
    }

    /** 从内存字节加载 ZBC3 多类库包（stdlib.zbc 等）。 */
    public static ZbcLibrary loadBundle(byte[] data) throws IOException {
        return of(Zbc3.readLibrary(data));
    }

    /**
     * 加载 jar/classpath 内嵌的标准类库（{@code /z/stdlib/stdlib.zbc} + {@code zlib.json}）。
     * 若运行环境未内嵌标准库则返回 {@link #empty()}，不影响既有显式 --lib 用法。
     */
    public static ZbcLibrary standard() throws IOException {
        try (InputStream in = ZbcLibrary.class.getResourceAsStream("/z/stdlib/stdlib.zbc")) {
            if (in == null) return empty();
            ZbcLibrary lib = loadBundle(readAll(in));
            try (InputStream manifest = ZbcLibrary.class.getResourceAsStream("/z/stdlib/zlib.json")) {
                if (manifest != null) {
                    return of(lib.classes,
                            ZbcManifest.parse(new String(readAll(manifest), StandardCharsets.UTF_8)));
                }
            }
            return lib;
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    /** 加载目录下所有 *.zbc（递归，按路径排序），并解析 zlib.json 与依赖。 */
    public static ZbcLibrary loadDirectory(Path dir) throws IOException {
        return loadDirectory(dir, new java.util.HashSet<>());
    }

    private static ZbcLibrary loadDirectory(Path dir, java.util.Set<Path> visited) throws IOException {
        Path key = dir.toAbsolutePath().normalize();
        if (!visited.add(key)) return ZbcLibrary.empty();
        ZbcManifest manifest = ZbcManifest.empty();
        Path manifestFile = dir.resolve(ZbcManifest.FILE_NAME);
        if (Files.isRegularFile(manifestFile)) manifest = ZbcManifest.load(manifestFile);

        List<Path> files;
        try (Stream<Path> stream = Files.walk(dir)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".zbc"))
                    .sorted()
                    .collect(Collectors.toList());
        }
        Map<String, Bytecode.ClassCode> all = new LinkedHashMap<>();
        for (Path file : files) all.putAll(load(file).classes);

        for (String dep : manifest.deps) {
            Path candidate = dir.resolve(dep).normalize();
            if (!Files.exists(candidate) && dir.getParent() != null) {
                candidate = dir.getParent().resolve(dep).normalize();
            }
            if (!Files.exists(candidate)) {
                throw new IOException("类库 " + manifest.name + " 的依赖不存在: " + dep);
            }
            all.putAll(loadPath(candidate, visited).classes);
        }
        return of(all, manifest);
    }

    /** 按路径加载：文件直接读，目录递归读并解析清单依赖。 */
    public static ZbcLibrary loadPath(Path path) throws IOException {
        return loadPath(path, new java.util.HashSet<>());
    }

    private static ZbcLibrary loadPath(Path path, java.util.Set<Path> visited) throws IOException {
        return Files.isDirectory(path) ? loadDirectory(path, visited) : load(path);
    }

    /** 把单个类的编译结果写成 ZBC3 字节。 */
    public static byte[] writeClass(Bytecode.ClassCode cls) throws IOException {
        return Zbc3.writeClass(cls);
    }

    /** 把多个类的编译结果写成 ZBC3 库包字节。 */
    public static byte[] writeLibrary(Map<String, Bytecode.ClassCode> classes) throws IOException {
        return Zbc3.writeLibrary(classes);
    }
}
