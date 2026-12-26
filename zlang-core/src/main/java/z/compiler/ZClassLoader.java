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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Z 类加载器：统一目录、ZIP/.zpak 与内嵌标准库的来源定位。
 *
 * <p>核心不变量：以「包路径.类名」为全类空间唯一键，按
 * {@code STDLIB(1) > EXTENSION(2) > APP(3)} 优先级占位；同优先级重复报冲突，
 * 低优先级被高优先级遮蔽时记录而不覆盖。</p>
 *
 * <p>生命周期分两层：{@link #loadProject(ClasspathEntry)} 一次性全量加载项目源码
 * （常驻、可修改）；{@link #index(Classpath)} 只为其余类建立轻量定位索引，
 * 运行时由 {@link #resolve(ClassIndex, String)} 按需解析并允许卸载。</p>
 */
public final class ZClassLoader {
    /** 一次性全量加载整条类路径（按优先级占位），保留兼容入口。 */
    public LoadUnit loadAll(Classpath cp) throws IOException {
        if (cp == null || cp.entries().isEmpty()) throw new IOException("类路径为空");
        Map<String, ClassSource> all = new LinkedHashMap<>();
        Map<String, Bytecode.ClassCode> libraries = new LinkedHashMap<>();
        List<String> sourceTexts = new ArrayList<>();
        List<String> sourceNames = new ArrayList<>();
        List<String> overrides = new ArrayList<>();
        List<String> shadowed = new ArrayList<>();
        ZbcManifest primary = null;
        Map<String, Object> projectManifest = new LinkedHashMap<>();

        for (ClasspathEntry entry : cp.byPriority()) {
            Map<String, byte[]> files = readEntry(entry);
            String prefix = entry.kind == ClasspathEntry.Kind.EMBEDDED ? "" : entry.location + "!/";
            ZbcManifest manifest = readManifest(files, prefix);
            if (manifest != null && primary == null && !manifest.name.equals("unnamed")) primary = manifest;
            readProjectManifest(files, prefix, projectManifest);

            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                String name = f.getKey();
                String location = prefix + name;
                if (name.endsWith(".z")) {
                    String text = new String(f.getValue(), StandardCharsets.UTF_8);
                    Ast.Program parsed = Parser.parse(text);
                    if (parsed.classes.isEmpty()) continue;
                    String sourceHash = sha256(f.getValue());
                    for (Ast.ClassDecl c : parsed.classes) {
                        String full = c.qualifiedName();
                        ClassSource src = new ClassSource(full, entry.origin, entry.readonly,
                                sourceHash, text, null, entry);
                        addSource(all, src, cp.failOnDuplicate(), overrides, shadowed, location);
                    }
                    if (!sourceTexts.contains(text)) {
                        sourceTexts.add(text);
                        sourceNames.add(location);
                    }
                } else if (name.endsWith(".zbc")) {
                    ZbcLibrary lib = ZbcLibrary.loadBytes(f.getValue());
                    String hash = sha256(f.getValue());
                    for (Map.Entry<String, Bytecode.ClassCode> c : lib.classes().entrySet()) {
                        ClassSource src = new ClassSource(c.getKey(), entry.origin, entry.readonly,
                                hash, null, c.getValue(), entry);
                        addSource(all, src, cp.failOnDuplicate(), overrides, shadowed, location);
                    }
                }
            }
        }
        for (ClassSource src : all.values()) {
            if (src.code != null) libraries.put(src.fullName, src.code);
        }
        return new LoadUnit(all, ZbcLibrary.of(libraries, primary),
                sourceTexts, sourceNames, overrides, shadowed, projectManifest);
    }

    /** 一次性全量加载项目源码（目录或 .zpak/.zip），常驻且不卸载。 */
    public LoadUnit loadProject(ClasspathEntry app) throws IOException {
        return loadProject(app, null);
    }

    /**
     * 按包路径优先级全量加载 app 胜出的类；被标准类或扩展类遮蔽的类不进入 app 常驻集合。
     */
    public LoadUnit loadProject(ClasspathEntry app, ClassIndex index) throws IOException {
        if (app == null) throw new IOException("项目类路径为空");
        Map<String, ClassSource> all = new LinkedHashMap<>();
        Map<String, Bytecode.ClassCode> libraries = new LinkedHashMap<>();
        List<String> sourceTexts = new ArrayList<>();
        List<String> sourceNames = new ArrayList<>();
        List<String> overrides = new ArrayList<>();
        List<String> shadowed = new ArrayList<>();
        Map<String, Object> projectManifest = new LinkedHashMap<>();
        String prefix = app.kind == ClasspathEntry.Kind.EMBEDDED ? "" : app.location + "!/";

        Map<String, byte[]> files = readEntry(app);
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            String name = f.getKey();
            String location = prefix + name;
            if (name.endsWith(".z")) {
                String text = stripShadowedClasses(new String(f.getValue(), StandardCharsets.UTF_8), app, index);
                Ast.Program parsed = Parser.parse(text);
                if (parsed.classes.isEmpty()) continue;
                String hash = sha256(f.getValue());
                for (Ast.ClassDecl c : parsed.classes) {
                    String full = c.qualifiedName();
                    ClassSource src = new ClassSource(full, app.origin, app.readonly,
                            hash, text, null, app);
                    addSource(all, src, true, overrides, shadowed, location);
                }
                if (!sourceTexts.contains(text)) {
                    sourceTexts.add(text);
                    sourceNames.add(location);
                }
            } else if (name.endsWith(".zbc")) {
                ZbcLibrary lib = ZbcLibrary.loadBytes(f.getValue());
                String hash = sha256(f.getValue());
                for (Map.Entry<String, Bytecode.ClassCode> c : lib.classes().entrySet()) {
                    if (!wins(c.getKey(), app, index)) continue;
                    ClassSource src = new ClassSource(c.getKey(), app.origin, app.readonly,
                            hash, null, c.getValue(), app);
                    addSource(all, src, true, overrides, shadowed, location);
                }
            }
        }
        readProjectManifest(files, prefix, projectManifest);
        for (ClassSource src : all.values()) {
            if (src.code != null) libraries.put(src.fullName, src.code);
        }
        return new LoadUnit(all, ZbcLibrary.of(libraries),
                sourceTexts, sourceNames, overrides, shadowed, projectManifest);
    }

    /** 建立包路径唯一索引：只保留定位元数据，不保留 AST / 字节码。 */
    public ClassIndex index(Classpath cp) throws IOException {
        if (cp == null || cp.entries().isEmpty()) throw new IOException("类路径为空");
        Map<String, ClassIndex.Ref> refs = new LinkedHashMap<>();
        List<String> shadowed = new ArrayList<>();
        for (ClasspathEntry entry : cp.byPriority()) {
            for (Map.Entry<String, byte[]> f : readEntry(entry).entrySet()) {
                String name = f.getKey();
                if (!name.endsWith(".z") && !name.endsWith(".zbc")) continue;
                String hash = sha256(f.getValue());
                Map<String, ?> names = namesOf(name, f.getValue());
                for (String full : names.keySet()) {
                    ClassIndex.Ref ref = new ClassIndex.Ref(full, entry, name, hash);
                    ClassIndex.Ref prev = refs.get(full);
                    if (prev == null) {
                        refs.put(full, ref);
                    } else if (prev.from.origin.priority() == entry.origin.priority()) {
                        if (cp.failOnDuplicate()) {
                            throw new IOException("类路径冲突: 类 " + full
                                    + " 同时来自 " + prev.from.location + "!/" + prev.file
                                    + " 与 " + entry.location + "!/" + name);
                        }
                        refs.put(full, ref);
                        shadowed.add(full + ": " + prev.from.location + " -> " + entry.location);
                    } else {
                        // 高优先级已占位，低优先级被遮蔽
                        shadowed.add(full + ": " + entry.origin + "(" + entry.location
                                + ") 被 " + prev.from.origin + "(" + prev.from.location + ") 遮蔽");
                    }
                }
            }
        }
        return new ClassIndex(refs, shadowed);
    }

    /** 按索引解析单个类；未索引返回 null。 */
    public ClassSource resolve(ClassIndex index, String fullName) throws IOException {
        if (index == null || fullName == null || fullName.isEmpty()) return null;
        ClassIndex.Ref ref = index.get(fullName);
        if (ref == null) return null;
        Map<String, byte[]> files = readEntry(ref.from);
        byte[] data = files.get(ref.file);
        if (data == null) return null;
        if (ref.file.endsWith(".z")) {
            String text = new String(data, StandardCharsets.UTF_8);
            for (Ast.ClassDecl c : Parser.parse(text).classes) {
                if (c.qualifiedName().equals(fullName)) {
                    return new ClassSource(fullName, ref.from.origin, ref.from.readonly,
                            ref.sourceHash, text, null, ref.from);
                }
            }
        } else if (ref.file.endsWith(".zbc")) {
            for (Map.Entry<String, Bytecode.ClassCode> c
                    : ZbcLibrary.loadBytes(data).classes().entrySet()) {
                if (c.getKey().equals(fullName)) {
                    return new ClassSource(fullName, ref.from.origin, ref.from.readonly,
                            ref.sourceHash, null, c.getValue(), ref.from);
                }
            }
        }
        return null;
    }

    /** 按类路径解析单个类（兼容入口，先建索引再解析）。 */
    public ClassSource resolve(Classpath cp, String fullName) throws IOException {
        return resolve(index(cp), fullName);
    }

    private static boolean wins(String full, ClasspathEntry app, ClassIndex index) {
        if (index == null) return true;
        ClassIndex.Ref ref = index.get(full);
        return ref != null && ref.from.origin == app.origin
                && ref.from.location.equals(app.location);
    }

    /** 从 app 源码中剥离被标准类/扩展类遮蔽的类声明，保留包、import 与主函数。 */
    private static String stripShadowedClasses(String text, ClasspathEntry app, ClassIndex index) {
        if (index == null) return text;
        return stripClasses(text, full -> !wins(full, app, index));
    }

    /** 从源码文本中剥离指定类声明，保留包、import 与顶层函数。 */
    public static String stripClasses(String text, java.util.function.Predicate<String> shouldStrip) {
        if (text == null || shouldStrip == null) return text;
        Matcher pkg = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;").matcher(text);
        String packageName = pkg.find() ? pkg.group(1) : "";
        Matcher decl = Pattern.compile(
                "(?m)^[ \\t]*(?:(?:public|private|protected|abstract|final|static)\\s+)*class\\s+([A-Za-z_][\\w$]*)")
                .matcher(text);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        while (decl.find()) {
            int open = text.indexOf('{', decl.end());
            if (open < 0) break;
            int close = matchingBrace(text, open);
            if (close < 0) break;
            String simple = decl.group(1);
            String full = packageName.isEmpty() ? simple : packageName + "." + simple;
            if (shouldStrip.test(full)) {
                out.append(text, cursor, decl.start());
                cursor = close + 1;
            }
        }
        out.append(text, cursor, text.length());
        return out.toString();
    }

    private static int matchingBrace(String text, int open) {
        int depth = 0;
        boolean inString = false, inChar = false, inLine = false, inBlock = false;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            char next = i + 1 < text.length() ? text.charAt(i + 1) : 0;
            if (inLine) {
                if (c == '\n') inLine = false;
                continue;
            }
            if (inBlock) {
                if (c == '*' && next == '/') { inBlock = false; i++; }
                continue;
            }
            if (inString) {
                if (c == '\\') { i++; continue; }
                if (c == '"') inString = false;
                continue;
            }
            if (inChar) {
                if (c == '\\') { i++; continue; }
                if (c == '\'') inChar = false;
                continue;
            }
            if (c == '/' && next == '/') { inLine = true; i++; continue; }
            if (c == '/' && next == '*') { inBlock = true; i++; continue; }
            if (c == '"') { inString = true; continue; }
            if (c == '\'') { inChar = true; continue; }
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static Map<String, ?> namesOf(String name, byte[] data) throws IOException {
        if (name.endsWith(".z")) {
            Ast.Program parsed = Parser.parse(new String(data, StandardCharsets.UTF_8));
            Map<String, String> map = new LinkedHashMap<>();
            for (Ast.ClassDecl c : parsed.classes) map.put(c.qualifiedName(), "");
            return map;
        }
        return ZbcLibrary.loadBytes(data).classes();
    }

    private static ZbcManifest readManifest(Map<String, byte[]> files, String prefix) throws IOException {
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            String name = f.getKey();
            if ("zlib.json".equals(name) || name.endsWith("/zlib.json")) {
                return ZbcManifest.parse(new String(f.getValue(), StandardCharsets.UTF_8));
            }
        }
        return null;
    }

    private static void readProjectManifest(Map<String, byte[]> files, String prefix,
                                            Map<String, Object> out) throws IOException {
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            String name = f.getKey();
            if ("project.manifest".equals(name) || name.endsWith("/project.manifest")) {
                out.putAll(parseProjectManifest(f.getValue(), prefix + name));
            }
        }
    }

    private static void addSource(Map<String, ClassSource> all, ClassSource src,
                                  boolean failOnDuplicate, List<String> overrides,
                                  List<String> shadowed, String location) throws IOException {
        ClassSource prev = all.get(src.fullName);
        if (prev == null) {
            all.put(src.fullName, src);
            return;
        }
        if (prev.from.origin.priority() != src.from.origin.priority()) {
            // 高优先级先占位，低优先级被遮蔽
            shadowed.add(src.fullName + ": " + src.from.origin + "(" + src.from.location
                    + ") 被 " + prev.from.origin + "(" + prev.from.location + ") 遮蔽");
            return;
        }
        if (failOnDuplicate) {
            throw new IOException("类路径冲突: 类 " + src.fullName
                    + " 同时来自 " + prev.from.location + " 与 " + src.from.location
                    + "（" + location + "）");
        }
        overrides.add(src.fullName + ": " + prev.from.location + " -> " + src.from.location);
        all.put(src.fullName, src);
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
