package z.web;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Z 语言 Web 演示后端入口。HTML/JS 界面通过 REST API 真执行 Z 语言与 SQL 数据面板。 */
@SpringBootApplication
public class ZWebApplication {
    public static void main(String[] args) {
        SpringApplication.run(ZWebApplication.class, args);
    }
}
