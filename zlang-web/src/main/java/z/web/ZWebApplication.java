package z.web;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 唯一启动入口：默认启动 Z 语言项目（z.engine.Main → src/main/z/main.z）。
 *
 * 不启动 Java Spring 容器；Spring 仅体现在 application.properties 等配置格式兼容，
 * 由 Z 侧 z.spring.config.ConfigLoader 读取，业务、IoC、HTTP 路由全部由 Z 引擎提供。
 * 兼容 IDEA 直接运行：自动按候选路径定位 zlang-web 模块根（可用 -Dzlang.web.home 显式指定）。
 */
public class ZWebApplication {
    public static void main(String[] args) {
        Path moduleRoot = locateModuleRoot();
        String base = moduleRoot.toString();
        Path javaBin = Paths.get(System.getProperty("java.home"), "bin",
                Files.exists(Paths.get(System.getProperty("java.home"), "bin", "java.exe"))
                        ? "java.exe" : "java");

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
            if (Files.isRegularFile(loc)) loc = loc.getParent(); // jar 所在目录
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
