package z.web;

import org.springframework.stereotype.Service;
import z.host.ZHost;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Web 演示服务：每个会话持有一个独立的 ZHost（源码引擎 + SQL 数据面板），
 * 会话之间用 sessionId 隔离，避免并发请求互相污染。
 */
@Service
public class ZDemoService {
    /** 只允许前端加载白名单目录，避免把任意服务器路径暴露给演示接口。 */
    private static final Map<String, String> DEMO_DIRS = new LinkedHashMap<>();
    static {
        DEMO_DIRS.put("v2-directory", "examples/v2/directory-demo");
        DEMO_DIRS.put("dynamic-render", "demos/dynamic-render");
    }

    private final ConcurrentHashMap<String, ZHost> sessions = new ConcurrentHashMap<>();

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

    /** 前端下拉框可用的示例目录清单。 */
    public List<Map<String, Object>> directories() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, String> e : DEMO_DIRS.entrySet()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", e.getKey());
            item.put("title", demoTitle(e.getKey()));
            item.put("path", e.getValue());
            list.add(item);
        }
        return list;
    }

    public Map<String, Object> invoke(String sessionId, String source, String function, List<Object> args) {
        ZHost h = host(sessionId);
        if (source != null && !source.trim().isEmpty()) h.load(source);
        return h.invoke(function, args);
    }

    public List<Map<String, Object>> sql(String sessionId, String sql) {
        return host(sessionId).sql(sql == null ? "" : sql);
    }

    public Map<String, Object> status(String sessionId) {
        return host(sessionId).runtimeSnapshot();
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

    private static String demoTitle(String id) {
        return "v2-directory".equals(id) ? "多文件目录 · Java 语法"
                : "dynamic-render".equals(id) ? "动态渲染 · 热重载演示" : id;
    }

    private static String dirName(String id) {
        return demoTitle(id);
    }

    /** 向上查找包含 pom.xml 与 examples 的项目根，兼容从模块目录启动。 */
    private static Path projectRoot() {
        Path start = Paths.get(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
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
}
