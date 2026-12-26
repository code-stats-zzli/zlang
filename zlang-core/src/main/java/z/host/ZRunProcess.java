package z.host;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * 独立 JVM 进程运行一个 Z 主类，与 Web 会话完全隔离：
 * 所有线程结束后 JVM 自然退出、释放内存；只有主类启动常驻服务（Web 服务、循环等）
 * 时进程才继续存活，此时保留句柄供前端停止。
 */
final class ZRunProcess {
    /** 正常一次性程序应在此时间内结束；超过则认定为常驻服务进程。 */
    private static final long EXIT_WAIT_MS = 8000L;
    private static final int MAX_OUTPUT_LINES = 500;
    private static volatile String cachedCoreClasspath;

    private final String id;
    private final String path;
    private final String mainClass;
    private final boolean interactiveOnly;
    private final Process process;
    private final List<String> output = Collections.synchronizedList(new ArrayList<>());
    private final long startedAt = System.currentTimeMillis();

    private volatile boolean running = true;
    private volatile Integer exitCode;
    private volatile String stopReason;

    private ZRunProcess(String id, String path, String mainClass, boolean interactiveOnly, Process process) {
        this.id = id;
        this.path = path;
        this.mainClass = mainClass;
        this.interactiveOnly = interactiveOnly;
        this.process = process;
    }

    /** 启动纯交互式进程：不运行主类，全局变量跨命令保留，直到停止或关闭窗口。 */
    static ZRunProcess startInteractive(String id, Path workDir) throws Exception {
        return launch(id, "<interactive>", null, true, "--repl", workDir);
    }

    /** 在独立 JVM 中执行完整 Z 源码；源码临时文件在进程结束后删除。 */
    static ZRunProcess start(String id, String path, String mainClass, String source, Path workDir)
            throws Exception {
        Path script = Files.createTempFile("zlang-run-", ".z");
        Files.write(script, source.getBytes(StandardCharsets.UTF_8));
        return launch(id, path, mainClass, false, script.toString(), workDir);
    }

    private static ZRunProcess launch(String id, String path, String mainClass,
                                      boolean interactiveOnly, String entry, Path workDir) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(
                javaExecutable(), "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                "-cp", coreClasspath(), "z.RunProcessMain", entry);
        pb.directory(workDir.toFile());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        ZRunProcess run = new ZRunProcess(id, path, mainClass, interactiveOnly, p);
        Thread reader = new Thread(() -> drain(p, run.output), "zlang-run-output-" + id);
        reader.setDaemon(true);
        reader.start();
        if (!interactiveOnly && p.waitFor(exitWaitMs(), TimeUnit.MILLISECONDS)) {
            run.finish(p.exitValue(), null);
        } else {
            Thread watcher = new Thread(() -> {
                try {
                    run.finish(p.waitFor(), null);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "zlang-run-watch-" + id);
            watcher.setDaemon(true);
            watcher.start();
        }
        return run;
    }

    /** 向存活进程发送一条交互式 Z/SQL 命令；一次性进程已退出时返回 false。 */
    boolean send(String command) {
        if (!running || command == null) return false;
        try {
            java.io.OutputStream stdin = process.getOutputStream();
            stdin.write((command.replace('\n', ' ') + '\n').getBytes(StandardCharsets.UTF_8));
            stdin.flush();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** 停止常驻服务进程：先温和终止，超时后强制杀掉。 */
    void stop() {
        if (!running) return;
        process.destroy();
        try {
            if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                process.waitFor(1500, TimeUnit.MILLISECONDS);
            }
            finish(process.exitValue(), "已手动停止");
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    boolean isRunning() {
        return running;
    }

    String id() {
        return id;
    }

    /** 进程快照：一次性运行返回退出码与输出；常驻服务返回运行中状态。 */
    Map<String, Object> snapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("pid", processPid());
        m.put("path", path);
        m.put("mainClass", mainClass);
        m.put("mode", mode());
        m.put("running", running);
        m.put("exitCode", exitCode);
        m.put("startedAt", startedAt);
        m.put("durationMs", System.currentTimeMillis() - startedAt);
        m.put("output", new ArrayList<>(output));
        if (stopReason != null) m.put("stopReason", stopReason);
        return m;
    }

    private String mode() {
        if (interactiveOnly) return "interactive";
        return running ? "service" : "once";
    }

    /** Process.pid() 为 Java 9+ API；用反射兼容 Java 8 编译，Java 9+ 运行仍返回真实 PID。 */
    private Long processPid() {
        try {
            Object pid = Process.class.getMethod("pid").invoke(process);
            return pid instanceof Number ? ((Number) pid).longValue() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private void finish(Integer code, String reason) {
        if (!running) return;
        exitCode = code;
        stopReason = reason;
        running = false;
    }

    private static void drain(Process p, List<String> sink) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                synchronized (sink) {
                    if (sink.size() < MAX_OUTPUT_LINES) sink.add(line);
                }
            }
        } catch (IOException ignored) {
            // 进程被终止时流会关闭，输出已收集部分仍可展示。
        }
    }

    /** 退出判定窗口：默认 8 秒，可通过系统属性缩短以便测试常驻服务分支。 */
    private static long exitWaitMs() {
        String value = System.getProperty("zlang.run.exitWaitMs");
        if (value != null) {
            try { return Math.max(100L, Long.parseLong(value)); }
            catch (NumberFormatException ignored) { /* 使用默认值 */ }
        }
        return EXIT_WAIT_MS;
    }

    private static String javaExecutable() {
        Path java = Paths.get(System.getProperty("java.home"), "bin", "java");
        if (Files.notExists(java)) java = java.resolveSibling("java.exe");
        return java.toString();
    }

    /**
     * 解析 zlang-core 的 classpath：以 z.RunProcessMain 的实际加载位置为准；
     * 打包后的 Spring Boot fat jar 需从 BOOT-INF/lib 提取内嵌 core jar 到临时文件。
     */
    private static String coreClasspath() throws Exception {
        String cached = cachedCoreClasspath;
        if (cached != null) return cached;
        java.net.URL url = Class.forName("z.RunProcessMain").getProtectionDomain().getCodeSource().getLocation();
        if ("jar".equals(url.getProtocol())) {
            // Spring Boot fat jar 中的嵌套 core jar：jar:file:/outer.jar!/BOOT-INF/lib/zlang-core-...!/
            String spec = url.getPath();
            int sep = spec.indexOf("!/");
            cached = extractCoreJar(Paths.get(java.net.URI.create(spec.substring(0, sep))));
        } else {
            Path location = Paths.get(url.toURI());
            if (Files.isDirectory(location)) cached = location.toString();
            else if (jarHas(location, "z/RunProcessMain.class")) cached = location.toString();
            else cached = extractCoreJar(location);
        }
        cachedCoreClasspath = cached;
        return cached;
    }

    private static boolean jarHas(Path jarPath, String entryName) throws IOException {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            return jar.getJarEntry(entryName) != null;
        }
    }

    private static String extractCoreJar(Path archive) throws Exception {
        if (!Files.isRegularFile(archive)) {
            throw new IllegalStateException("无法定位运行 classpath: " + archive);
        }
        try (JarFile jar = new JarFile(archive.toFile())) {
            JarEntry core = jar.stream()
                    .filter(e -> e.getName().startsWith("BOOT-INF/lib/zlang-core-")
                            && e.getName().endsWith(".jar"))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("Web 包内缺少 zlang-core: " + archive));
            Path temp = Files.createTempFile("zlang-core-", ".jar");
            temp.toFile().deleteOnExit();
            try (java.io.InputStream in = jar.getInputStream(core)) {
                Files.copy(in, temp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return temp.toString();
        }
    }
}
