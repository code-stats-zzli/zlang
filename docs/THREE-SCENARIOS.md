# Z 语言三种运行形态：真实场景演示（v0.9.3-beta）

> 全部内容来自当前仓库**真实项目代码与运行态服务**，不是概念图或模拟数据。
> 对应发行包：`zlang`（内核）、`web`（三场景 Spring 演示台）、`zweb`（z + zlib + 前端整合包）。

![三场景总览](../demos/screenshots/v093-00-overview.png)

## 场景 ① 内嵌脚本

- **真实代码**：`web/src/main/java/z/web/ZEmbedService.java`、`zlang-core/src/main/java/z/embed/ZEmbed.java`
- **启动方式**：`ZEmbedService` 在启动时执行 `classpath:embed-init.sql`，创建并固定持有一个 ZObject（`Greeter` @1）。
- **演示链路**：`GET /embed/source?class=Greeter` → `GET /embed/object` → `POST /embed/object/call` → `POST /embed/sql`（`CREATE OR REPLACE CLASS` / `ALTER CLASS`）→ 同一 OID 再次调用 → `BEGIN; ... ROLLBACK;`。
- **实测结果**：默认 `v1: hello ZLang`，SQL 实时改类后同一对象返回 `v2: 你好 ZLang`，新增 `times(21)` 立即返回 `42`，回滚恢复旧定义。

![场景①内嵌脚本](../demos/screenshots/v093-01-embed-script.png)

## 场景 ② 内嵌 Spring

- **真实代码**：`web/src/main/java/z/web/ZEmbedController.java`、`ZEmbedWebApplication.java`、`ZScenarioController.java`
- **启动方式**：`java -jar dev.zlang-zlang-web-embed-0.9.3-beta.jar`（端口 8080），Spring Boot 只做 REST 边界，语言、SQL、Catalog 与事务由 `zlang-core` 承担。
- **演示链路**：在「② 内嵌 Spring」页签点击「▶ 一键跑 Spring 内嵌链路」，页面逐步展示 8 步真实 HTTP 请求与响应。
- **实测结果**：`/embed/info` → `mode=memory, classes=7, fixedOid=1`；`/embed/object` → `@1:Greeter`；`/embed/object/call` → `v2: 你好 ZLang`；`/embed/sql` 改类与事务回滚真实生效。

![场景②内嵌 Spring](../demos/screenshots/v093-02-embed-spring.png)

## 场景 ③ Z 语言服务自己

- **真实代码**：`zlang-web/src/main/z/`（170 个 `.z`，含 zlib 全栈纯 Z 实现）+ `zlang-web/resources/`（配置与前端）
- **启动方式**：`cd zweb && bash run.sh`（`z.engine.Main` 以 `z main` 单一入口运行 `src/main/z/main.z`，**不启动 Java Spring 容器**，兼容 Spring 风格 `application.properties` 配置）
- **演示链路**：`web` 演示台「③ Z 语言服务自己」页签通过 `/api/scenarios/zweb/probe` 真实探测 `http://127.0.0.1:28080`；也可直接打开 zweb 工作台体验。
- **实测结果**：**88 个 HTTP 路由 / 18 个 IoC Bean / 182 个 `.z` 文件 / 198 个 AST 类 / 216 个内嵌标准类 / 13 项 OmniCode 能力**；原版 OmniCode 界面与 `omni-code` 完全一致，`/api/chat/stream` 9 帧 SSE。

![场景③Z 语言服务自己](../demos/screenshots/v093-03-zweb-service.png)

## 复现命令

```bash
# ① 内核 jar（zlang）
java -jar dev.zlang-zlang-core-0.9.3-beta.jar --help

# ② Web 三场景演示台（8080，包含场景 ① 与 ② 的实时交互，以及场景 ③ 的真实探测）
java -jar dev.zlang-zlang-web-embed-0.9.3-beta.jar
# 浏览器打开 http://127.0.0.1:8080/?tab=overview
# 直达场景：?tab=embed&demo=1、?tab=spring&demo=1、?tab=zweb

# ③ zweb 整合包（28080，z + zlib + 前端，唯一 z main 入口）
cd zweb && bash run.sh
# 浏览器打开 http://127.0.0.1:28080/
```
