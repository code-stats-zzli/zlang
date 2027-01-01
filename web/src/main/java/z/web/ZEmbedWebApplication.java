package z.web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Web 演示台独立入口：真实演示「内嵌脚本」「内嵌 Spring」两种 Java/Spring 宿主场景，
 * 并通过演示页链接与实拍对照「Z 语言服务自己」（zweb 纯 Z 服务）。
 *
 * <p>与 zlang-web 的唯一 z main 入口相互独立：本包只在演示 Java / Spring 内嵌能力时启动，
 * 不承担纯 Z 服务职责。</p>
 */
@SpringBootApplication
public class ZEmbedWebApplication {
    public static void main(String[] args) {
        SpringApplication.run(ZEmbedWebApplication.class, args);
    }
}
