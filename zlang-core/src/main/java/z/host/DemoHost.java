package z.host;

import z.compiler.ZbcLibrary;
import z.db.data.store.Json;
import z.host.SourceClasses;
import z.host.ZHost;
import z.shell.ShellRouter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Web 演示服务：每个会话持有一个独立的 ZHost（源码引擎 + SQL 数据面板），
 * 会话之间用 sessionId 隔离，避免并发请求互相污染。
 */
public class DemoHost {
    /** 只允许前端加载白名单目录，避免把任意服务器路径暴露给演示接口。 */
    private static final Map<String, String> DEMO_DIRS = new LinkedHashMap<>();
    static {
        DEMO_DIRS.put("v2-directory", "examples/v2/directory-demo");
        DEMO_DIRS.put("dynamic-render", "demos/dynamic-render");
    }

    /** 工作目录浏览时忽略的构建/工具目录，避免把依赖和产物暴露给演示接口。 */
    private static final Set<String> WORKSPACE_EXCLUDED_DIRS = new HashSet<>(Arrays.asList(
            ".git", ".idea", ".workbuddy", ".mvn", "target", "build", "node_modules", ".zrun"));

    private static final Pattern CLASS_PATTERN = Pattern.compile("\\bclass\\s+([A-Za-z_$][\\w$]*)");
    private static final Pattern NEW_PATTERN = Pattern.compile("\\bnew\\s+([A-Za-z_$][\\w$]*)\\s*\\(");
    private static final Pattern MAIN_PATTERN = Pattern.compile(
            "\\b(?:public\\s+)?static\\s+void\\s+main\\s*\\(\\s*\\)");

    private final ConcurrentHashMap<String, ZHost> sessions = new ConcurrentHashMap<>();
    /** 仅保存仍存活的常驻服务进程；一次性运行结束后立即移除，不占内存。 */
    private final ConcurrentHashMap<String, ZRunProcess> runningProcesses = new ConcurrentHashMap<>();
    private final AtomicLong runIds = new AtomicLong(1);

    private ZHost host(String sessionId) {
        String id = sessionId == null || sessionId.trim().isEmpty() ? "default" : sessionId;
        return sessions.computeIfAbsent(id, key -> {
            try {
                Path dir = Files.createTempDirectory("zlang-web-" + key.replaceAll("[^A-Za-z0-9_-]", "_") + "-");
                return new ZHost(dir);
            } catch (Exception e) {
                throw new IllegalStateException("创建 Z 运行目录失败", e);
            }
        });
    }

    public String newSession() {
        String id = UUID.randomUUID().toString().substring(0, 8);
        host(id);
        return id;
    }

    public Map<String, Object> runSource(String sessionId, String source) {
        ZHost h = host(sessionId);
        Map<String, Object> result = h.execute(source == null ? "" : source);
        return result;
    }

    /** 加载白名单示例目录并运行 main，返回真实加载的文件列表与执行结果。 */
    public Map<String, Object> runDirectory(String sessionId, String dirId) throws Exception {
        Path dir = demoDir(dirId);
        ZHost h = host(sessionId);
        Map<String, Object> loaded = h.loadDirectory(dir);
        Map<String, Object> executed = h.run();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", dirId);
        out.put("title", dirName(dirId));
        out.put("directory", dir.toAbsolutePath().normalize().toString());
        out.put("loaded", loaded);
        out.put("result", executed);
        return out;
    }

    /** 可挂载的已编译类库（白名单，避免把任意服务器路径暴露给演示接口）。 */
    private static final Map<String, String> LIB_DIRS = new LinkedHashMap<>();
    static {
        LIB_DIRS.put("stdlib", "build/stdlib/lib");
    }

    /** 类库信息：路径、清单版本与导出类清单。 */
    public Map<String, Object> libraryInfo() {
        List<Map<String, Object>> libs = new ArrayList<>();
        for (Map.Entry<String, String> e : LIB_DIRS.entrySet()) {
            Path dir = projectRoot().resolve(e.getValue()).toAbsolutePath().normalize();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", e.getKey());
            item.put("path", dir.toString());
            item.put("exists", Files.isDirectory(dir));
            if (Files.isDirectory(dir)) {
                try {
                    ZbcLibrary library = ZbcLibrary.loadPath(dir);
                    item.put("name", library.manifest().name);
                    item.put("version", library.manifest().version);
                    item.put("classes", new ArrayList<>(library.classes().keySet()));
                } catch (Exception ex) {
                    item.put("error", describe(ex));
                }
            }
            libs.add(item);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("libraries", libs);
        return out;
    }

    /** 为会话挂载白名单类库并重新加载已载入源码。 */
    public Map<String, Object> loadLibrary(String sessionId, String id) throws Exception {
        String rel = LIB_DIRS.get(id);
        if (rel == null) throw new IllegalArgumentException("未知类库: " + id);
        Path dir = projectRoot().resolve(rel).toAbsolutePath().normalize();
        if (!Files.isDirectory(dir)) throw new IOException("类库未构建，请先运行 bash stdlib/build.sh: " + dir);
        return host(sessionId).loadLibrary(dir);
    }

    /** 前端下拉框可用的示例目录清单。 */
    public List<Map<String, Object>> directories() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, String> e : DEMO_DIRS.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", e.getKey());
            item.put("title", demoTitle(e.getKey()));
            item.put("path", e.getValue());
            item.put("mainClass", mainClassOf(e.getValue()));
            list.add(item);
        }
        return list;
    }

    /**
     * 「代码」页签的数据源：白名单目录下的 .z 文件清单（含文件内容），
     * 前端可据此选择整个目录或单个文件，既能查看源码也能触发建类。
     */
    public List<Map<String, Object>> sourceBrowser() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, String> e : DEMO_DIRS.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", e.getKey());
            item.put("title", demoTitle(e.getKey()));
            item.put("path", e.getValue());
            item.put("mainClass", mainClassOf(e.getValue()));
            List<Map<String, Object>> files = new ArrayList<>();
            Path dir = projectRoot().resolve(e.getValue()).toAbsolutePath().normalize();
            if (Files.isDirectory(dir)) {
                try (Stream<Path> stream = Files.walk(dir)) {
                    List<Path> paths = stream.filter(Files::isRegularFile)
                            .filter(p -> p.toString().endsWith(".z"))
                            .sorted(Comparator.comparing(Path::toString))
                            .collect(Collectors.toList());
                    for (Path path : paths) {
                        Map<String, Object> f = new LinkedHashMap<>();
                        f.put("name", dir.relativize(path).toString().replace('\\', '/'));
                        f.put("size", Files.size(path));
                        f.put("content", readSource(path));
                        files.add(f);
                    }
                } catch (Exception ignored) {
                    // 演示目录读取失败时仍返回目录项，文件内容为空。
                }
            }
            item.put("files", files);
            list.add(item);
        }
        return list;
    }

    /**
     * 「代码」页签：只按完整类定义加载。源文件中的每个 class 块经
     * SQL CREATE OR REPLACE CLASS ... FROM SOURCE 注册到运行态 Catalog；
     * 不补 main、不执行入口、不调用任何顶层函数（不做方法级运行）。
     */
    public Map<String, Object> createClassesFromSource(String sessionId, String dirId, String file) throws Exception {
        return createClassesUnder(sessionId, demoDir(dirId), dirId, file);
    }

    /**
     * 「代码」页签的工作目录版本：dirPath 是相对项目根的安全路径，可以是目录或单个 .z 文件。
     * 与白名单示例走完全相同的底层类加载逻辑，不做函数级运行。
     */
    public Map<String, Object> createClassesFromWorkspace(String sessionId, String dirPath, String file) throws Exception {
        Path target = workspacePath(dirPath);
        if (Files.isRegularFile(target)) {
            if (!target.toString().endsWith(".z")) throw new IllegalArgumentException("工作目录文件必须是 .z 源码: " + dirPath);
            return createClassesUnder(sessionId, target.getParent(), dirPath, target.getFileName().toString());
        }
        if (!Files.isDirectory(target)) throw new IllegalArgumentException("工作目录路径不存在: " + dirPath);
        return createClassesUnder(sessionId, target, dirPath, file);
    }

    /** 把目录下的完整 class 块注册到运行态；dirLabel 只用于日志与回显。 */
    private Map<String, Object> createClassesUnder(String sessionId, Path dir, String dirLabel, String file) throws Exception {
        List<Path> selected = new ArrayList<>();
        if (file != null && !file.trim().isEmpty()) {
            Path single = dir.resolve(file).normalize();
            Path base = dir.toAbsolutePath().normalize();
            if (!single.toAbsolutePath().normalize().startsWith(base) || !Files.isRegularFile(single)) {
                throw new IllegalArgumentException("文件不在指定目录内: " + file);
            }
            selected.add(single);
        } else {
            try (Stream<Path> stream = Files.walk(dir)) {
                selected.addAll(stream.filter(Files::isRegularFile)
                        .filter(p -> p.toString().endsWith(".z"))
                        .sorted(Comparator.comparing(Path::toString))
                        .collect(Collectors.toList()));
            }
        }
        if (selected.isEmpty()) throw new IllegalArgumentException("目录中没有 .z 源码文件");

        StringBuilder combined = new StringBuilder();
        List<Map<String, Object>> files = new ArrayList<>();
        for (Path path : selected) {
            String content = readSource(path);
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("name", dir.relativize(path).toString().replace('\\', '/'));
            f.put("content", content);
            files.add(f);
            combined.append(content).append('\n');
        }

        ZHost h = host(sessionId);
        boolean wholeDir = file == null || file.trim().isEmpty();
        List<Map<String, Object>> created = new ArrayList<>();
        int registered = 0;
        for (Map.Entry<String, String> entry : SourceClasses.extract(combined.toString()).entrySet()) {
            String name = entry.getKey();
            String sql = "CREATE OR REPLACE CLASS " + name + " FROM SOURCE $$" + entry.getValue() + "$$;";
            List<Map<String, Object>> results = h.sql(sql);
            boolean ok = true;
            for (Map<String, Object> r : results) {
                if (!Boolean.TRUE.equals(r.get("ok"))) ok = false;
            }
            if (ok) registered++;
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("class", name);
            c.put("sql", sql);
            c.put("results", results);
            c.put("ok", ok);
            created.add(c);
        }
        String fileNames = files.stream().map(f -> String.valueOf(f.get("name")))
                .collect(Collectors.joining(", "));
        String classNames = created.stream().map(c -> String.valueOf(c.get("class")))
                .collect(Collectors.joining(", "));
        String scope = wholeDir ? "（整个目录）" : " / " + file;
        String head = "目录: " + dirLabel + scope + "\n加载文件: " + fileNames + "\n";
        boolean allOk = registered > 0 && registered == created.size();
        String summary;
        if (created.isEmpty()) {
            summary = head + "未发现完整 class 定义；仅按类加载，未执行入口或顶层函数。";
        } else {
            summary = head + "注册类: " + classNames + "\n"
                    + (allOk ? "[OK] " : "[ERR] ") + registered + "/" + created.size()
                    + " 个完整类已注册（仅类加载，不运行 main / 顶层函数）";
        }
        h.logSql("[代码页] 完整类加载 " + dirLabel, allOk, summary);

        Map<String, Object> loaded = new LinkedHashMap<>();
        loaded.put("mode", "class-only");
        loaded.put("files", fileNames);
        loaded.put("classes", created.size());
        loaded.put("note", "仅注册完整类定义，不执行 main 或顶层函数");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dir", dirLabel);
        out.put("file", wholeDir ? null : file);
        out.put("files", files);
        out.put("loaded", loaded);
        out.put("created", created);
        out.put("message", summary);
        return out;
    }

    /**
     * 工作目录树：列出项目根下的直接子目录和各级 .z 文件（含内容），
     * 供代码页选择目录或单文件。始终限制在项目根内并跳过构建/工具目录。
     */
    public Map<String, Object> workspaceTree() {
        Path root = projectRoot().toAbsolutePath().normalize();
        List<Map<String, Object>> dirs = new ArrayList<>();
        List<Map<String, Object>> files = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(root)) {
            List<Path> paths = stream.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".z"))
                    .filter(p -> !excludedByParent(root, p))
                    .sorted(Comparator.comparing(Path::toString))
                    .collect(Collectors.toList());
            Set<String> seenDirs = new HashSet<>();
            for (Path path : paths) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("path", relativeToRoot(root, path));
                f.put("size", Files.size(path));
                String content = readSource(path);
                f.put("content", content);
                f.put("className", firstClassName(content));
                files.add(f);
                Path parent = path.getParent();
                while (parent != null && !parent.equals(root) && parent.startsWith(root)) {
                    String rel = relativeToRoot(root, parent);
                    if (seenDirs.add(rel)) {
                        Map<String, Object> d = new LinkedHashMap<>();
                        d.put("path", rel);
                        dirs.add(d);
                    }
                    parent = parent.getParent();
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("读取工作目录失败", e);
        }
        dirs.sort(Comparator.comparing(d -> String.valueOf(d.get("path"))));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("root", root.toString());
        out.put("directories", dirs);
        out.put("files", files);
        return out;
    }

    /**
     * 运行主类候选：工作目录下全部 .z 文件，逐个带真实入口信息。
     * 有 main() 的文件可直接运行；没有 main() 的文件会指向同目录唯一的入口文件，
     * 仍然作为可选源码参与加载，但不会伪造类名或补 main。
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> workspaceRunTargets() {
        Map<String, Object> tree = workspaceTree();
        List<Map<String, Object>> files = (List<Map<String, Object>>) tree.get("files");
        List<Map<String, Object>> targets = new ArrayList<>();
        for (Map<String, Object> file : files) {
            String path = String.valueOf(file.get("path"));
            String content = file.get("content") == null ? "" : String.valueOf(file.get("content"));
            boolean hasMain = MAIN_PATTERN.matcher(content).find();
            String entry = hasMain ? path : findEntryInDir(files, parentPath(path));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", path);
            item.put("path", path);
            item.put("dir", parentPath(path));
            item.put("hasMain", hasMain);
            item.put("entry", entry);
            item.put("mainClass", mainClassOfSource(content));
            item.put("className", firstClassName(content));
            item.put("runnable", entry != null);
            String name = hasMain && item.get("mainClass") != null
                    ? String.valueOf(item.get("mainClass")) : String.valueOf(item.get("className"));
            item.put("label", name == null || name.trim().isEmpty() ? baseName(path) : name);
            item.put("title", path + (hasMain ? " · main()"
                    : (entry == null ? " · 无 main()" : " · 入口 " + entry)));
            targets.add(item);
        }
        targets.sort((a, b) -> {
            int pa = runPriority(a);
            int pb = runPriority(b);
            if (pa != pb) return Integer.compare(pa, pb);
            return String.valueOf(a.get("path")).compareTo(String.valueOf(b.get("path")));
        });
        return targets;
    }

    /** 默认演示为多类实时对象示例；其余按「可运行优先 + 路径」排序。 */
    private static int runPriority(Map<String, Object> target) {
        String path = String.valueOf(target.get("path"));
        if ("demos/live-graph/main.z".equals(path)) return 0;
        if ("examples/v2/directory-demo/main.z".equals(path)) return 1;
        if ("demos/dynamic-render/main.z".equals(path)) return 2;
        return Boolean.TRUE.equals(target.get("runnable")) ? 3 : 4;
    }

    /** 文件里首个声明的类名，供选择器只显示类名。 */
    private static String firstClassName(String content) {
        if (content == null) return null;
        Matcher m = CLASS_PATTERN.matcher(content);
        return m.find() ? m.group(1) : null;
    }

    private static String baseName(String path) {
        int slash = path == null ? -1 : path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    private static String parentPath(String relPath) {
        int slash = relPath.lastIndexOf('/');
        return slash < 0 ? "" : relPath.substring(0, slash);
    }

    @SuppressWarnings("unchecked")
    private static String findEntryInDir(List<Map<String, Object>> files, String dir) {
        List<String> candidates = new ArrayList<>();
        for (Map<String, Object> file : files) {
            String path = String.valueOf(file.get("path"));
            if (!dir.equals(parentPath(path))) continue;
            String content = file.get("content") == null ? "" : String.valueOf(file.get("content"));
            if (MAIN_PATTERN.matcher(content).find()) candidates.add(path);
        }
        if (candidates.isEmpty()) return null;
        for (String candidate : candidates) {
            if ("main.z".equals(candidate) || candidate.endsWith("/main.z")) return candidate;
        }
        Collections.sort(candidates);
        return candidates.get(0);
    }

    /** 真实主类：优先取 main 中 new 出的类，否则取文件里第一个声明的类。 */
    private static String mainClassOfSource(String content) {
        Matcher constructed = NEW_PATTERN.matcher(content);
        if (constructed.find()) return constructed.group(1);
        Matcher declared = CLASS_PATTERN.matcher(content);
        return declared.find() ? declared.group(1) : null;
    }

    /** 运行项目 / 主类：启动独立 JVM 进程运行真实 main；没有 main 时直接结束。 */
    public Map<String, Object> runWorkspaceFile(String sessionId, String path) {
        return runWorkspaceOnce(sessionId, path, null);
    }

    /** 运行编辑器当前源码：以编辑器内容作为入口，叠加同目录其他源码的类定义。 */
    public Map<String, Object> runEditorSource(String sessionId, String path, String source) {
        return runWorkspaceOnce(sessionId, path, source);
    }

    /**
     * 合并入口 .z 与同目录非 main 依赖，交给独立 JVM 进程执行。
     * 会话不承载程序运行态：线程结束后进程自然退出，只有常驻服务才保留进程句柄。
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> runWorkspaceOnce(String sessionId, String path, String editorSource) {
        Path target = workspacePath(path);
        if (!Files.isRegularFile(target) || !path.endsWith(".z")) {
            throw new IllegalArgumentException("不是 .z 源码文件: " + path);
        }
        Map<String, Object> tree = workspaceTree();
        List<Map<String, Object>> files = (List<Map<String, Object>>) tree.get("files");
        String rel = relativeToRoot(projectRoot().toAbsolutePath().normalize(), target);
        String dir = parentPath(rel);
        String entry = null;
        String entryContent = null;
        if (editorSource != null && !editorSource.trim().isEmpty()) {
            entry = rel;
            entryContent = editorSource;
        } else {
            for (Map<String, Object> file : files) {
                String candidate = String.valueOf(file.get("path"));
                if (!rel.equals(candidate)) continue;
                String content = file.get("content") == null ? "" : String.valueOf(file.get("content"));
                if (MAIN_PATTERN.matcher(content).find()) {
                    entry = rel;
                    entryContent = content;
                }
                break;
            }
            if (entry == null) {
                for (Map<String, Object> file : files) {
                    String candidate = String.valueOf(file.get("path"));
                    if (!dir.equals(parentPath(candidate))) continue;
                    String content = file.get("content") == null ? "" : String.valueOf(file.get("content"));
                    if (!MAIN_PATTERN.matcher(content).find()) continue;
                    entry = candidate;
                    entryContent = content;
                    if ("main.z".equals(candidate) || candidate.endsWith("/main.z")) break;
                }
            }
        }

        List<String> dependencies = new ArrayList<>();
        for (Map<String, Object> file : files) {
            String candidate = String.valueOf(file.get("path"));
            if (!dir.equals(parentPath(candidate))) continue;
            if (entry != null && entry.equals(candidate)) continue;
            if (editorSource != null && rel.equals(candidate)) continue;
            String content = file.get("content") == null ? "" : String.valueOf(file.get("content"));
            if (MAIN_PATTERN.matcher(content).find()) continue;
            dependencies.add(candidate);
        }
        Collections.sort(dependencies);
        List<String> selected = new ArrayList<>();
        selected.add(entry == null ? rel : entry);
        selected.addAll(dependencies);

        StringBuilder combined = new StringBuilder();
        for (String file : selected) {
            try {
                boolean edited = file.equals(rel) && editorSource != null;
                String content = edited ? editorSource : readSource(workspacePath(file));
                combined.append("// ===== ").append(file).append(edited ? "（编辑器内容）" : "")
                        .append(" =====\n").append(content).append('\n');
            } catch (Exception e) {
                throw new IllegalStateException("读取源码失败: " + file, e);
            }
        }

        boolean hasMain = entryContent != null && MAIN_PATTERN.matcher(entryContent).find();
        String mainClass = hasMain ? mainClassOfSource(entryContent) : null;
        Map<String, Object> process = hasMain
                ? launchProcess(rel, mainClass, combined.toString())
                : new LinkedHashMap<>();
        ZHost h = host(sessionId);
        String message;
        if (!hasMain) {
            message = "运行 " + rel + " · 未发现 main() 入口，未启动进程，运行结束";
        } else if (Boolean.TRUE.equals(process.get("running"))) {
            message = "运行 " + rel + " · 主类 " + (mainClass == null ? "main()" : mainClass)
                    + " · 常驻服务进程已启动（可停止）";
        } else {
            message = "运行 " + rel + " · 主类 " + (mainClass == null ? "main()" : mainClass)
                    + " · 独立进程已退出（码 " + process.get("exitCode") + "）";
        }
        // 独立进程真实 stdout 落到运行日志，让程序输出与退出信息一并可见
        List<?> lines = (List<?>) process.getOrDefault("output", Collections.emptyList());
        int logged = 0;
        for (Object line : lines) {
            String text = String.valueOf(line);
            if (text.startsWith("[加载]")) continue;
            if (logged++ >= 60) { h.log("run", "… 输出已截断"); break; }
            h.log("run", text);
        }
        h.log("run", message);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", rel);
        out.put("entry", entry);
        out.put("mainClass", mainClass);
        out.put("ran", hasMain);
        out.put("files", selected);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("output", process.getOrDefault("output", new ArrayList<String>()));
        result.put("skipped", !hasMain);
        out.put("result", result);
        out.put("process", process);
        out.put("message", message);
        return out;
    }

    /** 启动独立 JVM；进程自然退出则不登记，常驻服务则登记供停止。 */
    private Map<String, Object> launchProcess(String path, String mainClass, String source) {
        String id = "run-" + runIds.getAndIncrement();
        try {
            ZRunProcess run = ZRunProcess.start(id, path, mainClass, source, projectRoot());
            Map<String, Object> snapshot = run.snapshot();
            if (run.isRunning()) runningProcesses.put(id, run);
            return snapshot;
        } catch (Exception e) {
            throw new IllegalStateException("启动独立运行进程失败: " + describe(e), e);
        }
    }

    /** 停止常驻服务进程。 */
    public Map<String, Object> stopProcess(String id) {
        ZRunProcess run = runningProcesses.remove(id);
        if (run == null) {
            Map<String, Object> missing = new LinkedHashMap<>();
            missing.put("id", id);
            missing.put("running", false);
            missing.put("error", "进程不存在或已退出");
            return missing;
        }
        run.stop();
        return run.snapshot();
    }

    /** 启动纯交互式进程：没有主类程序，全局变量跨命令保留，停止或关闭窗口即退出。 */
    public Map<String, Object> startInteractiveSession(String sessionId) {
        String id = "repl-" + runIds.getAndIncrement();
        try {
            ZRunProcess run = ZRunProcess.startInteractive(id, projectRoot());
            runningProcesses.put(id, run);
            Map<String, Object> snapshot = run.snapshot();
            host(sessionId).log("run", "纯交互进程已启动 · PID " + snapshot.get("pid")
                    + " · 全局变量跨命令保留，可发送交互命令或停止");
            return snapshot;
        } catch (Exception e) {
            throw new IllegalStateException("启动纯交互进程失败: " + describe(e), e);
        }
    }

    /** 向存活的常驻服务进程发送交互式 Z/SQL 命令。 */
    public Map<String, Object> sendCommand(String id, String command) {
        ZRunProcess run = runningProcesses.get(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        if (run == null || !run.isRunning()) {
            out.put("sent", false);
            out.put("error", "进程不存在或已退出");
            return out;
        }
        out.put("sent", run.send(command));
        return out;
    }

    /** 当前仍存活的常驻服务进程列表（一次性运行不会出现在这里）。 */
    public List<Map<String, Object>> activeProcesses() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (ZRunProcess run : runningProcesses.values()) {
            if (run.isRunning()) list.add(run.snapshot());
            else runningProcesses.remove(run.id());
        }
        return list;
    }

    /** 读取工作目录下某个 .z 文件的内容（安全路径）。 */
    public Map<String, Object> workspaceFile(String relPath) {
        Path path = workspacePath(relPath);
        if (!Files.isRegularFile(path) || !path.toString().endsWith(".z")) {
            throw new IllegalArgumentException("不是 .z 源码文件: " + relPath);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", relPath);
        try {
            out.put("content", readSource(path));
        } catch (Exception e) {
            throw new IllegalStateException("读取源码失败", e);
        }
        return out;
    }

    /** 把相对项目根的路径解析为绝对路径，拒绝 .. 越界。 */
    private static Path workspacePath(String relPath) {
        Path root = projectRoot().toAbsolutePath().normalize();
        if (relPath == null || relPath.trim().isEmpty()) return root;
        Path target = root.resolve(relPath).normalize();
        if (!target.startsWith(root) || excludedByParent(root, target)) {
            throw new IllegalArgumentException("路径超出工作目录: " + relPath);
        }
        return target;
    }

    private static boolean excludedByParent(Path root, Path target) {
        Path cur = target;
        while (cur != null && !cur.equals(root) && cur.startsWith(root)) {
            String name = cur.getFileName().toString();
            if (WORKSPACE_EXCLUDED_DIRS.contains(name)) return true;
            if (name.startsWith(".")) return true;
            cur = cur.getParent();
        }
        return false;
    }

    private static String relativeToRoot(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private static String readSource(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static String describe(Throwable t) {
        return t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
    }

    public Map<String, Object> invoke(String sessionId, String source, String function, List<Object> args) {
        ZHost h = host(sessionId);
        if (source != null && !source.trim().isEmpty()) h.load(source);
        return h.invoke(function, args);
    }

    public List<Map<String, Object>> sql(String sessionId, String sql) {
        return host(sessionId).sql(sql == null ? "" : sql);
    }

    /** 统一 shell 输入：SQL 走数据面板结果集，Z 走会话缓冲输出行。 */
    public Map<String, Object> shell(String sessionId, String input) {
        String text = input == null ? "" : input.trim();
        ShellRouter.Kind kind = ShellRouter.classify(text);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("kind", kind.name());
        if (kind == ShellRouter.Kind.SQL) {
            result.put("results", host(sessionId).sql(text));
        } else if (kind == ShellRouter.Kind.Z) {
            result.putAll(host(sessionId).shell(text));
        } else {
            result.put("output", new ArrayList<String>());
            result.put("active", kind != ShellRouter.Kind.EXIT);
        }
        return result;
    }

    public Map<String, Object> status(String sessionId) {
        ZHost session = host(sessionId);
        Map<String, Object> snapshot = session.runtimeSnapshot();
        snapshot.put("variables", session.shellVariables());
        snapshot.put("processes", activeProcesses());
        return snapshot;
    }

    /** 智能补全：内嵌标准类库类名/成员 + 当前会话运行态类、字段、方法、OID + 关键字。 */
    public List<Map<String, Object>> completions(String sessionId, String prefix, String line) {
        String p = prefix == null ? "" : prefix.trim();
        String ctx = line == null ? "" : line;
        int dot = ctx.lastIndexOf('.');
        boolean memberHint = dot >= 0 && dot > ctx.lastIndexOf(' ');
        String receiver = memberHint ? ctx.substring(0, dot).trim() : "";
        // 变量 receiver 按全局环境声明类型精确提示成员，避免按类名后缀误匹配
        String varType = null;
        if (memberHint) {
            String decl = host(sessionId).shellVariables().get(receiver);
            if (decl != null && decl.contains(" = ")) varType = decl.substring(0, decl.indexOf(" = ")).trim();
        }
        List<Map<String, Object>> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        // 1) 内嵌标准库：全限定类名 + 方法/字段（按 receiver 过滤）
        try {
            ZbcLibrary std = ZbcLibrary.standard();
            for (Map.Entry<String, z.compiler.Bytecode.ClassCode> e : std.classes().entrySet()) {
                String full = e.getKey();
                String simple = full.substring(full.lastIndexOf('.') + 1);
                if (!memberHint) {
                    addHint(items, seen, full, "标准类", "z.stdlib", p);
                    if (simple.startsWith(p)) addHint(items, seen, simple, "标准类", full, p);
                }
                if (memberHint && p.length() > 1 && full.startsWith(p)) {
                    addHint(items, seen, full, "标准类", "z.stdlib", p);
                }
                boolean typeMatch = varType != null
                        ? (full.equals(varType) || simple.equals(varType))
                        : (simple.equals(receiver) || full.equals(receiver) || full.endsWith("." + receiver));
                if (memberHint && typeMatch) {
                    z.compiler.Bytecode.ClassCode code = e.getValue();
                    for (z.compiler.Bytecode.MethodCode m : code.methods.values()) {
                        addHint(items, seen, m.name, "标准方法", full, "");
                    }
                    for (z.compiler.Bytecode.FieldCode f : code.fields) {
                        addHint(items, seen, f.name, "标准字段", full, "");
                    }
                    for (z.compiler.Bytecode.FieldCode f : code.staticFields) {
                        addHint(items, seen, f.name, "标准字段", full, "");
                    }
                }
            }
        } catch (IOException ignored) {
            // 内嵌标准库不可用时仍返回运行态与关键字提示
        }

        // 2) 当前会话运行态：类、字段、方法、OID
        Map<String, Object> sqlEngine = status(sessionId);
        @SuppressWarnings("unchecked")
        Map<String, Object> rt = (Map<String, Object>) sqlEngine.getOrDefault("sqlEngine", new LinkedHashMap<>());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> classes = (List<Map<String, Object>>) rt.getOrDefault("classes", new ArrayList<>());
        for (Map<String, Object> c : classes) {
            String name = String.valueOf(c.getOrDefault("name", ""));
            if (!memberHint) {
                addHint(items, seen, name, "运行类", "v" + c.getOrDefault("version", 0), p);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> objs = (List<Map<String, Object>>) c.getOrDefault("objects", new ArrayList<>());
                for (Map<String, Object> o : objs) {
                    Object oid = o.get("oid") != null ? o.get("oid") : o.get("id");
                    if (oid != null) addHint(items, seen, "@" + String.valueOf(oid).replaceFirst("^@", ""), "对象", name, p);
                }
            } else if (name.equals(receiver) || (varType != null && name.equals(varType))) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> fields = (List<Map<String, Object>>) c.getOrDefault("fields", new ArrayList<>());
                for (Map<String, Object> f : fields) {
                    addHint(items, seen, String.valueOf(f.getOrDefault("name", "")), "字段", String.valueOf(f.getOrDefault("type", "")), "");
                }
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> methods = (List<Map<String, Object>>) c.getOrDefault("methods", new ArrayList<>());
                for (Map<String, Object> m : methods) {
                    addHint(items, seen, String.valueOf(m.getOrDefault("name", "")), "方法", String.valueOf(m.getOrDefault("descriptor", "")), "");
                }
            }
        }

        // 3) 关键字兜底
        if (!memberHint) {
            for (String kw : new String[] { "public", "class", "static", "void", "int", "long", "double", "boolean",
                    "return", "if", "else", "for", "while", "new", "print", "try", "catch", "finally",
                    "SELECT", "INSERT", "UPDATE", "DELETE", "CREATE", "ALTER", "CALL", "RUN", "BEGIN", "COMMIT", "ROLLBACK" }) {
                addHint(items, seen, kw, "关键字", "", p);
            }
        }
        return items.size() > 60 ? items.subList(0, 60) : items;
    }

    private static void addHint(List<Map<String, Object>> items, Set<String> seen,
                                String label, String kind, String detail, String prefix) {
        if (label == null || label.isEmpty() || !label.startsWith(prefix) || !seen.add(label)) return;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", label);
        m.put("insert", label);
        m.put("kind", kind);
        m.put("detail", detail == null ? "" : detail);
        items.add(m);
    }

    /** 「关系图」页：完整类 + 全部堆对象 + 引用边，不截断。 */
    public Map<String, Object> graph(String sessionId) {
        return host(sessionId).graphSnapshot();
    }

    public List<Map<String, Object>> examples() {
        return new ZHost(defaultTempDir()).examples();
    }

    private Path defaultTempDir() {
        try {
            return Files.createTempDirectory("zlang-web-meta-");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path demoDir(String id) {
        String relative = DEMO_DIRS.get(id);
        if (relative == null) throw new IllegalArgumentException("未知示例目录: " + id);
        Path dir = projectRoot().resolve(relative).toAbsolutePath().normalize();
        if (!Files.isDirectory(dir)) throw new IllegalArgumentException("示例目录不存在: " + dir);
        return dir;
    }

    /** 扫描示例目录，推断「运行主类」：优先取 main 中 new 出的类，否则取首个声明的类。 */
    private static String mainClassOf(String relativeDir) {
        Path dir = projectRoot().resolve(relativeDir).toAbsolutePath().normalize();
        if (!Files.isDirectory(dir)) return null;
        List<String> classes = new ArrayList<>();
        String mainSource = null;
        try (Stream<Path> stream = Files.walk(dir)) {
            List<Path> paths = stream.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".z"))
                    .sorted(Comparator.comparing(Path::toString))
                    .collect(Collectors.toList());
            for (Path path : paths) {
                String text = readSource(path);
                Matcher cm = CLASS_PATTERN.matcher(text);
                while (cm.find()) {
                    if (!classes.contains(cm.group(1))) classes.add(cm.group(1));
                }
                if (mainSource == null && text.contains("main")) mainSource = text;
            }
        } catch (Exception ignored) {
            // 与 sourceBrowser 一致：文件不可读时仍返回已识别的类名。
        }
        if (mainSource != null) {
            Matcher nm = NEW_PATTERN.matcher(mainSource);
            if (nm.find()) return nm.group(1);
        }
        return classes.isEmpty() ? null : classes.get(0);
    }

    private static String demoTitle(String id) {
        return "v2-directory".equals(id) ? "多文件目录 · Java 语法"
                : "dynamic-render".equals(id) ? "动态渲染 · 热重载演示" : id;
    }

    private static String dirName(String id) {
        return demoTitle(id);
    }

    /** 查找 zlang 项目根：优先 -Dzlang.root，其次同级 ../zlang，最后向上探测。 */
    private static Path projectRoot() {
        String configured = System.getProperty("zlang.root");
        if (configured != null && !configured.trim().isEmpty()) {
            Path explicit = Paths.get(configured).toAbsolutePath().normalize();
            if (Files.isDirectory(explicit)) return explicit;
        }
        Path start = Paths.get(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        Path sibling = start.resolve("../zlang").normalize();
        if (Files.isRegularFile(sibling.resolve("pom.xml")) && Files.isDirectory(sibling.resolve("examples"))) {
            return sibling;
        }
        for (Path p = start; p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("pom.xml")) && Files.isDirectory(p.resolve("examples"))) {
                return p;
            }
        }
        return start;
    }

    /** 运行一个完整示例：按 kind 把源码/SQL 一次性串起来执行，返回分阶段输出。 */
    public Map<String, Object> runDemo(String sessionId, String id) {
        Map<String, Object> demo = findExample(id);
        if (demo == null) throw new IllegalArgumentException("未知示例: " + id);
        String kind = String.valueOf(demo.get("kind"));
        String content = String.valueOf(demo.get("content"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("title", demo.get("title"));
        out.put("kind", kind);
        out.put("content", content);
        if ("sql".equals(kind)) {
            out.put("results", sql(sessionId, content));
        } else {
            out.put("results", java.util.Collections.singletonList(runSource(sessionId, content)));
        }
        return out;
    }

    private Map<String, Object> findExample(String id) {
        if (id == null) return null;
        for (Map<String, Object> e : examples()) {
            if (id.equals(e.get("id"))) return e;
        }
        return null;
    }

    /** 释放所有会话与常驻子进程。 */
    public void destroy() {
        for (ZRunProcess run : runningProcesses.values()) run.stop();
        runningProcesses.clear();
        sessions.clear();
    }

    /**
     * Z 标准类 std.host.Host 的统一 JSON 入口。
     * 支持 zlang-web 演示台的全部操作，所有返回值均为合法 JSON 字符串；
     * 异常统一转换为 {"ok":false,"error":"..."} 便于 Z 侧解析。
     */
    public String call(String op, String jsonArgs) {
        try {
            Map<String, Object> args = (jsonArgs == null || jsonArgs.trim().isEmpty())
                    ? new LinkedHashMap<String, Object>() : Json.asObject(Json.parse(jsonArgs));
            Object result = dispatch(op, args);
            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("ok", true);
            envelope.put("result", result);
            return Json.stringify(envelope);
        } catch (Throwable t) {
            Map<String, Object> envelope = new LinkedHashMap<>();
            envelope.put("ok", false);
            envelope.put("error", describe(t));
            return Json.stringify(envelope);
        }
    }

    private Object dispatch(String op, Map<String, Object> a) throws Exception {
        String sid = str(a, "sessionId");
        if (op == null) throw new IllegalArgumentException("操作名不能为空");
        switch (op) {
            case "session": return newSession();
            case "health": {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("ok", true);
                m.put("engine", "zlang-core");
                m.put("mode", "zdb-unified");
                return m;
            }
            case "source/run": return runSource(sid, str(a, "source"));
            case "source/directory": return runDirectory(sid, str(a, "dir"));
            case "directories": return directories();
            case "library": return libraryInfo().get("libraries");
            case "library/load": return loadLibrary(sid, str(a, "id"));
            case "source/tree": return sourceBrowser();
            case "source/create-class": return createClassesFromSource(sid, str(a, "dir"), str(a, "file"));
            case "source/create-class-workspace":
                return createClassesFromWorkspace(sid, str(a, "dir"), str(a, "file"));
            case "workspace/tree": return workspaceTree();
            case "workspace/file": return workspaceFile(str(a, "path"));
            case "workspace/run-targets": return workspaceRunTargets();
            case "workspace/run": return runWorkspaceFile(sid, str(a, "path"));
            case "workspace/run-source": return runEditorSource(sid, str(a, "path"), str(a, "source"));
            case "workspace/stop": return stopProcess(str(a, "id"));
            case "workspace/interactive": return startInteractiveSession(sid);
            case "workspace/send": return sendCommand(str(a, "id"), str(a, "command"));
            case "invoke": {
                Object rawArgs = a.get("args");
                List<Object> list = rawArgs instanceof List ? (List<Object>) rawArgs : new ArrayList<Object>();
                return invoke(sid, str(a, "source"), str(a, "function"), list);
            }
            case "sql": return sql(sid, str(a, "sql"));
            case "shell": return shell(sid, str(a, "input"));
            case "completions": return completions(sid, str(a, "prefix"), str(a, "line"));
            case "examples": return examples();
            case "demo": return runDemo(sid, str(a, "id"));
            case "status": return status(sid);
            case "graph": return graph(sid);
            default: throw new IllegalArgumentException("未知主机操作: " + op);
        }
    }

    private static String str(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v == null ? null : String.valueOf(v);
    }
}
