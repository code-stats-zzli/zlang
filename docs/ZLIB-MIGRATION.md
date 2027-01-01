# zlib 迁移到 zlang-web：目录、双入口与 OmniCode 原版界面

> 对应 `zlib` 主干 `b98e21c` 与 `zlang` 主干 `0e7b717`；运行态实测 181 个 `.z`、18 个单例 Bean、88 个 HTTP 路由、`bash test.sh` 17/17 通过。

## 1 迁移结论

`zlib` 的全部功能已迁入 `zlang` 的 `zlang-web` 模块，形成「**Java 薄壳 + Z 主实现**」的双入口结构：

- **实现语言目录**：`zlang-web/src/main/java` 中原有的 Java 业务类（`ZDemoController`、`ZDemoService`、`ZEmbedController`、`ZEmbedService`、`ZRunProcess`）及 7 个 Java 测试整体归档到 `zlang-web/legacy-java/` 与 `zlang-web/legacy-tests/`，主实现改为 `zlang-web/src/main/z/`（170 个 `.z`，含 `main.z`）。
- **配置与前端**：统一归拢到 `zlang-web/resources/`（`application.properties`、`log-config.xml`、`zdb.properties`、`zdb/schema.sql`、`embed-init.sql`、`static/`），`pom.xml` 的 `<resources>` 指向该目录；Z 入口与 Spring 入口共用同一份配置与前端。
- **双入口、以 z 为主**：`run.sh`（`z main` 默认入口）与 `run-spring.sh`（Spring 兼容宿主）最终都进入同一套 Z 引擎与 Z Catalina；Spring 仅作宿主（`spring.main.web-application-type=none`），不实现业务逻辑、不占用独立端口。
- **zlib 独立 z 入口**：`zlang-web/zlib/main.z` + `zlang-web/run-zlib.sh` 保留 zlib 作为单独 Z 入口存在，可独立编译并启动完整 zlib 工作台。

```text
zlang/zlang-web/
├── src/main/z/                 纯 Z 主实现（替代原 java 业务目录）
│   ├── main.z                  z main 默认入口：SpringApplication.run("z.demo")
│   └── z/{tomcat,spring,log,util,zdb,demo}/   169 个框架与业务 Z 类
├── resources/                  统一配置与前端（z main / spring 共用）
│   ├── application.properties  server.docBase=resources/static、sources.roots、business.root
│   ├── log-config.xml  zdb.properties  zdb/schema.sql  embed-init.sql
│   └── static/                 zlite + zedit 工作台 + 原版 OmniCode 界面
├── src/main/java/z/web/ZWebApplication.java    Spring 兼容薄壳（调用 z.engine.Main）
├── zlib/main.z + run-zlib.sh                   zlib 单独 z 入口
├── run.sh / run.bat            默认 z main 入口
├── run-spring.sh               Spring 兼容入口
└── test.sh / tests/ / dynamic/ Z 源码级测试与动态业务示例
```

## 2 三种启动方式（端口统一 28080）

```bash
cd zlang/zlang-web

# ① 默认入口：z main（z 为主，直接由 Z 引擎运行 src/main/z）
JAVA_HOME=/d/work/idea/jbr bash run.sh

# ② 兼容入口：spring 启动（Spring 仅作宿主，业务仍由 Z 引擎提供）
JAVA_HOME=/d/work/idea/jbr bash run-spring.sh

# ③ zlib 单独 z 入口：提取内嵌 stdlib.zbc + 编译 app 类库后独立运行 zlib/main.z
JAVA_HOME=/d/work/idea/jbr bash run-zlib.sh

# Z 源码级回归测试（17 项）
JAVA_HOME=/d/work/idea/jbr bash test.sh
```

三种入口访问同一地址 `http://127.0.0.1:28080/`，实测均为 **88 路由 / 18 Bean / 181 个 `.z` / 13 项 OmniCode 能力**。

**IDEA 直接运行 `z.web.ZWebApplication`**：入口会自动按候选路径定位 `zlang-web` 模块根（同时校验 `src/main/z` 与 `resources/application.properties`），因此 Working directory 设为 `zlang` 根目录或 `zlang-web` 目录均可启动；也可用 `-Dzlang.web.home=<zlang-web 绝对路径>` 显式指定。注意 Spring Boot 2.7.18 的 ASM 仅支持 Java 8 目标字节码（根 `pom.xml` 已设 `java.version=1.8`），请用 Maven/IDEA 构建而非直接用高版本 JDK `javac` 覆盖 `target/classes`。

## 3 OmniCode 界面与 omni-code 完全一致（非自创）

`zlang-web/resources/static/omnicode/` 原样复用 `omni-code/demo/src/main/resources/static/`：

- `index.html`（14 行宿主）+ `app.js`（`routes / labels / settingsTabs / welcomePrompts / permissions / hooks`）+ `styles.css` + `zedit.min.js`（`Zedit.mountWorkbench`）+ `image/*.svg` + `docs/*.svg`。
- `resources/static/docs/*.svg` 供 `app.js` 的 `/docs/*.svg` 绝对路径引用。
- 后端由 `src/main/z/z/demo/omnicode/` 的 `OmniWorkbenchService.z` 与 `OmniWorkbenchController.z` 纯 Z 适配 24 个 `/api/*` 契约路由（配置、工具、工作区、会话、SSE 流式对话、深度研究、产物、分层记忆），加上原有 16 个 `/api/omnicode/*` 路由。
- 实拍见 [`omnicode-original-ui.png`](omnicode-original-ui.png)。

## 4 迁移后的配置键

| 键 | 值 | 用途 |
|---|---|---|
| `server.docBase` | `resources/static` | Z Catalina 静态资源根目录（含 `/omnicode/`） |
| `sources.roots` | `src/main/z,resources,dynamic,tests` | 工作台全量源码树与 AST 解析根目录 |
| `business.root` | `src/main/z/z/demo/business/` | `BusinessPublisher` 允许发布的业务目录 |
| `scan.packages` | `z.demo,z.zdb.boot` | IoC / MVC 扫描包 |
| `spring.main.web-application-type` | `none` | Spring 宿主不启动自身 Tomcat |

`ConfigLoader`、`Configuration`、`ZdbConfig` 均兼容裸文件名自动映射到 `resources/`，`server.docBase` / `sources.roots` / `business.root` 保留 zlib 原默认值，迁移不影响 `zlib` 仓库独立运行。

## 5 中文提交对应表

| 序号 | zlib 提交 | zlang 对应提交 | 说明 |
|---|---|---|---|
| 1 | `3b475e7` 迁移(omnicode): 对齐 omni-code 原版工作台界面与纯 Z 协议 | `f71252f` 同标题 | 原版界面 82 文件 + 2 个纯 Z 协议适配类 |
| 2 | `34d798c` 配置(resources): 统一归拢配置到 resources 并兼容裸文件名 | `87c98f6` 同标题 | 配置归拢与裸文件名兼容 |
| 3 | `e9fca7c` 配置(resources): 支持 sources.roots 指定源码树根目录 | `0a8d374` 同标题 | 源码根可配置 |
| 4 | — | `6fd5990` 迁移(zlib): 将 zlib 全栈 Z 源码与工作台迁入 zlang-web 的 z 目录与 resources | 主体迁移 170 个 `.z` 与前端 |
| 5 | `bf9784b` 配置(resources): 支持 business.root 指定业务发布目录 | `86af243` 同标题 | 业务发布目录可配置 |
| 6 | — | `0e7b717` 入口(双入口): z main 默认启动并兼容 spring 宿主，zlib 保留独立 z 入口 | Java 业务归档、双入口、独立 z 入口 |
| 7 | `b98e21c` 文档(zlib): 同步 88 路由、原版 OmniCode 界面与 resources 布局 | 本提交 | 两仓库文档同步 |

## 6 验证

- `zlang-web/test.sh`：**17 通过, 0 失败**（169/169 类库单元编译通过）。
- 三入口 HTTP 验证：`/`、`/omnicode/index.html`、`/docs/architecture.svg` 均 200；`/api/framework/overview` → 88 路由 / 18 Bean / 182 `.z`；`/api/tools` → 13 项能力；`/api/omnicode/info` → 13 项能力。
- 浏览器实拍：原版 Omni Agent 界面（侧栏工作区 / 会话、中央欢迎提示与快捷提问、底部输入框、设置入口）与 `omni-code` 完全一致。
