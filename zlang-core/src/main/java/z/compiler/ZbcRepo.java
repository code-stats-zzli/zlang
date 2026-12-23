package z.compiler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 本地类库仓库：按 &lt;repo&gt;/&lt;name&gt;/&lt;version&gt;/ 管理 ZBC3 类库，
 * 支持版本前缀匹配与依赖拓扑排序（模块化依赖解析）。
 *
 * <p>用法：
 * <pre>
 *   z.compiler.ZbcRepo install &lt;libDir&gt; &lt;repoDir&gt;
 *   z.compiler.ZbcRepo resolve &lt;repoDir&gt; &lt;name&gt; [versionPrefix]
 * </pre>
 */
public final class ZbcRepo {
    private ZbcRepo() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("用法: ZbcRepo install <libDir> <repoDir> | resolve <repoDir> <name> [versionPrefix]");
            System.exit(2);
        }
        if ("install".equals(args[0])) {
            Path dest = install(Paths.get(args[1]), Paths.get(args[2]));
            System.out.println("已安装类库: " + dest);
        } else if ("resolve".equals(args[0])) {
            String prefix = args.length > 3 ? args[3] : "";
            List<Path> libs = resolve(Paths.get(args[1]), args[2], prefix);
            for (Path lib : libs) System.out.println(lib);
        } else {
            throw new IllegalArgumentException("未知命令: " + args[0]);
        }
    }

    /** 把已编译类库目录复制为仓库中的 name/version 条目。 */
    public static Path install(Path libDir, Path repoDir) throws IOException {
        ZbcManifest manifest = ZbcManifest.load(libDir.resolve(ZbcManifest.FILE_NAME));
        Path dest = repoDir.resolve(manifest.name).resolve(manifest.version);
        if (Files.exists(dest)) {
            try (java.util.stream.Stream<Path> walk = Files.walk(dest)) {
                for (Path p : (Iterable<Path>) walk.sorted(Comparator.reverseOrder())::iterator) {
                    Files.deleteIfExists(p);
                }
            }
        }
        Files.createDirectories(dest);
        try (java.util.stream.Stream<Path> walk = Files.walk(libDir)) {
            for (Path src : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) {
                Path target = dest.resolve(libDir.relativize(src));
                Files.createDirectories(target.getParent());
                Files.copy(src, target);
            }
        }
        return dest;
    }

    /** 按依赖拓扑顺序解析类库路径；versionPrefix 为空时取最高版本。 */
    public static List<Path> resolve(Path repoDir, String name, String versionPrefix) throws IOException {
        Map<String, Path> selected = new LinkedHashMap<>();
        visit(repoDir, name, versionPrefix, selected, new java.util.HashSet<>());
        return new ArrayList<>(selected.values());
    }

    private static void visit(Path repoDir, String name, String prefix,
                              Map<String, Path> selected, java.util.Set<String> visiting) throws IOException {
        if (selected.containsKey(name)) return;
        if (!visiting.add(name)) throw new IOException("循环依赖: " + name);
        Path chosen = findVersion(repoDir.resolve(name), prefix);
        if (chosen == null) throw new IOException("仓库中找不到类库: " + name + (prefix.isEmpty() ? "" : "@" + prefix));
        ZbcManifest manifest = ZbcManifest.load(chosen.resolve(ZbcManifest.FILE_NAME));
        for (String dep : manifest.deps) {
            String depName = dep;
            String depPrefix = "";
            int at = dep.indexOf('@');
            if (at >= 0) { depName = dep.substring(0, at); depPrefix = dep.substring(at + 1); }
            visit(repoDir, depName, depPrefix, selected, visiting);
        }
        visiting.remove(name);
        selected.put(name, chosen);
    }

    private static Path findVersion(Path libRoot, String prefix) throws IOException {
        if (!Files.isDirectory(libRoot)) return null;
        List<Path> candidates = new ArrayList<>();
        try (java.util.stream.Stream<Path> stream = Files.list(libRoot)) {
            for (Path p : (Iterable<Path>) stream.filter(Files::isDirectory)::iterator) {
                if (prefix.isEmpty() || p.getFileName().toString().startsWith(prefix)) {
                    if (Files.isRegularFile(p.resolve(ZbcManifest.FILE_NAME))) candidates.add(p);
                }
            }
        }
        candidates.sort(Comparator.comparing(p -> p.getFileName().toString(), Comparator.reverseOrder()));
        return candidates.isEmpty() ? null : candidates.get(0);
    }
}
