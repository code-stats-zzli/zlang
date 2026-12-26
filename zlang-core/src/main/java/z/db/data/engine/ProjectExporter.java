package z.db.data.engine;

import z.db.data.store.Catalog;
import z.db.data.store.ClassDef;
import z.db.data.store.Json;
import z.db.data.store.ObjectStore;
import z.lang.Parser;
import z.lang.Sema;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 项目源码导出：Catalog 为唯一真相源，导出是单向产物。
 * 默认只导出 origin=USER 的自有类，写临时目录 → Parser + Sema 全量校验 → 原子替换目标目录。
 */
public final class ProjectExporter {
    private ProjectExporter() {}

    public static Path export(Catalog catalog, ObjectStore store, Path dest,
                              boolean includeData, boolean overwrite) throws IOException {
        if (dest == null) throw new IOException("导出目标不能为空");
        Path target = dest.toAbsolutePath().normalize();
        List<ClassDef> own = new ArrayList<>();
        Map<String, String> rendered = new LinkedHashMap<>();
        StringBuilder program = new StringBuilder();
        Map<String, Object> manifest = new LinkedHashMap<>();
        List<Object> classesMeta = new ArrayList<>();
        String owner = "";

        for (ClassDef def : catalog.all()) {
            if (def.origin != ClassDef.Origin.USER || def.readonly) continue;
            own.add(def);
            String text = def.source == null || def.source.trim().isEmpty()
                    ? SchemaSource.renderClass(def) : def.source;
            rendered.put(def.name, text);
            program.append(text).append('\n');
            if (owner.isEmpty() && def.owner != null && !def.owner.isEmpty()) owner = def.owner;
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("name", def.name);
            meta.put("version", def.version);
            meta.put("origin", def.origin.name());
            meta.put("sourceHash", sha256(text));
            classesMeta.add(meta);
        }
        program.append("public static void main() {}\n");
        Sema.check(Parser.parse(program.toString()));

        manifest.put("name", target.getFileName() == null ? "project" : target.getFileName().toString());
        manifest.put("owner", owner);
        manifest.put("exportedAt", Instant.now().toString());
        manifest.put("classes", classesMeta);
        manifest.put("dependencies", new ArrayList<>());

        Path parent = target.getParent();
        if (parent == null) throw new IOException("导出目标缺少父目录: " + target);
        Files.createDirectories(parent);
        Path temp = Files.createTempDirectory(parent, ".zexport-");
        try {
            Path classesDir = Files.createDirectories(temp.resolve("classes"));
            for (Map.Entry<String, String> e : rendered.entrySet()) {
                Path file = classesDir.resolve(e.getKey().replace('.', '/') + ".z");
                Files.createDirectories(file.toAbsolutePath().getParent());
                Files.write(file, e.getValue().getBytes(StandardCharsets.UTF_8));
            }
            Files.write(temp.resolve("project.manifest"),
                    Json.stringify(manifest).getBytes(StandardCharsets.UTF_8));
            if (includeData) {
                Path dataDir = Files.createDirectories(temp.resolve("data"));
                Files.write(dataDir.resolve("objects.zdata"),
                        Json.stringify(store.toJson()).getBytes(StandardCharsets.UTF_8));
            }
            Path backup = null;
            if (Files.exists(target)) {
                if (!overwrite) {
                    throw new IOException("目标目录已存在: " + target + "（使用 OVERWRITE 覆盖）");
                }
                backup = target.resolveSibling(target.getFileName() + ".bak." + System.currentTimeMillis());
                Files.move(target, backup);
            }
            try {
                Files.move(temp, target);
            } catch (IOException e) {
                if (backup != null) Files.move(backup, target);
                throw e;
            }
            if (backup != null) deleteTree(backup);
            return target;
        } catch (IOException | RuntimeException e) {
            deleteTree(temp);
            throw e;
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        List<Path> entries;
        try (Stream<Path> walk = Files.walk(root)) {
            entries = walk.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
        }
        for (Path p : entries) Files.deleteIfExists(p);
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("缺少 SHA-256", e);
        }
    }
}
