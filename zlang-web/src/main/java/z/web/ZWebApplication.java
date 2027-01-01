package z.web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Spring 兼容启动入口（双入口之一，默认以 z 为主）。
 *
 * Spring 仅作宿主容器，不启动自身 Tomcat（spring.main.web-application-type=none）；
 * 全部业务、HTTP 路由与静态资源由 src/main/z 的纯 Z 引擎提供，
 * 与 z main 入口共用同一份 Z 源码、resources/ 配置和前端。
 *
 * 兼容 IDEA 直接运行：工作目录可能是 zlang 根目录、zlang-web 目录或 jar 所在目录，
 * 这里按候选路径自动定位 zlang-web 模块根（可用 -Dzlang.web.home 显式指定）。
 */
@SpringBootApplication
public class ZWebApplication {
    public static void main(String[] args) {
        Path moduleRoot = locateModuleRoot();
        String base = moduleRoot.toString();
        Path javaBin = Paths.get(System.getProperty("java.home"), "bin",
                Files.exists(Paths.get(System.getProperty("java.home"), "bin", "java.exe"))
                        ? "java.exe" : "java");

        SpringApplication.run(ZWebApplication.class, args);
        z.engine.Main.main(new String[] {
            base + java.io.File.separator + "src" + java.io.File.separator
                    + "main" + java.io.File.separator + "z",
            "--stdlib", "--net", "--process", "--fs-root", base,
            "--args", javaBin.toString(), "chcp 65001 >nul && "
        });
    }

    private static Path locateModuleRoot() {
        String explicit = System.getProperty("zlang.web.home");
        if (explicit != null && !explicit.trim().isEmpty()) {
            Path p = Paths.get(explicit.trim()).toAbsolutePath().normalize();
            if (isModuleRoot(p)) return p;
            throw new IllegalStateException("zlang.web.home 未指向 zlang-web 模块根: " + p);
        }

        Path cwd = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        Path[] candidates = new Path[] {
            cwd,
            cwd.resolve("zlang-web"),
            cwd.getParent() == null ? cwd : cwd.getParent(),
            cwd.getParent() == null ? cwd : cwd.getParent().resolve("zlang-web"),
            codeSourceRoot()
        };
        for (Path p : candidates) {
            if (p != null && isModuleRoot(p)) return p;
        }
        throw new IllegalStateException(
                "无法定位 zlang-web 模块根（需包含 src/main/z 与 resources/application.properties），当前工作目录: " + cwd);
    }

    private static Path codeSourceRoot() {
        try {
            Path loc = Paths.get(ZWebApplication.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI()).toAbsolutePath().normalize();
            if (Files.isRegularFile(loc)) loc = loc.getParent(); // fat jar 所在目录
            if ("classes".equals(loc.getFileName().toString())) {
                Path target = loc.getParent();
                if (target != null && "target".equals(target.getFileName().toString())) {
                    return target.getParent();
                }
            }
            return loc;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isModuleRoot(Path p) {
        return Files.isDirectory(p.resolve("src/main/z"))
                && Files.isRegularFile(p.resolve("resources/application.properties"));
    }
}
