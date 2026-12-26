package z.compiler;

import z.lang.Parser;
import z.lang.ast.Ast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Z 类加载器：把目录、ZIP/.zpak 压缩包与内嵌标准库按有序类路径统一加载为 {@link LoadUnit}。
 *
 * <p>核心不变量：按类路径顺序 first-wins；默认 {@code failOnDuplicate=true} 报冲突而非静默覆盖；
 * 每个类携带 {@code origin/readonly/sourceHash}，从源头保证依赖与标准库只读。</p>
 */
public final class ZClassLoader {
    public LoadUnit loadAll(Classpath cp) throws IOException {
        if (cp == null || cp.entries().isEmpty()) throw new IOException("类路径为空");
        Map<String, ClassSource> all = new LinkedHashMap<>();
        Map<String, Bytecode.ClassCode> libraries = new LinkedHashMap<>();
        List<String> sourceTexts = new ArrayList<>();
        List<String> sourceNames = new ArrayList<>();
        List<String> overrides = new ArrayList<>();
        ZbcManifest primary = null;
        Map<String, Object> projectManifest = new LinkedHashMap<>();

        for (ClasspathEntry entry : cp.entries()) {
            Map<String, byte[]> files = readEntry(entry);
            String prefix = entry.kind == ClasspathEntry.Kind.EMBEDDED ? "" : entry.location + "!/";
            ZbcManifest manifest = null;
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                String name = f.getKey();
                if ("zlib.json".equals(name) || name.endsWith("/zlib.json")) {
                    try {
                        manifest = ZbcManifest.parse(new String(f.getValue(), StandardCharsets.UTF_8));
                    } catch (IOException e) {
                        throw new IOException("类库清单解析失败: " + prefix + name + " -> " + e.getMessage(), e);
                    }
                } else if ("project.manifest".equals(name) || name.endsWith("/project.manifest")) {
                    projectManifest.putAll(parseProjectManifest(f.getValue(), prefix + name));
                }
            }
            if (manifest != null) {
                if (manifest.minZbcVersion > Zbc3.VERSION) {
                    throw new IOException("类库 " + manifest.name + " 需要 ZBC" + manifest.minZbcVersion
                            + "，当前仅支持 ZBC" + Zbc3.VERSION);
                }
                if (primary == null && !manifest.name.equals("unnamed")) primary = manifest;
            }
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                String name = f.getKey();
                if (name.endsWith(".z")) {
                    String text = new String(f.getValue(), StandardCharsets.UTF_8);
                    Ast.Program parsed = Parser.parse(text);
                    if (parsed.classes.isEmpty()) continue;
                    String sourceHash = sha256(f.getValue());
                    for (Ast.ClassDecl c : parsed.classes) {
                        String full = c.qualifiedName();
                        ClassSource src = new ClassSource(full, entry.origin, entry.readonly,
                                sourceHash, text, null, entry);
                        addSource(all, src, cp.failOnDuplicate(), overrides, prefix + name);
                    }
                    // 同名 .z 文本只加载一次；多类文件的源码按首次出现的文件名登记。
                    if (!sourceTexts.contains(text)) {
                        sourceTexts.add(text);
                        sourceNames.add(prefix + name);
                    }
                } else if (name.endsWith(".zbc")) {
                    ZbcLibrary lib = ZbcLibrary.loadBytes(f.getValue());
                    String hash = sha256(f.getValue());
                    for (Map.Entry<String, Bytecode.ClassCode> c : lib.classes().entrySet()) {
                        ClassSource src = new ClassSource(c.getKey(), entry.origin, entry.readonly,
                                hash, null, c.getValue(), entry);
                        addSource(all, src, cp.failOnDuplicate(), overrides, prefix + name);
                    }
                }
            }
        }
        for (ClassSource src : all.values()) {
            if (src.code != null) libraries.put(src.fullName, src.code);
        }
        return new LoadUnit(all, ZbcLibrary.of(libraries, primary),
                sourceTexts, sourceNames, overrides, projectManifest);
    }

    /** 按类路径顺序解析单个类；找不到返回 null。 */
    public ClassSource resolve(Classpath cp, String fullName) throws IOException {
        if (fullName == null || fullName.isEmpty()) return null;
        for (ClasspathEntry entry : cp.entries()) {
            Map<String, byte[]> files = readEntry(entry);
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                String name = f.getKey();
                if (name.endsWith(".z")) {
                    Ast.Program parsed = Parser.parse(new String(f.getValue(), StandardCharsets.UTF_8));
                    for (Ast.ClassDecl c : parsed.classes) {
                        if (c.qualifiedName().equals(fullName)) {
                            return new ClassSource(fullName, entry.origin, entry.readonly,
                                    sha256(f.getValue()), new String(f.getValue(), StandardCharsets.UTF_8),
                                    null, entry);
                        }
                    }
                } else if (name.endsWith(".zbc")) {
                    for (Map.Entry<String, Bytecode.ClassCode> c
                            : ZbcLibrary.loadBytes(f.getValue()).classes().entrySet()) {
                        if (c.getKey().equals(fullName)) {
                            return new ClassSource(fullName, entry.origin, entry.readonly,
                                    sha256(f.getValue()), null, c.getValue(), entry);
                        }
                    }
                }
            }
        }
        return null;
    }

    private static void addSource(Map<String, ClassSource> all, ClassSource src,
                                  boolean failOnDuplicate, List<String> overrides, String location) throws IOException {
        ClassSource prev = all.get(src.fullName);
        if (prev == null) {
            all.put(src.fullName, src);
            return;
        }
        if (failOnDuplicate) {
            throw new IOException("类路径冲突: 类 " + src.fullName
                    + " 同时来自 " + prev.from.location + " 与 " + src.from.location
                    + "（" + location + "）");
        }
        overrides.add(src.fullName + ": " + prev.from.location + " -> " + src.from.location);
    }

    private static Map<String, byte[]> readEntry(ClasspathEntry entry) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        if (entry.kind == ClasspathEntry.Kind.EMBEDDED) {
            addResource(files, "/z/stdlib/stdlib.zbc");
            addResource(files, "/z/stdlib/zlib.json");
            return files;
        }
        Path path = java.nio.file.Paths.get(entry.location);
        if (entry.kind == ClasspathEntry.Kind.DIRECTORY) {
            List<Path> entries;
            try (java.util.stream.Stream<Path> walk = Files.walk(path)) {
                entries = walk.filter(Files::isRegularFile)
                        .sorted(Comparator.comparing(Path::toString))
                        .collect(java.util.stream.Collectors.toList());
            }
            for (Path file : entries) {
                String rel = path.relativize(file).toString().replace('\\', '/');
                files.put(rel, Files.readAllBytes(file));
            }
            return files;
        }
        // ARCHIVE：ZIP/.zpak，直接流式读取，校验路径穿越，不解包到磁盘。
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(path))) {
            ZipEntry zip;
            while ((zip = in.getNextEntry()) != null) {
                String name = zip.getName().replace('\\', '/');
                if (name.contains("..") || name.startsWith("/")) {
                    throw new IOException("非法压缩包条目: " + zip.getName());
                }
                if (!zip.isDirectory()) files.put(name, readAll(in));
                in.closeEntry();
            }
        }
        return files;
    }

    private static void addResource(Map<String, byte[]> files, String resource) throws IOException {
        try (InputStream in = ZClassLoader.class.getResourceAsStream(resource)) {
            if (in != null) files.put(resource.substring(1), readAll(in));
        }
    }

    private static Map<String, Object> parseProjectManifest(byte[] bytes, String location) throws IOException {
        Object root = new ZbcManifest.JsonReader(new String(bytes, StandardCharsets.UTF_8)).read();
        if (!(root instanceof Map)) throw new IOException("project.manifest 顶层必须是对象: " + location);
        Map<?, ?> obj = (Map<?, ?>) root;
        Map<String, Object> out = new LinkedHashMap<>();
        Object name = obj.get("name");
        Object owner = obj.get("owner");
        if (name instanceof String) out.put("name", name);
        if (owner instanceof String) out.put("owner", owner);
        List<String> classes = new ArrayList<>();
        List<String> dependencies = new ArrayList<>();
        readStringList(obj.get("classes"), classes);
        readStringList(obj.get("dependencies"), dependencies);
        out.put("classes", classes);
        out.put("dependencies", dependencies);
        return out;
    }

    private static void readStringList(Object value, List<String> out) {
        if (!(value instanceof List)) return;
        for (Object item : (List<?>) value) if (item instanceof String) out.add((String) item);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    /** SHA-256 十六进制摘要，用于依赖哈希与源码哈希。 */
    public static String sha256(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("缺少 SHA-256", e);
        }
    }
}
