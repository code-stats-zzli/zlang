# Z 语言：可实时修改的嵌入式语言内核

> Java 8 实现，编译执行、源码直跑与 SQL 热更新共享同一套 AST、类型系统与对象堆。

![Java 8](https://img.shields.io/badge/Java-8%2B-blue)
![ZBC3 v9](https://img.shields.io/badge/ZBC3-v9-orange)
![标准库](https://img.shields.io/badge/z.stdlib-3.5.0%20%7C%20212%20classes-green)
![JUnit](https://img.shields.io/badge/JUnit-185%20passed-brightgreen)
![Z 测试](https://img.shields.io/badge/Z%20tests-61%20passed-brightgreen)
![License](https://img.shields.io/badge/License-GPL--2.0-lightgrey)

---

## 这是什么 / 解决什么问题

Z 是一门用 Java 实现的静态类型语言。它的核心能力不是"能编译运行"，而是：

> **程序在运行中可以直接改——像操作数据库一样，用 SQL 建类、改类、改对象、加方法，改完立刻生效，无需重启、无需重新编译。**

### 内部关系一览

```text
                    ┌─────────────────────────────────────┐
                    │   zlang-web：HTTP 演示台（展示层）  │
                    └──────────────────┬──────────────────┘
                                       │ 依赖
                    ┌──────────────────▼──────────────────┐
                    │  z.host：宿主门面（ZHost/编排）     │
                    └───────┬──────────────────────┬──────┘
                            │                      │
        ┌───────────────────▼──────┐   ┌───────────▼──────────────────┐
        │ z.db.data.*：SQL 数据平面│   │ 唯一语言内核（zlang-core）   │
        │ 对象数据面板 + 关系表    │──▶│ z.lang / z.compiler /        │
        │ 统一门面 ZdbDataEngine   │校验│ z.runtime / z.vm             │
        └──────────────────────────┘   └───────────┬──────────────────┘
                                                   │ 加载
                                       ┌───────────▼──────────────────┐
                                       │ stdlib：212 个 Z 源码类      │
                                       │ 编译为 ZBC3 v9，内嵌 z.jar   │
                                       └──────────────────────────────┘
```

三条执行路径——**编译执行**（`.z` → `.zbc` → VM）、**源码直跑**（解析 + 类型检查 + AST 解释）、**SQL 实时修改**（DDL 渲染成 Z 源码 → 同一 `Parser + Sema`）共享同一个内核、对象堆与 GC，不会出现两套规则漂移。一个 `zlang-core/target/z.jar` 即为全部运行时（已内嵌 212 个标准类）。

## 30 秒体验：一条命令看懂「实时 + 可改」

```bash
java -jar zlang-core/target/z.jar --sql --dir .zrun-quickstart \
  "CREATE CLASS Counter (value int DEFAULT 10, step int DEFAULT 2); \
   ALTER CLASS Counter ADD METHOD doubleValue AS \"public int doubleValue() { return this.value * 2; }\"; \
   INSERT INTO Counter (value, step) VALUES (10, 2); \
   RUN CLASS Counter CALL doubleValue(); \
   SELECT value, step FROM Counter;"
```

运行中建类 → 给类加方法 → 插入对象 → 调用刚加的方法 → 查询结果，真实输出：

```text
CREATED Counter version=1
ALTERED Counter version=2
INSERTED 1
RUN Counter.doubleValue -> 实例 1，成功 1，失败 0
OID | status | result
@1 | OK | 20
value | step
10 | 2
```

> 重跑前删除 `.zrun-quickstart` 目录即可从干净状态开始。完整路径见 [docs/QUICKSTART.md](docs/QUICKSTART.md)。

## 快速开始

环境：**JDK 1.8+**（自带 Maven Wrapper，无需安装 Maven）。

```bash
git clone https://gitee.com/zhouzuoli/zlang.git
cd zlang
./mvnw clean verify                              # 构建 + 全部 185 个 JUnit 用例（首次约 1–2 分钟）
java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z  # 源码直跑
bash stdlib/test.sh                              # 61 个 Z 源码级标准库测试
```

Windows PowerShell / CMD 使用 `.\mvnw.cmd clean verify`。Web 演示台：`java -jar zlang-web/target/zlang-web-1.0.0-SNAPSHOT.jar`，浏览器打开 `http://localhost:8080`。

## Web 演示效果

启动 Web 演示台后访问 `http://localhost:8080`，顶层提供「Z + SQL 交互终端」「运行态」「关于 Z」三个入口（详见 [docs/WEB-DEMO.md](docs/WEB-DEMO.md)）：

**Z + SQL 交互终端 · 命令交互**：cmd 一体窗口，输入、回车、结果同窗口混排，查询表格由 `sw-table` 渲染；右侧「全局环境」实时显示 REPL 变量与运行态类。

![命令交互与全局环境](demos/screenshots/01-repl-command-window.png)

**运行态 · 代码**：默认置顶页签，左侧 `sw-tree` 工作目录源码树，右侧无边框 zedit 代码编辑区，点选文件即切换加载目标。

![运行态代码页与源码树](demos/screenshots/02-runtime-code-tree.png)

**标准类库与上下文智能补全**：代码编辑区输入 `std.time.` 自动弹出内嵌标准库类提示（Tab / Enter 采纳），也可按变量声明类型提示成员。

![标准类库智能补全](demos/screenshots/03-code-completions.png)

截图说明见 [demos/screenshots/README.md](demos/screenshots/README.md)。

## 核心能力速览

| 维度 | 能力 |
|---|---|
| 单一内核 | 类 Java 语法与历史 v1 语法解析到同一 AST，解释器与 ZBC3 字节码 VM 双模式逐字节一致 |
| 现代语言特性 | 继承/接口/`default` 与 `static` 方法、泛型（通配符/diamond/有界）、嵌套类与匿名类、`enum`/`switch`、注解与元注解、Lambda 与函数式接口、`Stream`、varargs、multi-catch、受检异常强制检查、`assert`、`try-with-resources`、`synchronized` |
| 标准库 | 212 个 Z 源码类：`std.lang`/`std.util`/`std.util.function`（Java 8 全部 43 个接口）/`std.time`（Java 8 日期时间）/`std.io`/`std.net`/`std.codec`/`std.regex`/`std.json`/`std.concurrent`/`std.reflect`/`std.test` 等，编译产物内嵌进 `z.jar` |
| SQL 数据平面 | `CREATE/ALTER/DROP CLASS`、字段类型迁移、对象 CRUD、`CALL`、`RUN`、事务/WAL/快照恢复；SQL 建的类对源码直接可见 |
| 统一交互 shell | `--shell` 与 Web 控制台提供持久化 Z + SQL 一体 REPL：变量/函数跨输入保留、历史不重放、裸表达式回显、`@OID` 直接引用 SQL 对象，共享同一 `ObjectStore` |
| zdb 与 Web | 统一门面 `ZdbDataEngine` 同时承载对象数据面板与关系表；Spring Boot Web 演示台提供源码树、SQL 控制台与堆关系图 |
| 安全边界 | 文件/网络能力运行期默认拒绝，需宿主通过 `--fs-root`/`--net` 或 `ZEngine.withCapabilities` 显式授权；受限反射禁止触达宿主 Java 类 |

## 适用场景与不适用场景

**适合**：需要运行时 schema 演化 / 热更新的嵌入式脚本引擎、业务规则 DSL 内嵌、可持久化对象平面与内存关系表一体的原型、语言内核与编译原理教学演示。

**暂不适合**：追求极致执行性能或最小运行时体积的场景、需要成熟第三方生态与完整 Java 8 类库覆盖的生产系统、需要复杂 SQL（`JOIN`/子查询/`ORDER BY`/聚合）或完整 Java 反射 API 的项目。详见 [docs/PROJECT-STRUCTURE.md](docs/PROJECT-STRUCTURE.md#当前状态与边界)。

## 下一步去哪里

| 你是… | 从这里开始 |
|---|---|
| 第一次使用 | [快速开始](docs/QUICKSTART.md) · [语言与 SQL 特性全览](docs/FEATURES.md) |
| 查命令 / 示例 | [CLI 参考](docs/CLI-REFERENCE.md) · [示例清单](examples/README.md) · [Web 演示台](docs/WEB-DEMO.md) |
| 集成到宿主 | [公共 API 稳定性政策](docs/API-STABILITY.md) · [架构总览](docs/ARCHITECTURE.md) |
| 参与贡献 | [贡献指南](CONTRIBUTING.md) · [AI 维护规则](AGENTS.md) · [文档索引](docs/README.md) |

完整文档索引见 [docs/README.md](docs/README.md)，设计规格见 [spec/](spec/)。

## 贡献与许可

欢迎 Issue 与 PR，请先阅读 [CONTRIBUTING.md](CONTRIBUTING.md) 与 [行为准则](CODE_OF_CONDUCT.md)。

本项目采用 **GPL-2.0**（见 [LICENSE](LICENSE)）。作为嵌入式引擎，宿主应用通过独立进程或网络边界调用本引擎不触发 GPL 的源码开放义务；若需将引擎静态/动态链接进闭源商业产品，请另行联系作者洽谈商业授权。持续集成验证命令见 `.github/workflows/ci.yml`。
