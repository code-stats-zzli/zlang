package z.compiler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 类路径条目：描述一个可加载的目录 / ZIP 压缩包 / 内嵌资源的来源与只读策略。
 *
 * <p>这是「类来源与只读」的真实源头；{@code ClassDef} 中的 owner/origin/readonly
 * 只是它在 SQL Catalog 中的投影。{@code origin != USER} 时强制 {@code readonly=true}。</p>
 */
public final class ClasspathEntry {
    public enum Kind { DIRECTORY, ARCHIVE, EMBEDDED }

    /** 类来源与加载优先级：数字越小越优先（标准类 > 扩展类 > app）。 */
    public enum Origin {
        STDLIB(1), EXTENSION(2), APP(3);

        private final int priority;
        Origin(int priority) { this.priority = priority; }
        public int priority() { return priority; }
    }

    public final String location;
    public final Kind kind;
    public final Origin origin;
    public final boolean readonly;
    public final String version;
    public final String hash;

    public ClasspathEntry(String location, Kind kind, Origin origin,
                          String version, String hash) throws IOException {
        if (location == null || location.isEmpty()) throw new IOException("类路径位置不能为空");
        if (kind == null || origin == null) throw new IOException("类路径类型与来源不能为空");
        this.location = location;
        this.kind = kind;
        this.origin = origin;
        this.readonly = origin != Origin.APP;
        this.version = version;
        this.hash = hash;
    }

    /** 项目源码类路径（目录或 .zpak/.zip）：一次性全量加载、常驻不卸载、可写。 */
    public static ClasspathEntry project(Path path) throws IOException {
        return new ClasspathEntry(path.toAbsolutePath().normalize().toString(),
                kindOf(path), Origin.APP, null, null);
    }

    /** 计算目录或压缩包的内容哈希（SHA-256 十六进制），可写入清单供依赖校验。 */
    public static String hashOf(Path path) throws IOException {
        return ZClassLoader.sha256(readAll(path));
    }

    /** 依赖类路径（目录或 .zpak/.zip），只读并可选校验内容哈希（SHA-256 十六进制）。 */
    public static ClasspathEntry dependency(Path path, String version, String hash) throws IOException {
        if (hash != null && !hash.isEmpty()) {
            String actual = hashOf(path);
            if (!hash.equalsIgnoreCase(actual)) {
                throw new IOException("依赖哈希不匹配: " + path + "（期望 " + hash + "，实际 " + actual + "）");
            }
        }
        return new ClasspathEntry(path.toAbsolutePath().normalize().toString(),
                kindOf(path), Origin.EXTENSION, version, hash);
    }

    public static ClasspathEntry dependency(Path path) throws IOException {
        return dependency(path, null, null);
    }

    /** 扩展类路径别名（语义同 dependency：只读、运行时按需加载与卸载）。 */
    public static ClasspathEntry extension(Path path) throws IOException {
        return dependency(path);
    }

    /** jar 内嵌标准类库（只读、内核锁定）。 */
    public static ClasspathEntry embeddedStandard() throws IOException {
        return new ClasspathEntry("classpath:/z/stdlib/stdlib.zbc", Kind.EMBEDDED,
                Origin.STDLIB, null, null);
    }

    private static Kind kindOf(Path path) throws IOException {
        if (!Files.exists(path)) throw new IOException("类路径不存在: " + path);
        return Files.isDirectory(path) ? Kind.DIRECTORY : Kind.ARCHIVE;
    }

    private static byte[] readAll(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            List<Path> files;
            try (java.util.stream.Stream<Path> walk = Files.walk(path)) {
                files = walk.filter(Files::isRegularFile)
                        .sorted(Comparator.comparing(Path::toString))
                        .collect(Collectors.toList());
            }
            for (Path file : files) {
                String rel = path.relativize(file).toString().replace('\\', '/');
                out.write(rel.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.write(0);
                out.write(Files.readAllBytes(file));
            }
            return out.toByteArray();
        }
        return Files.readAllBytes(path);
    }

    @Override public String toString() {
        return origin + "(" + kind + ") " + location;
    }
}
