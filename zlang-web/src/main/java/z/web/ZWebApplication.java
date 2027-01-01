package z.web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Spring 兼容启动入口（双入口之一，默认以 z 为主）。
 *
 * Spring 仅作宿主容器，不启动自身 Tomcat（spring.main.web-application-type=none）；
 * 全部业务、HTTP 路由与静态资源由 src/main/z 的纯 Z 引擎提供，
 * 与 z main 入口共用同一份 Z 源码、resources/ 配置和前端。
 */
@SpringBootApplication
public class ZWebApplication {
    public static void main(String[] args) {
        String base = System.getProperty("user.dir");
        String javaBin = System.getProperty("java.home") + java.io.File.separator + "bin"
                + java.io.File.separator + "java.exe";
        SpringApplication.run(ZWebApplication.class, args);
        z.engine.Main.main(new String[] {
            base + java.io.File.separator + "src" + java.io.File.separator
                    + "main" + java.io.File.separator + "z",
            "--stdlib", "--net", "--process", "--fs-root", base,
            "--args", javaBin, "chcp 65001 >nul && "
        });
    }
}
