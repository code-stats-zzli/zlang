# Z 语言（事务型静态语言，TSL）· 可静态校验、可回滚的在线改类内核

## 作者介绍

**zhouzuoli（Gitee：zzli）**，Z 语言创始人、「事务型静态语言（TSL，Transactional Static Language）」首创概念提出者，MUCP（Model Unified Connection Protocol，模型统一连接协议）协议与 WWAIC（Whole-Week AI Engineering，全周项目 AI 工程）概念提出者，不依赖 Tomcat / Spring / MyBatis 的 Java Web 开发平台 CodeStats 作者。

> **它能干什么**：把 Java 风格静态类型语言的类定义与方法体放进 SQL 数据平面。运行中一条 SQL 就能改类、新增方法，提交前经完整静态类型校验，失败一键回滚；已持有的对象不重建，在线服务不重启。可独立运行，也可通过 `ZEmbed` 嵌入 Java / Spring。Java 8 实现，零第三方依赖，216 个 Z 源码标准类内嵌于单个 `z.jar`。

![Release](https://img.shields.io/badge/Release-v0.9.3--beta-blue)
![TSL](https://img.shields.io/badge/TSL-Transactional%20Static%20Language-orange)
![Maven](https://img.shields.io/badge/org-dev.zlang-purple)
![Java 8](https://img.shields.io/badge/Java-8%2B-blue)
![ZBC3 v10](https://img.shields.io/badge/ZBC3-v10-orange)
![标准库](https://img.shields.io/badge/z.stdlib-3.5.0%20%7C%20214%20classes-green)
![JUnit](https://img.shields.io/badge/JUnit-291%20tests-brightgreen)
![Z 测试](https://img.shields.io/badge/Z%20tests-61%20passed-brightgreen)
![License](https://img.shields.io/badge/License-Apache--2.0-blue)

## 当前版本（v0.9.3-beta）：定位与能力

**定位**：Z 语言（事务型静态语言，TSL）公开测试版，**当前由 Java 8 实现内核与运行时**。它不是「Java 的脚本规则引擎」，而是一门可独立运行、可嵌入宿主、可在运行中安全演化的静态类型语言内核。当前版本聚焦把「静态校验 + 事务化在线改类 + 嵌入式运行」这条主链路做通、做实、可验证。

| 维度 | 当前版本已实现 |
| --- | --- |
| 语言内核 | 8 种基础类型、类 / 接口 / 继承 / 泛型 / 受检异常 / Lambda / 注解；`Parser + Sema` 静态类型检查；216 个 Z 源码标准类内嵌于单个 `z.jar`（零第三方依赖） |
| 双执行路径 | 源码直跑（`Interpreter`）与编译执行（`Compiler → ZBC3 v10 → Vm`）共享同一 `ObjectTable`，结果一致 |
| 事务型静态语言（TSL） | 类定义、方法体源码与对象堆同处 SQL 数据平面；`BEGIN/COMMIT/ROLLBACK` 严格快照事务 + WAL + 快照恢复；`COMMIT` 前全量静态校验，失败一键回滚，老对象 OID 与字段值不变、服务不重启 |
| 嵌入式与 Spring | `ZEmbed` 统一 `inMemory()` / `persistent(Path)`，支持多套独立实例；启动 SQL 初始化类与固定 `@1` 对象，HTTP 接口拿到带类信息的对象后手动调用，SQL 改类后同一对象直接执行新代码 |
| 数据平面与 Web | Z + SQL 一体终端、运行态源码树、堆关系图；`zdb` 内存关系表与 JDBC 桥接；Web 三场景演示台：① Java 内嵌脚本、② 内嵌 Spring REST 边界、③ 纯 Z 服务自己（zweb）；11 步一键演示 + AST 多类持有树（[真实截图与复现](docs/THREE-SCENARIOS.md)） |
| Java 8 及以下 jar 加载与双向互操作（TSL-J8） | `--jar` 检查、`--run-jar` 用 Z 指令执行 Java 8 及以下 jar（major ≤ 52）、`--export-java` 导出 Java 8 源码；`ZEmbed.loadJar` / `POST /embed/jar` 导入后纳入同一 `Catalog + ObjectStore`，可 SQL 事务实时改类与回滚；独立「导入 Jar」页签演示导入 → 业务 API 请求 → 改类 → 再请求 → 回滚（[支持范围与限制](#tsl-j8java-8-及以下-jar-加载支持范围与限制) · [设计说明](docs/TSL-J8-DESIGN.md)） |
| 三种运行形态与三个发行包 | `zlang`（内核 jar）、`web`（Spring 宿主三场景演示台）、`zweb`（z + zlib + 前端整合包，唯一 z main 入口、解压即跑 88 路由 / 18 Bean） |
| 安全与验证 | `NativeRegistry` 173 个 `extern` 白名单，`--fs-root` / `--net` / `--process` 显式授权；291 个 JUnit（249 core + 42 web，1 skipped）+ 61 个 Z 用例 + 17 个 zlib 迁入 Z 用例通过 |

**当前边界**：`v0.9.3-beta` 多数对外 API 仍为 `experimental`（见 [API 稳定性政策](docs/API-STABILITY.md)）；SQL 不支持 `JOIN` / 子查询 / `ORDER BY` / 聚合；无动态代理、FFI 与完整 Java 反射；同一持久化目录不可并发打开两套 `ZEmbed`；jar 加载仅支持 Java 8 及以下可表达子集（[TSL-J8 支持与限制](#tsl-j8java-8-及以下-jar-加载支持范围与限制)，见 [当前状态与边界](docs/PROJECT-STRUCTURE.md#当前状态与边界)）。

## 版本与语言规划

**实现语言不设限**：Z 是一门独立语言，语法、类型系统与事务语义不绑定任何实现语言。当前选择 Java 8，是为了直接嵌入 Java / Spring 宿主、快速验证内核设计；**这是当前版本的工程选择，不是 Z 的语言边界**。

| 阶段 | 版本 / 目标 | 重点 |
| --- | --- | --- |
| 第一阶段 | **Java 内嵌 + 动态改类与生态落地**（`v0.9.x`） | `ZEmbed` 嵌入 Java / Spring，运行中 SQL 动态改类、老对象不重建、不重启；以 Z 语言实现类 Spring 框架 [`zlib`](https://gitee.com/zhouzuoli/zlib)（容器 / IoC / MVC / 日志 / zdb），可承载 Java Web 项目并对任意类动态修改；Agent 自迭代链路（观测 → 改写 → 静态校验 → 提交 / 回滚）支持稳定 |
| 第二阶段 | **`v1.0` 正式版** | 稳定核心 API（`ZEngine` / `ZEmbed` / ZBC3 v10 / SQL 数据平面），收敛已知边界与兼容性，形成可长期维护的正式版 |
| 第三阶段 | **多语言内嵌探索** | 将嵌入式动态改类内核扩展到更多主流语言宿主，如 Python、Go、Rust、JavaScript 等；实现语言不设限 |
| 第四阶段 | **C 实现内核与标准库** | 用 C 重写内核与标准库，去掉 JVM 依赖，提供原生级运行与独立发行形态 |
| 第五阶段 | **通用语言** | 成为面向通用场景的编程语言，补齐跨平台工具链、包管理与生态 |

> 上表是规划方向，不是已交付能力；当前可运行、可验证的产物为 `v0.9.3-beta` 的三个发行包。

## 30 秒跑起来

从 [Releases](https://gitee.com/zhouzuoli/zlang/releases) 下载 `v0.9.3-beta` 三个包（`zlang` / `web` / `zweb`）：

```bash
# ① zlang 内核 CLI
java -jar dev.zlang-zlang-core-0.9.3-beta.jar --help

# ② web 三场景演示台（8080：内嵌脚本 / 内嵌 Spring / 探测 zweb）
java -jar dev.zlang-zlang-web-embed-0.9.3-beta.jar

# ③ zweb 整合包（28080：z + zlib + 前端，唯一 z main 入口，解压即跑）
cd zweb && bash run.sh
```

三种运行形态的真实代码、接口链路与截图见 [三场景真实演示](docs/THREE-SCENARIOS.md)；`zlang-web` 已迁入 [`zlib`](https://gitee.com/zhouzuoli/zlib) 的完整工作台与纯 Z OmniCode 原版界面，详见 [zlib 迁移到 zlang-web](docs/ZLIB-MIGRATION.md)。

![内嵌 tab：默认脚本 → SQL 改类 → 同一对象执行新代码](demos/screenshots/04-embed-live-reclass.png)

![导入 Jar tab：j8-shop.jar 导入 5 类 → 持有树与源码 → 事务改 ShopRule → 业务 API 改类前后对比](demos/screenshots/05-jar-import-live-reclass.png)

## 从这里开始

| 想看什么 | 去哪里 |
| --- | --- |
| 当前版本定位与能力 | [v0.9.3-beta：定位与能力](#当前版本v093-beta定位与能力) |
| 三种运行形态真实演示 | [内嵌脚本 / 内嵌 Spring / Z 语言服务自己](docs/THREE-SCENARIOS.md) |
| 版本与语言规划（含 C 内核远景） | [版本与语言规划](#版本与语言规划) |
| 核心演示：Spring 内嵌实时改类 | [首要演示：内嵌 + Spring 实时改类](#首要演示内嵌--spring-实时改类接口不重启即运行新代码) |
| Z 语法与 SQL 怎么写 | [Z 语法与 SQL 完整手册](docs/Z-SYNTAX-SQL-COOKBOOK.md) · [9 个可运行示例](examples/cookbook/) |
| 原理与类结构 | [锁示例与完整类执行流程原理](docs/Z-LOCK-AND-EXECUTION-PRINCIPLE.md) · [完整类持有树结构图](docs/Z-CLASS-HOLDING-TREE.md) · [原理与完整类结构架构](docs/PRINCIPLE-AND-CLASS-ARCHITECTURE.md) · [语言内核与架构](#语言内核与架构) |
| 为什么发明 Z / 首创口径 | [为什么发明 Z 语言](#为什么发明-z-语言) · [定位与首创（TSL）](#定位与首创tsl) |
| Java / Spring 集成 | [嵌入式 API](docs/EMBEDDED-API.md) · [ZEmbedDemo.java](examples/embed/ZEmbedDemo.java) |
| Java 8 及以下 jar 加载（TSL-J8） | [支持范围与限制](#tsl-j8java-8-及以下-jar-加载支持范围与限制) · [设计说明](docs/TSL-J8-DESIGN.md) · [示例与测试 jar](examples/j8/README.md) |
| 纯 Z 源码 Web 框架与能力演示 | [zlib 能力演示与推荐](#zlib-能力演示与推荐-beta-之后第一个完整的-z-内部业务框架) · [演示指南](docs/ZLIB-DEMO-GUIDE.md) |
| 发版与产物 | [v0.9.3-beta（zlang / web / zweb）](#发版与产物v093-beta) |
| 作者与关联项目 | [作者与关联项目](#作者与关联项目) |
| 给 AI 的索引 | [llms.txt](llms.txt)（简短索引，含全仓 raw 地址） |

---

## 定位与首创（TSL）

> Z 把「静态类型检查 + 数据库级严格事务 + 运行中实时改类」收敛为语言内核的原生能力，由此提出**事务型静态语言（TSL）**这一路线：类定义与方法体作为事务化数据，`ALTER CLASS ... ADD METHOD $$Z 源码$$` 在线替换逻辑，`COMMIT` 前全量 `Parser + Sema` 静态校验，失败 `ROLLBACK` 连同代码与对象一起回退，已持有对象的 OID 与字段值不变、在线服务不重启。
>
> 「程序即数据」并非新发明（Lisp、编译器、存储过程早已实践）；Z 的差异在于把静态契约与数据库事务的确定性同时带进运行中的类演化。

| 语言 / 机制 | 静态类型 | 运行中改类 / 方法 | 代码与对象同事务 | 改坏一键回滚 |
| --- | --- | --- | --- | --- |
| Java / C# / Go | 是 | 需字节码热替换 Agent，非语言原生 | 否 | 否 |
| Groovy / Python / Lisp | 否（动态 / 元编程） | 是（ClassLoader / `eval` / MOP） | 否，旧对象需迁移或重建 | 否 |
| 数据库存储过程 | 否（弱类型逻辑） | 是（DDL） | 通常 DDL 自动提交，代码与对象堆分离 | 通常不支持 |
| **Z（事务型静态语言，TSL）** | **是** | **是（SQL 实时改类，立即生效）** | **是（严格快照事务 + WAL）** | **是（类版本与对象一起回退）** |

**三件事在同一内核闭合**：① 静态类型保证「改之前就能证明正确」；② 数据库事务保证「改错了能完整退回」；③ SQL 数据平面保证「改完老对象继续执行、服务不中断」。这正是 Z 与所有热更新 / 动态语言方案的根本分界。

---

## 为什么发明 Z 语言？

> **一个被大多数语言跳过的提问：静态类型与运行中改代码，为什么一直互斥？能不能像改数据库记录一样，安全地改一个静态类型语言里的类？**

「程序即数据」并不新鲜：Lisp 把代码当数据，反射、`eval`、动态加载、字节码热替换让「运行中改程序」早已做得到。但**动态语言能改却缺少静态契约，静态语言有静态契约却不敢在线改**——两边各占一半，始终没有合起来。

真正让静态语言不敢在线改代码的，卡在同一处：

| 缺什么             | 后果                                       |
| --------------- | ---------------------------------------- |
| **没有严格语义事务**    | 改到一半出错，代码已变、对象已变，回不到上一个正确状态              |
| **代码与对象状态分离**   | 换了类或方法，堆里的老对象、GC、调用链是否还一致，只能靠宿主和开发者赌     |
| **缺少静态校验与版本控制** | 改完能否通过类型检查、改坏了退回哪个版本，没有语言级保证，失败命令还可能留下痕迹 |

于是风险远大于收益，大家宁可「改文件 → 重新编译 → 重启部署」，动态性也就停留在少数场景。

而 **数据库事务恰好给出了这套模型**：精确声明改什么，`BEGIN/COMMIT/ROLLBACK` 保证要么全成、要么全不成，版本与命令日志让每次变更可追溯、可重放。把「静态类型语言的类与方法」放进 SQL 数据平面、让**代码与对象在同一事务里被静态校验、提交、回滚**，两者就不再是互斥选项——这不是给语言外挂一个热更新功能，而是语言内核设计上的一次选择。

**Z 语言就是为回答这个疑问、并把它做成真实可运行的内核而发明的**：基于 Java 实现一门静态类型语言内核，把类定义、方法体源码与对象堆统一放进 SQL 数据平面；每次修改都经同一 `Parser + Sema` 全量校验、受严格语义事务保护、以类 `version` 与 WAL 命令日志追溯。这样静态类型不再以「重启部署」为代价，运行中改类可以像执行一条 SQL 一样有把握，程序（或驱动它的 Agent）也能观测自己、改写自己、验证自己，达标提交、失败一键回退。

它要回答的不是「怎么热更新」，而是：**当静态类型语言获得数据库事务级的在线演化能力，语言能长出什么新能力？** 这条方向值得探索。

---

## Z 语言的特殊能力

> ### 别的静态语言改代码靠「重新编译 + 重启部署」，Z 靠「一条可回滚的 SQL」
>
> **Z 首创「事务型静态语言（TSL）」：静态类型检查、数据库事务、运行中实时改类在语言内核合一**——这三点合起来，才是它区别于其他语言的根本特点：
>
> 1. **类与方法作为事务化 SQL 数据**：`CREATE/ALTER/DROP CLASS`、`ALTER CLASS ... ADD METHOD $$Z 源码$$`、`SELECT/DESCRIBE CLASS`，类结构、方法体源码与对象实例同处一个可查询、可改写、可持久化的数据平面；
> 2. **严格语义事务回滚**：`BEGIN` 对代码与数据做同一份快照；`COMMIT` 先把所有类渲染成 Z 源码经 `Parser + Sema` 全量静态校验，再写 WAL、最后安装新状态并落快照；`ROLLBACK` 连同刚改的方法体一起回退，失败命令不写 WAL；
> 3. **版本控制与低容错成本**：每次 DDL 递增类 `version`，`SHOW COMMANDS` 记录 `seq / schemaVersion / normalized` 可追溯重放，`CHECKPOINT` + WAL 支持重启恢复——程序（或驱动它的 Agent）可以大胆试错，失败一键回到上一个正确版本。

| 语言 / 机制              | 代码能否像 SQL 数据一样查询与改写                 | 代码变更能否与对象状态同事务回滚      | 变更是否带版本与可重放日志                               |
| -------------------- | ----------------------------------- | --------------------- | ------------------------------------------- |
| Java / .NET 热替换      | 否（ClassLoader / Agent 替换字节码，代码与堆分离） | 否                     | 依赖外部构建与部署系统                                 |
| Groovy 动态脚本          | 部分（`GroovyShell` / `GroovyClassLoader` 加载脚本，无统一类数据平面） | 否（换 ClassLoader 后旧实例需重建/迁移） | 需自建脚本版本管理                           |
| Python / Lisp `eval` | 部分（可生成执行代码，但无统一的类结构数据平面）            | 否                     | 无                                           |
| 数据库存储过程              | 是（SQL 管理）                           | 通常 DDL 自动提交，代码与数据难同事务 | 部分                                          |
| **Z 语言**             | **是（类、方法体源码、对象统一 SQL 数据平面）**        | **是（严格快照事务 + WAL）**   | **是（类 `version` + `SHOW COMMANDS` + 快照恢复）** |

|     # | 特殊能力                   | 一句话                                                                 | 详细                                      |
| ----: | ---------------------- | ------------------------------------------------------------------- | --------------------------------------- |
| **1** | **事务型静态语言（TSL，首创定位）**    | 静态类型 + 数据库事务级实时改类：先静态校验、可提交可回滚，老对象不重建、服务不重启              | [详细](docs/Z-SUPERPOWERS.md)             |
| **2** | **程序自迭代 / Agent 自我进化** | 程序（或驱动它的 Agent）观测自己 → 改写自己 → 验证 → 提交或回滚，不重启、不重编译                    | [示例](examples/self-evolution/README.md) |
| **3** | **严格语义事务与版本控制**        | `BEGIN/COMMIT/ROLLBACK` 同时覆盖类定义、方法体与对象堆；类 `version` + WAL 命令日志可追溯重放 | [详细](docs/Z-SUPERPOWERS.md)             |
| **4** | **切入式 / 嵌入式**          | 737 KB 零依赖 `z.jar` 嵌入 Java 宿主，SQL 类与源码 `new` 的对象共享同一堆               | [详细](docs/Z-SUPERPOWERS.md)             |
| **5** | **脚本与源码直跑**            | 不编译直接跑 `.z`，运行目录可热重载                                                | [详细](docs/Z-SUPERPOWERS.md)             |
| **6** | **统一交互**               | Z + SQL 一体 cmd 终端、智能补全、运行态源码树与全局环境                                  | [详细](docs/Z-SUPERPOWERS.md)             |
| **7** | **单一内核三路径一致**          | 编译执行 / 源码直跑 / SQL 热更新共用 AST、类型系统与对象堆                                | [详细](docs/Z-SUPERPOWERS.md)             |
| **8** | **现代语法 + 内嵌标准库**       | 类 Java 语法与 216 个 Z 源码标准类，单 jar 开箱即用                                 | [语法示例](docs/Z-SYNTAX-SQL-COOKBOOK.md) · [详细](docs/Z-SUPERPOWERS.md) |
| **9** | **安全边界**               | 文件与网络默认拒绝，宿主按目录/开关显式授权                                              | [详细](docs/Z-SUPERPOWERS.md)             |

## 发版与产物（v0.9.3-beta）

> 公开测试版（Beta），组织标识 `dev.zlang`，版本 `0.9.3-beta`（Git 标签 `v0.9.3-beta`，详见 [RELEASE-NOTES.md](RELEASE-NOTES.md)）。**本次发布 `zlang` / `web` / `zweb` 三个包**：

| 包 | 文件 | 说明 |
| --- | --- | --- |
| **zlang** `dev.zlang:zlang-core:0.9.3-beta` | `zlang-core/target/dev.zlang-zlang-core-0.9.3-beta.jar`（兼容别名 `z.jar`） | 零第三方依赖内核 fat jar，ZBC3 v10、内嵌 216 个 Z 标准类；CLI / `ZEmbed` / TSL-J8 |
| **web** `dev.zlang:zlang-web-embed:0.9.3-beta` | `web/target/dev.zlang-zlang-web-embed-0.9.3-beta.jar` | Spring Boot 三场景演示台（8080）：内嵌脚本、内嵌 Spring、真实探测 zweb；见 [THREE-SCENARIOS.md](docs/THREE-SCENARIOS.md) |
| **zweb** | `dist/zweb-v0.9.3-beta.zip` | z 内核 + zlib 全栈纯 Z 实现 + 前端整合包（28080），唯一 z main 入口，解压 `bash run.sh` 即跑 88 路由 / 18 Bean / 原版 OmniCode 界面 |

```bash
# ① zlang 内核 CLI
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.3-beta.jar --help

# ② web 三场景演示台（http://127.0.0.1:8080/?tab=overview）
java -jar web/target/dev.zlang-zlang-web-embed-0.9.3-beta.jar

# ③ zweb 整合包（http://127.0.0.1:28080/）
unzip dist/zweb-v0.9.3-beta.zip && cd zweb && bash run.sh
```

![三场景总览](demos/screenshots/v093-00-overview.png)

从源码重建：`./mvnw clean verify`（产物与坐标由 [pom.xml](pom.xml) 统一定义）。

## TSL-J8：Java 8 及以下 jar 加载（支持范围与限制）

> `v0.9.2-beta` 将 Java 8 及以下（class `major ≤ 52`）`.jar` 作为 Z 语言的第三类输入（与 `.z` 源码、`.zbc` 字节码并列）。**反编译为 Z AST 后走同一条 `Sema` 静态校验 + 解释器 / ZBC3 执行链路，对象进入同一 `Catalog + ObjectStore`，不把 `.class` 加载进 JVM**，因此导入类可以直接被 SQL 事务实时改类与回滚，也可反向导出 Java 8 源码。

```text
Java 8 及以下 jar ──字节码解码──▶ 指令流 ──反编译──▶ Z AST（唯一 IR）
                                                    │
                  ┌─────────────────────────────────┼─────────────────────────────────┐
                  ▼                                 ▼                                 ▼
           Sema 静态校验                   解释器 / ZBC3 执行                 JavaSourceEmitter
                  └────────────────▶ Catalog + ObjectStore + WAL ◀───────────────────┘
                                              │
                                   SQL 事务实时改类 / ROLLBACK
```

**Web「导入 Jar」页签实测截图**（`v0.9.2-beta` 发行包，真实 HTTP 请求）：

![导入 Jar：j8-shop.jar 5 类导入成功 → 全部类 / 持有树 / 源码 → 事务内修改 ShopRule → 业务 API 改类前后对比（CNY → USD）](demos/screenshots/05-jar-import-live-reclass.png)

![不兼容 jar：j8-incompatible.jar 拒绝安装并列出 major=55 与 invokedynamic 错误，已加载业务请求仍正常](demos/screenshots/06-jar-incompatible-error.png)

### 支持范围

| 维度 | 已支持 |
| --- | --- |
| 版本门禁 | **Java 8 及以下（`major ≤ 52`）**，含 Java 7（`major=51`）等更低版本（`examples/j8/j7-demo.jar` 实测）；`major > 52` 直接拒绝；低版本若含未实现指令仍按指令门禁拒绝 |
| 语法与指令 | 常量、局部 / 字段 / 静态字段、算术与位运算、比较与移位、`if/else`、`for`/`while`、三元、`break`/`continue`、一维与多维数组、构造器与 `new`、方法调用与继承、`try/catch/throw` 与异常表、`String` 拼接 |
| 标准库映射 | `StdlibMapper` 映射 **47 个 `java.*` 类**（`java.lang` 27、`java.io` 4、`java.util` 16）与 **4 个 `String` 方法名差异**（如 `toUpperCase → toUpper`）；jar 内非 `java.*` 类以短名纳入统一 `Catalog` |
| 白名单降级 | 未映射的 `java.lang.Math`（11 个）与 `java.lang.System`（2 个）静态方法共 **13 个** 经 `NativeRegistry` 白名单降级为 `extern`（如 `math.abs`、`time.millis`），并在 `coverage()` 中以 `transactionSafe=false` 明确标记 |
| 运行时互操作 | --jar 检查、--run-jar 用 Z 指令执行、--export-java 反向导出；`ZEmbed.loadJar` / `loadJarBytes`；Web `POST /embed/jar` 后经 `POST /embed/sql` 事务改类、新增类与 `ROLLBACK`，正常 Spring 业务接口即刻看到结果变化 |
| 不兼容门禁 | `Java8ToZAst.Result.requireCompatible()` 在任何 `Catalog` / REPL 替换前原子拒绝，返回完整 `unsupported` 清单，已加载类与事务状态不变 |

### 明确限制

| 限制 | 说明 |
| --- | --- |
| **版本上限** | 不支持高于 Java 8 的 class（`major > 52`）；Java 8 lambda / 方法引用产生的 `invokedynamic` 亦不支持（`examples/j8/j8-incompatible.jar` 演示 major=55 + `invokedynamic` 拒绝安装） |
| **指令缺口** | `jsr / ret`、`tableswitch / lookupswitch`、非结构化跳转、栈重排指令暂不支持，导入时列入 `unsupported` 并拒绝安装 |
| **标准库与反射** | 未映射的 `java.*` 类、`java.lang.reflect.*`、动态代理、JNI / Unsafe、任意 `invokedynamic` bootstrap、运行时生成字节码均不支持 |
| **事务边界与命名** | `extern` 降级调用不受 Z 事务回滚保护（`transactionSafe=false`）；jar 内类以短名纳入 `Catalog`，不同包同名类会冲突 |
| **定位** | 目标是「可纳入 TSL 事务实时改写的 Java 8 及以下可表达子集 + 双向源码转换」，无 JIT，不替换 JVM 运行任意大型 Java 工程 |

### 三个入口（以 `examples/j8` 为例）

```bash
# ① CLI：入口检查、Z 指令执行（--verbose 打印兼容清单 / extern 降级 / 事务安全）
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.2-beta.jar --jar examples/j8/j8-demo.jar
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.2-beta.jar --run-jar examples/j8/j7-demo.jar --verbose
# J8:15
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.2-beta.jar --run-jar examples/j8/j8-shop.jar --verbose
# SHOP[2] CNY SUB:250 DIS:25 TOTAL:225
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.2-beta.jar --export-java examples/v2/main.z -o target/j8-export
```

```java
// ② Java 嵌入：导入后在事务中实时改类，老对象 OID 不变、ROLLBACK 恢复
try (ZEmbed embed = ZEmbed.inMemory()) {
    embed.loadJar(Paths.get("examples/j8/j8-demo.jar"));   // 或 loadJarBytes(byte[])
    ZObject obj = embed.newObject("J8Demo", 3);
    embed.call(obj, "sumTo", 6);                            // 15
    embed.sql("BEGIN; CREATE OR REPLACE CLASS J8Demo FROM SOURCE $$...$$;");
    embed.call(obj, "sumTo", 6);                            // 新逻辑
    embed.sql("ROLLBACK;");
    embed.call(obj, "sumTo", 6);                            // 恢复 15
}
```

```bash
# ③ Web：启动后打开 http://localhost:8080 → 顶层「导入 Jar」页签（完整 14 步一键演示）
java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.2-beta.jar
# POST /embed/jar {"jarBase64":"..."} 导入 j8-shop.jar（5 类）
# GET  /embed/business/order?level=2          → SHOP[2] CNY SUB:250 DIS:25 TOTAL:225
# POST /embed/sql  事务改写导入类 ShopRule     → 同一业务请求立即变为 SHOP[2] USD SUB:250 DIS:125 TOTAL:125
# POST /embed/sql  ROLLBACK                   → 业务请求恢复为 CNY ... TOTAL:225
# POST /embed/jar  导入 j8-incompatible.jar   → ok=false + 明确错误，已加载业务类不受影响
```

完整示例、5 个测试 jar（含 Java 7 与不兼容示例）、接口参数与设计边界见 [示例与测试 jar](examples/j8/README.md) 和 [TSL-J8 设计说明](docs/TSL-J8-DESIGN.md)。

## 首要演示：内嵌 + Spring 实时改类（接口不重启即运行新代码）

> **把 Z 当嵌入式运行时装进 Java / Spring 服务**：启动时用 SQL 初始化类与 Z 方法体，服务接口拿到带类信息的固定 ZObject 并手动调用；之后通过 SQL 接口改类方法，**同一个对象、同一个运行中的 HTTP 服务无需重启，下一次调用立即执行修改后的新代码**。

![内嵌 tab：默认脚本 → SQL 改类 → 同一对象执行新代码](demos/screenshots/04-embed-live-reclass.png)

### 1. 核心能力演示代码（Java 宿主 + SQL 改类）

737 KB 零依赖 `z.jar` 直接嵌入，支持纯内存与指定路径持久化两种模式，共用同一套 API：

```java
import z.embed.ZEmbed;
import z.runtime.ZObject;

try (ZEmbed embed = ZEmbed.inMemory()) {            // 或 ZEmbed.persistent(Paths.get(".zrun-embed"))
    // 启动 SQL 初始化：类定义 + Z 语言方法体（Z2 静态类型语法）
    embed.sql("CREATE OR REPLACE CLASS Greeter (version int DEFAULT 1);"
            + "ALTER CLASS Greeter ADD METHOD hello AS $$"
            + "public String hello(String name) { return \"v\" + this.version + \": hello \" + name; }$$;");

    ZObject obj = embed.newObject("Greeter");       // 宿主长期持有真实 ZObject 句柄 @1
    System.out.println(embed.call(obj, "hello", "Z"));      // v1: hello Z

    // 运行中通过 SQL 改类方法：经 Parser + Sema 全量校验后原子安装，对象不重建
    embed.sql("CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2);"
            + "ALTER CLASS Greeter ADD METHOD hello AS $$"
            + "public String hello(String name) { return \"v2: 你好 \" + name; }$$;"
            + "ALTER CLASS Greeter ADD METHOD times AS $$"
            + "public int times(int k) { return k * 2; }$$;");

    System.out.println(embed.call(obj, "hello", "Z"));      // v2: 你好 Z（同一句柄，新逻辑）
    System.out.println(embed.call(obj, "times", 21));       // 42（新增方法立即可用）
}
```

完整可运行示例（双模式、多套实例并存、Web Session 持对象、事务回滚、GC 与重启恢复）：

```bash
javac -cp zlang-core/target/z.jar -d target/embed-demo examples/embed/ZEmbedDemo.java
java -Dsun.stdout.encoding=UTF-8 -cp "zlang-core/target/z.jar;target/embed-demo" ZEmbedDemo
```

### 2. Spring 服务具体使用示例（`zlang-web` 已在运行）

`ZEmbedService` 在 `@PostConstruct` 执行启动 SQL 并持有固定对象 `@1`；`ZEmbedController` 只做 HTTP 参数封装，语言、SQL 与存储规则全由 `zlang-core` 承担。

`application.properties` 与 `embed-init.sql`：

```properties
z.embed.mode=${Z_EMBED_MODE:memory}       # memory 纯内存 | persistent 指定路径持久化
z.embed.dir=${Z_EMBED_DIR:}
z.embed.init-sql=${Z_EMBED_INIT_SQL:classpath:embed-init.sql}
z.embed.fixed-class=Greeter
```

```sql
CREATE OR REPLACE CLASS Greeter (version int DEFAULT 1);
ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return "v" + this.version + ": hello " + name; }$$;
```

启动服务：`java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.2-beta.jar`，浏览器打开 `http://localhost:8080` → 顶层「内嵌」页签，点「▶ 一键演示完整流程」即可按真实 HTTP 顺序执行 11 步并逐步查看请求/响应；第 ⑦ 张卡片可一键导入 Java 8 示例 jar 并验证事务实时改类。等价接口链路：

```bash
# ① 接口拿到固定对象（带 class、oid、fields）；GET /embed/source 可看当前真实执行的 Z 源码
curl -s http://127.0.0.1:8080/embed/object
# {"ok":true,"object":{"oid":1,"class":"Greeter","fields":{"version":1}}}

# ② 调用默认 Z 脚本逻辑
curl -s -X POST http://127.0.0.1:8080/embed/object/call -H "Content-Type: application/json" \
  -d '{"oid":1,"method":"hello","args":["Z"]}'
# {"ok":true,"result":"v1: hello Z"}

# ③ 不重启服务，用 SQL 实时修改类方法并新增方法
curl -s -X POST http://127.0.0.1:8080/embed/sql -H "Content-Type: application/json" \
  -d '{"sql":"CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2); ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return \"v2: 你好 \" + name; }$$; ALTER CLASS Greeter ADD METHOD times AS $$public int times(int k) { return k * 2; }$$;"}'

# ④ 同一 @1 对象立即执行修改后方法（无需重启、无需重新部署）
curl -s -X POST http://127.0.0.1:8080/embed/object/call -H "Content-Type: application/json" \
  -d '{"oid":1,"method":"hello","args":["Z"]}'
# {"ok":true,"result":"v2: 你好 Z"}
curl -s -X POST http://127.0.0.1:8080/embed/object/call -H "Content-Type: application/json" \
  -d '{"oid":1,"method":"times","args":[21]}'
# {"ok":true,"result":42}
```

> Windows Git Bash 的 curl 传中文可能按本地代码页编码，建议用 Postman / Node 等 UTF-8 客户端；页面内「一键演示」由浏览器 UTF-8 提交。完整接口清单见 [嵌入式 API](docs/EMBEDDED-API.md)。

### 3. 为什么接口不需要重启就能跑新代码

```text
启动 SQL (embed-init.sql)
  → Catalog 结构化保存类 / 字段 / 方法体 Z 源码
  → SchemaSource.renderClass 渲染为 Z 源码 → 同一 Parser + Sema + Interpreter 加载
  → ZEmbedService 持有真实 ZObject @1（不是 JSON 快照、不是代理对象）
运行期 POST /embed/sql
  → SqlEngine：校验 → 事务副本 → 全量 Parser + Sema 静态校验 → 写 WAL → 原子安装新 ClassDef
  → 仅替换方法定义并同步解释器类表；@1 的 OID 与字段值原样保留
下一次 POST /embed/object/call
  → 按 @1 找到同一对象 → 按最新 class version 分派 → 立即执行新 Z 方法体
```

关键不变量：**代码与对象同处一套 ObjectTable / Catalog**，不是「重新编译 jar / 换 ClassLoader / 反序列化旧对象」；因此 OID、字段值、跨请求引用与事务边界都连续，HTTP 服务与接口地址始终在线。需要多租户或按 Session 隔离时，`ZEmbed.inMemory()` / `ZEmbed.persistent(path)` 可并存多套独立实例，互不干扰。

### 4. 与 Groovy / 其他动态方案的便利性对比

| 维度 | Java 热替换（JVM TI / Agent） | Groovy（`GroovyShell` / `GroovyClassLoader` / JSR-223） | Python `eval` / `exec` | 数据库存储过程 | **Z 内嵌 + SQL** |
|---|---|---|---|---|---|
| 改代码是否需重启 | 常需重启或受限重定义（结构/方法体变更受限） | 不需重启，但需重建脚本类或 ClassLoader | 不需重启 | `CREATE OR REPLACE` 不需重启 | **不需重启，一条 SQL 改类方法** |
| 静态类型检查 | 编译期检查，热替换后一致性难保证 | 动态类型为主，错误多在运行期暴露 | 动态类型，运行期报错 | 取决于过程语言 | **提交前全 Catalog 经 Parser + Sema 静态校验** |
| 代码与已有对象 | 老对象与新类版本兼容性需自行保证 | 换 ClassLoader 后旧实例与新类不兼容，要重建/迁移 | 无类/对象结构模型 | 代码与表数据分离 | **同一 `@1` 保留 OID 与字段值，按新版本分派** |
| 事务与回滚 | 无语言级代码事务 | 无内建回滚，改坏需自行恢复脚本与实例 | 无 | 多数 DDL 自动提交，代码与数据难同事务 | **`BEGIN/COMMIT/ROLLBACK` 同时覆盖类、方法体、对象与 WAL** |
| 版本与审计 | 依赖外部构建/发布系统 | 需自建脚本版本表 | 无 | 部分数据库支持 | **类 `version` + `SHOW COMMANDS` 可追溯重放，支持纯内存与持久化** |
| 宿主集成成本 | 构建/Agent 链路复杂 | 额外依赖 Groovy 运行时与类库隔离 | 另起进程或嵌入解释器 | 需数据库与迁移工具 | **737 KB 零依赖 `z.jar`，`ZEmbed.inMemory()/persistent(Path)` 两行接入** |

一句话：Groovy 解决的是「运行时能加载新脚本」，Z 进一步解决「**改代码和改对象在同一事务里可校验、可提交、可回滚，且老对象无需重建**」。

### 5. SQL 命令改类的事务性场景

Z 的 DDL 与普通数据操作共用同一份 `BEGIN / COMMIT / ROLLBACK` 快照，可把「改方法」与「改对象字段」放进同一个原子单元：

```sql
BEGIN;
ALTER CLASS Greeter ADD METHOD times AS $$public int times(int k) { return k * 2; }$$;
UPDATE Greeter SET version = 2 WHERE OID = @1;
COMMIT;
```

- **提交时全量静态校验**：`COMMIT` 把 Catalog 全部类渲染为 Z 源码，交 `Parser + Sema` 检查；方法体有类型错误或语义不合法则整事务拒绝，类版本、方法体、`@1` 字段与 WAL 一起保持事务前状态；
- **失败命令不留痕**：校验失败的语句不写 `commands.log` / WAL，不会污染重放与快照恢复；
- **显式回滚**：`ROLLBACK` 丢弃事务工作副本，代码与对象同步回到上一个正确版本。保存为 `tx.sql` 后执行 `java -jar zlang-core/target/z.jar --sql --dir .zrun-tx --file tx.sql`，或直接粘贴到 Web 终端：

```sql
CREATE OR REPLACE CLASS TxDemo (v int DEFAULT 1);
INSERT INTO TxDemo (v) VALUES (42);
BEGIN;
ALTER CLASS TxDemo ADD METHOD guess AS $$public int guess() { return 0; }$$;
RUN CLASS TxDemo CALL guess();
ROLLBACK;
DESCRIBE CLASS TxDemo;
SHOW COMMANDS;
```

```text
ALTERED TxDemo version=2
@1 | OK | 0
ROLLBACK
class | version | fields | methods | objects
TxDemo | 1 | [v:int(slot=0,default=1)] | [] | 1
seq | schemaVersion | normalized
1 | 1 | CREATE OR REPLACE CLASS TxDemo (v int DEFAULT 1)
2 | 1 | INSERT INTO TxDemo (v) VALUES (42)
```

`ROLLBACK` 后类版本回到 1、刚加的方法消失，`SHOW COMMANDS` 里也没有事务内的任何命令——**代码、对象、版本与 WAL 一起回退**，这正是「低容错成本」与「程序自迭代」敢在运行中改写自己的语义保证。

### 延伸演示 · SQL 快速建类 + 程序自迭代

建类 → 加方法 → 立刻调用（不嵌入宿主的独立 CLI 用法）：

```bash
java -jar zlang-core/target/z.jar --sql --dir .zrun-quickstart \
  "CREATE CLASS Counter (value int DEFAULT 10, step int DEFAULT 2); \
   ALTER CLASS Counter ADD METHOD doubleValue AS \"public int doubleValue() { return this.value * 2; }\"; \
   INSERT INTO Counter (value, step) VALUES (10, 2); \
   RUN CLASS Counter CALL doubleValue(); \
   SELECT value, step FROM Counter;"
```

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

程序自迭代：观测 → 改写 → 验证 → 提交，失败一键回退：

```bash
java -jar zlang-core/target/z.jar --sql --dir .zrun-evolve \
  --file examples/self-evolution/self-iterate.sql
```

```text
@1 | OK | 11       <- 第 0 代：观测自身行为
BEGIN; ... ALTER CLASS Evolver DROP/ADD METHOD ...; COMMIT;
@1 | OK | 20       <- 第 1 代：事务内改写自己，达标提交
BEGIN; ... 错误方法体 ...; ROLLBACK;
@1 | OK | 9        <- 第 2 代：错误候选，验证失败整体回滚
@1 | OK | 30       <- 重试达标，再次提交，generation=2
```

Agent 驱动的自我进化闭环见 [`AgentSelfEvolve.java`](examples/self-evolution/AgentSelfEvolve.java)：Agent 读 `DESCRIBE CLASS` + `RUN` 反馈生成补丁，交给同一个事务执行与验证，失败回滚，不留半截代码。完整三代示例与优势对比见 [程序自迭代示例](examples/self-evolution/README.md)。其余能力逐章配程序示例与真实效果见 [《Z 语言：静态类型语言内核与九项特殊能力》](docs/Z-SUPERPOWERS.md)。

> 重跑演示前删除 `.zrun-quickstart` / `.zrun-tx` / `.zrun-evolve` 目录即可从干净状态开始；内嵌 tab 的「重置默认 / 事务回滚」按钮可在不删目录的情况下恢复初始状态。

---

## 语言内核与架构

Z 是一门用 Java 实现的**静态类型语言**：类 Java 语法、八种基础类型、继承/接口/泛型/Lambda/Stream/受检异常/注解，编译为 ZBC3 v10 字节码或由 AST 解释器直接执行；上述特殊能力不是外挂，而是由内核的单一类型系统与统一对象堆自然支撑。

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
                                       │ stdlib：216 个 Z 源码类      │
                                       │ 编译为 ZBC3 v10，内嵌 z.jar   │
                                       └──────────────────────────────┘
```

三条执行路径——**编译执行**（`.z` → `.zbc` → VM）、**源码直跑**（解析 + 类型检查 + AST 解释）、**SQL 实时修改**（DDL 渲染成 Z 源码 → 同一 `Parser + Sema`）共享同一个内核、对象堆与 GC，不会出现两套规则漂移。一个 `zlang-core/target/z.jar` 即为全部运行时（已内嵌 216 个标准类）。

## 类加载、运行逻辑与修改类的完整原理

> 完整原理、元数据字段、事务/并发边界与命令全集见 **[《Z 语言类加载、运行逻辑与修改类：完整图解与原理》](docs/CLASS-LOADING-AND-MUTATION.md)**；设计评估见 [PROJECT-METADATA-DESIGN.md](docs/PROJECT-METADATA-DESIGN.md)。

### 一、类加载：包路径唯一、三级优先级、双生命周期

以「包路径.类名」为全类空间唯一键，按 `标准类 > 扩展类 > app` 优先级占位；**只有 `--project` 显式指定的源码是 app（一次性全量加载、常驻不卸载、可修改），其余未指定源码的类全部是依赖（运行时按需解析、无引用即卸载、只读）**。

```mermaid
flowchart TD
    A["ZHost.startProject(ClasspathSpec)<br/>CLI: --project &lt;dir|.zpak&gt; [--lib ...]"] --> B["Classpath.byPriority()"]
    B --> C1["1. STDLIB 标准类<br/>EMBEDDED 214 类，只读"]
    B --> C2["2. EXTENSION 扩展类<br/>目录/.zpak，只读，SHA-256 校验"]
    B --> C3["3. APP 项目源码<br/>--project 目录/.zpak，可写"]
    C1 --> D["ZClassLoader.index(cp)<br/>包路径唯一 + 优先级占位<br/>只留 ClassIndex.Ref 定位元数据"]
    C2 --> D
    C3 --> D
    D --> E["loadProject(app, index)<br/>剥离被遮蔽类，一次性全量加载 app"]
    E --> F["ZEngine.withDependencyIndex(index)<br/>常驻 base = STDLIB + APP<br/>Parser + Sema 失败拒绝启动"]
    F --> G["SqlEngine.installProjectClasses<br/>仅注册 APP/USER 自有类 + validateAll"]
    D --> H["DependencyCache<br/>运行时 resolve 单个依赖，无引用卸载"]
```

| 规则     | 行为                                                                                            |
| ------ | --------------------------------------------------------------------------------------------- |
| 唯一与优先级 | 同包路径高优先级先占位，低优先级记入 `shadowed` 并从 app 源码剥离；同优先级重复报冲突，不静默覆盖                                     |
| 生命周期   | 项目源码一次性全量加载、常驻不卸载、可 SQL 修改；依赖只建索引，运行时按需装载，对象 GC 后卸载                                           |
| 只读     | `origin != APP` 强制 `readonly=true`；`z.std.*` 保留前缀兜底；`ClassDef` 5 字段是 SQL Catalog 投影           |
| 兼容     | 旧 `.zclass` 缺元数据字段时补默认值；`project.manifest` 可校验依赖哈希                                            |
| 导出     | `EXPORT PROJECT TO <dir> [INCLUDE DATA] [OVERWRITE]`：从 Catalog 单向导出 `.z` 源码树 + 清单，临时目录校验后原子替换 |

### 二、运行逻辑：常驻基类 + 按需依赖 + 共享对象堆与 GC

```mermaid
flowchart LR
    subgraph 入口
        CLI["CLI / Web 三模式"]
    end
    subgraph 宿主 z.host
        HOST["ZHost<br/>startProject · load · run · sql · shell<br/>syncEngineView"]
    end
    subgraph 内核
        ENG["ZEngine → EngineKernel<br/>Parser + Sema<br/>Interpreter / ZBC3 Vm"]
        BASE["常驻 base<br/>STDLIB 214 类 + APP 项目类"]
        DEP["DependencyCache<br/>按需 resolve · Vm 可变类表 · 卸载"]
    end
    subgraph 数据平面 z.db.data
        SQL["SqlEngine<br/>exec → checkWritable → dispatch"]
        CAT["Catalog<br/>USER 类 ClassDef"]
        HEAP["ObjectStore + ObjectHeap<br/>ZObject(oid, className, fields) + 标记清除 GC"]
        DISK[".zrun<br/>zclass / zdata / WAL / snapshot"]
    end
    CLI --> HOST
    HOST --> ENG
    HOST --> SQL
    ENG --> BASE
    ENG <--> DEP
    SQL --> CAT
    SQL --> HEAP
    SQL --> DISK
    CAT -->|"渲染 Z 源码 / DDL 后同步执行视图"| HOST
    ENG <-->|"同一 ObjectTable / OID"| HEAP
```

- **源码可见 Catalog**：`catalogSourcePrefix()` 把 `Catalog` 类渲染成 Z 源码拼到用户程序前；SQL 改类后 `syncEngineView()` 重建执行视图，`runMain()` 立即看到新定义；
- **统一对象堆与 GC**：`main()` 中 `new` 的对象与 `INSERT` 的对象共享 OID；`ObjectHeap.adopt()` + `Vm.rootSource()` 让解释与字节码两条路径的对象都参与标记-清除，**类常驻 ≠ 对象常驻，项目数据也可回收**；
- **依赖按需与卸载**：`unloadUnusedDependencies()` 先触发对象 GC，再以 `ObjectStore` 存活对象的 `className` 为依据从 `Vm` 类表卸载无引用的依赖类；
- **Web 三模式**：独立 JVM 进程实现一次性自然退出（无 PID）、常驻服务带 PID 可发交互命令或停止、纯交互 REPL。

```bash
java -cp zlang-core/target/z.jar z.Launcher --project <目录或.zpak> [--lib <目录或.zpak>...]
```


### 三、修改类：权限 → 校验 → 事务 → 对象就地迁移

```mermaid
flowchart TD
    A["SqlEngine.sql(command)"] --> B["SqlParser.parseOne → SqlAst.Command"]
    B --> C["checkWritable（解析后、dispatch 前）<br/>z.std.* 保留前缀 / readonly 类 → 直接拒绝<br/>不写 WAL、不污染事务"]
    C --> D{"BEGIN / COMMIT / ROLLBACK / DDL·DML"}
    D -->|BEGIN| E["深拷贝 Catalog + ObjectStore<br/>第二个 BEGIN 报「事务已开启」"]
    D -->|"ALTER CLASS"| F["version+1 + 对象就地迁移<br/>ADD/DROP/MODIFY FIELD · ADD/DROP/REPLACE METHOD"]
    F --> G["探针类校验 + validateAll<br/>全 Catalog 渲染 → Parser + Sema"]
    D -->|"INSERT / UPDATE / DELETE / CALL"| H["直接改 ObjectStore 字段"]
    G -->|失败| I["丢弃事务，失败命令不进 WAL"]
    G -->|通过| J["暂存/写 WAL"]
    H --> J
    D -->|COMMIT| K["全量 validateAll → 写 WAL → 原子换引用 → 落盘"]
    D -->|ROLLBACK| L["丢弃事务副本，代码与对象一起回退"]
```

| 改类命令 | 对已有对象数据的连带影响 |
|---|---|
| `ADD FIELD f T DEFAULT v` | 该类全部已有对象写入 `f = v` |
| `DROP FIELD f` | 该类全部对象删除该字段并重排 slot |
| `MODIFY FIELD f T1→T2` | 逐对象 checked 转换，溢出则整事务失败 |
| `ADD / DROP / REPLACE METHOD` | 老对象下次 `CALL`/`RUN` 立即执行新逻辑 |

**同一事务内可混着改类与改数据**：`BEGIN` 后 `ALTER CLASS ... ADD FIELD`、`UPDATE`、`INSERT` 一起执行，`COMMIT` 先做全量 `Parser + Sema` 校验、再写 WAL、最后原子安装；任一失败或 `ROLLBACK` 则类版本、方法体、对象字段一起回退。并发上是**单活动事务 + 两层 `synchronized` 锁**，效果等价于 Serializable，无 MVCC 与跨进程文件锁。

## 快速开始

环境：**JDK 1.8+**（自带 Maven Wrapper，无需安装 Maven）。

```bash
git clone https://gitee.com/zhouzuoli/zlang.git
cd zlang
./mvnw clean verify                              # 构建 + 全部 283 个 JUnit 用例（首次约 1–2 分钟）
java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z  # 源码直跑
bash stdlib/test.sh                              # 61 个 Z 源码级标准库测试
```

Windows PowerShell / CMD 使用 `.\mvnw.cmd clean verify`。当前 Web 工作台（唯一入口 z main，兼容 Spring 风格配置）：`cd zlang-web && bash run.sh`，浏览器打开 `http://127.0.0.1:28080`；详见 [ZLIB-MIGRATION.md](docs/ZLIB-MIGRATION.md)。历史「内嵌 / 导入 Jar」演示台接口已归档到 `zlang-web/legacy-java/`。

## Z 语言语法与 SQL 操作

> 下面两段是可直接运行的最小片段；**完整语法（类型/运算、控制流、类与继承、泛型、异常、注解、Lambda、标准库）与 SQL 全部命令（建类、对象 CRUD、schema 与改方法、事务与 WAL、元数据）请跳转到 [Z 语言语法、操作与 SQL 操作完整示例手册](docs/Z-SYNTAX-SQL-COOKBOOK.md)**，每条示例均附实测输出。

**Z 语法片段**（节选自 [`examples/cookbook/01-types-ops.z`](examples/cookbook/01-types-ops.z)）：

```z
public static void main() {
    byte b = 1; short s = 2; int i = b + s; long l = i + 3L;
    float f = 1.5f; double d = f + 2.0d; char c = 'A'; boolean ok = true;
    String text = "Z" + "SQL";
    print("byte=" + b + " short=" + s + " int=" + i + " long=" + l);
    print("string=" + text + " cmp=" + (d > 3.0));
}
```

```bash
java -cp zlang-core/target/dev.zlang-zlang-core-0.9.2-beta.jar z.SourceMain examples/cookbook/01-types-ops.z
# byte=1 short=2 int=3 long=6
# string=ZSQL cmp=true
```

**SQL 操作片段**（节选自 [`examples/cookbook/sql-cookbook.sql`](examples/cookbook/sql-cookbook.sql)）：

```sql
CREATE CLASS Book (title char DEFAULT 'A', price int DEFAULT 10);
INSERT INTO Book (title, price) VALUES ('A', 20) RETURN OID;
ALTER CLASS Book ADD METHOD discount AS $$public int discount(int off) {
  this.price = this.price - off;
  return this.price;
}$$;
CALL @1.discount(5);
BEGIN;
UPDATE Book SET price = 99 WHERE OID = @1;
ROLLBACK;
SELECT OID, price FROM Book;
```

```bash
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.2-beta.jar --sql --dir .zrun-cookbook --fresh --file examples/cookbook/sql-cookbook.sql
# ALTERED Book version=2
# CALL discount -> 15
# ROLLBACK
# OID | price
# @1 | 15
```

| 想查什么 | 跳转查看 |
|---|---|
| Z 语法 + 每条示例的真实输出 | [完整手册 · 第二章](docs/Z-SYNTAX-SQL-COOKBOOK.md) · [5 个 `.z` 示例](examples/cookbook/) |
| SQL 操作全过程 + 命令全集速查表 | [完整手册 · 第三章](docs/Z-SYNTAX-SQL-COOKBOOK.md) · [sql-cookbook.sql](examples/cookbook/sql-cookbook.sql) |
| Z + SQL 混输 / 嵌入式调用 / 已知边界 | [完整手册 · 第四～六章](docs/Z-SYNTAX-SQL-COOKBOOK.md) · [shell-session.zsh](examples/cookbook/shell-session.zsh) |

## Web 演示效果

> 说明：以下为历史 zlang-web 演示台界面说明；当前 `zlang-web` 已迁移为 zlib 工作台 + 原版 OmniCode 界面，见 [docs/ZLIB-MIGRATION.md](docs/ZLIB-MIGRATION.md)。

启动 Web 演示台后访问 `http://localhost:8080`，顶层提供「Z + SQL 交互终端」「运行态」「内嵌」「关于 Z」四个入口（详见 [docs/WEB-DEMO.md](docs/WEB-DEMO.md)）：

**内嵌 · 真实接口示例**：默认 Z 脚本与固定对象 `@1`、按 OID 手动调用、SQL 实时改类，一键演示完整链路并显示每步真实 `/embed/*` 请求与响应；改类后同一对象无需重启即执行新逻辑（接口详见 [嵌入式 API](docs/EMBEDDED-API.md)）。

![内嵌 tab：SQL 改类后同一对象执行新代码](demos/screenshots/04-embed-live-reclass.png)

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
| **事务型静态语言（TSL）：静态类型 + 数据库事务级实时改类（首创定位）** | 类定义、方法体源码与对象堆统一在 SQL 数据平面；`BEGIN/COMMIT/ROLLBACK` 同时覆盖代码与数据，类 `version` + WAL 命令日志可追溯重放；运行中改类先经 `Parser + Sema` 全量校验、原子安装，老对象不重建、服务不重启，失败一键回退（[示例](examples/self-evolution/README.md)） |
| **内嵌 + Spring 实时改类（首要演示）** | `z.jar` 嵌入 Java/Spring，启动 SQL 初始化并固定持有 ZObject；HTTP 接口按 OID 调用，SQL 改类方法后同一对象无需重启即运行新代码；支持纯内存与指定路径持久化、多套实例并存（[示例](examples/embed/ZEmbedDemo.java) · [接口](docs/EMBEDDED-API.md)） |
| 单一内核 | 类 Java 语法与历史 v1 语法解析到同一 AST，解释器与 ZBC3 字节码 VM 双模式逐字节一致 |
| 现代语言特性 | 继承/接口/`default` 与 `static` 方法、泛型（通配符/diamond/有界）、嵌套类与匿名类、`enum`/`switch`、注解与元注解、Lambda 与函数式接口、`Stream`、varargs、multi-catch、受检异常强制检查、`assert`、`try-with-resources`、`synchronized` |
| 标准库 | 216 个 Z 源码类：`std.lang`/`std.util`/`std.util.function`（Java 8 全部 43 个接口）/`std.time`（Java 8 日期时间）/`std.io`/`std.net`/`std.codec`/`std.regex`/`std.json`/`std.concurrent`/`std.reflect`/`std.test` 等，编译产物内嵌进 `z.jar` |
| SQL 数据平面 | `CREATE/ALTER/DROP CLASS`、字段类型迁移、对象 CRUD、`CALL`、`RUN`、事务/WAL/快照恢复；SQL 建的类对源码直接可见 |
| 统一交互 shell | `--shell` 与 Web 控制台提供持久化 Z + SQL 一体 REPL：变量/函数跨输入保留、历史不重放、裸表达式回显、`@OID` 直接引用 SQL 对象，共享同一 `ObjectStore` |
| zdb 与 Web | 统一门面 `ZdbDataEngine` 同时承载对象数据面板与关系表；Spring Boot Web 演示台提供源码树、SQL 控制台与堆关系图 |
| 安全边界 | 文件/网络能力运行期默认拒绝，需宿主通过 `--fs-root`/`--net` 或 `ZEngine.withCapabilities` 显式授权；受限反射禁止触达宿主 Java 类 |

## 适用场景与不适用场景

**适合**：Agent 自主迭代 / 自我进化的可编程执行底座、需要运行时 schema 演化 / 热更新的嵌入式脚本引擎、业务规则 DSL 内嵌、可持久化对象平面与内存关系表一体的原型、语言内核与编译原理教学演示。

**暂不适合**：追求极致执行性能或最小运行时体积的场景、需要成熟第三方生态与完整 Java 8 类库覆盖的生产系统、需要复杂 SQL（`JOIN`/子查询/`ORDER BY`/聚合）或完整 Java 反射 API 的项目。详见 [docs/PROJECT-STRUCTURE.md](docs/PROJECT-STRUCTURE.md#当前状态与边界)。

## 下一步去哪里

| 你是… | 从这里开始 |
|---|---|
| 学语法 / 查 SQL 操作 | **[语法与 SQL 完整示例手册](docs/Z-SYNTAX-SQL-COOKBOOK.md)** · [可运行示例集](examples/cookbook/) |
| 第一次使用 | [快速开始](docs/QUICKSTART.md) · [语言与 SQL 特性全览](docs/FEATURES.md) |
| 查命令 / 示例 | [CLI 参考](docs/CLI-REFERENCE.md) · [语法与 SQL 完整示例手册](docs/Z-SYNTAX-SQL-COOKBOOK.md) · [示例清单](examples/README.md) · [Web 演示台](docs/WEB-DEMO.md) |
| 集成到宿主 | [嵌入式 API（纯内存 / 指定路径持久化）](docs/EMBEDDED-API.md) · [公共 API 稳定性政策](docs/API-STABILITY.md) · [架构总览](docs/ARCHITECTURE.md) |
| 参与贡献 | [贡献指南](CONTRIBUTING.md) · [AI 维护规则](AGENTS.md) · [文档索引](docs/README.md) |

完整文档索引见 [docs/README.md](docs/README.md)，设计规格见 [spec/](spec/)。

## zlib 能力演示与推荐 Beta 之后第一个完整的 Z 内部业务框架

> [`zlang`](https://gitee.com/zhouzuoli/zlang) 提供语言内核与嵌入式能力；[`zlib`](https://gitee.com/zhouzuoli/zlib) 回答的是**用 Z 语言写出完整后端服务，并让任意业务类改完之后仍被 Spring 式 IoC 容器管理、被 MVC 注册为路由，失败还能整体事务回滚**。它不是「在 Java 里嵌一段 Z 脚本当规则/公式用」，而是把 Web 容器、IoC、MVC、日志、MyBatis 注解层、连接池、JDBC 与内存库 `zdb` 全部用 Z 源码实现。

**公开发行：`v0.9.1-beta`（2026-12-30）** · 完整地址 <https://gitee.com/zhouzuoli/zlib> · 标签 `v0.9.1-beta` · 一键发行包 `dist/zlib-v0.9.1-beta.zip`（含 `SHA256SUMS.txt`）· 工程代码 MIT，内嵌 `lib/z.jar` 沿用 Apache-2.0。
**最新主干（2026-12-31）**：159 个 `.z`、48 个运行态 HTTP 路由、16 个 IoC Bean、216 个内嵌标准类、ZBC3 v10，`bash test.sh` 16/16 通过。

| 维度 | 最新主干已交付 |
|---|---|
| 全 Z 化 | 159 个 `src/**/*.z`，无 Java 业务代码；仅依赖单个 `lib/z.jar`（零第三方依赖） |
| 框架闭环 | Tomcat 式容器、Spring 式 IoC/MVC（15 个运行期注解、16 个单例 Bean 含 `@Mapper` 代理）、分级日志、MyBatis 注解层、`JdbcTemplate`、连接池与内存库 `z.zdb` |
| **在线发布（核心）** | `POST /api/framework/publish` 单类、`POST /api/framework/publish/batch` 多类变更集原子发布；支持类间互相依赖与无注解类；内核同步注解与反射元数据，框架同步 BeanDefinition / `@Autowired` / Controller 路由；任一步失败按逆序整体回滚 |
| 接口与工作台 | 48 个运行态 HTTP 路由；基于 `zlite + zedit` 的 6 页签统一工作台（项目介绍、数据库、API、全量代码、AST 类持有树、业务演示与新增），保留 `/repl.html` |
| 动态业务 | `dynamic/*.z` 提供 `public static String handle(String args)`，保存经真实 `ast.parse` 校验，无需重启经 `GET/POST /api/business/{name}` 调用 |
| 验证 | `bash test.sh` 16/16 Z 源码级测试通过；HTTP 端到端 CRUD、变更集发布与失败回滚、6 页签 0 控制台错误 |

### 重点演示什么

1. **一键启动统一工作台**：`bash run.sh` → `http://127.0.0.1:28080`，一屏看清 48 路由 / 16 Bean / 216 标准类 / 连接池状态。
2. **全 Z 业务闭环**：`@Mapper` 注解 → `SqlParser` → `MapperProxy` → `JdbcTemplate` → 连接池 → JDBC 原生 → `ZdbDriver` → `z.zdb`，在「API 接口」页签直接发请求测试。
3. **在 Z 里内嵌 Z**：`dynamic/*.z` 保存即校验生效，`GET/POST /api/business/{name}` 直接调用，执行链经 `Host.call → ZHost → ZEngine`。
4. **核心演示：改完类仍被 IoC/MVC 管理，且类与 Bean 同事务回滚**：一次提交无注解工具类 + `@Service` + `@RestController` 三个互相依赖的类 → 新路由立即返回 `batch-v1`，批量更新后返回 `batch2-v2`；提交含语义错误的变更集 → 返回 `ok:false` 并整体回滚，旧 Bean、旧路由与旧接口全部保持 `batch2-v2`。
5. **AST 类持有树与 Z + SQL 终端**：`ast.tree` 原生解析 185 个 AST 类（注解 / 字段 / 方法 / 行号），`/repl.html` 可与运行态类与对象直接交互。

![zlib 统一工作台 · 项目介绍](demos/screenshots/07-zlib-workbench-home.png)

![zlib 统一工作台 · API 接口](demos/screenshots/08-zlib-api-routes.png)

![zlib 统一工作台 · 业务演示与新增](demos/screenshots/09-zlib-live-business.png)

> **机制速览**：zlang `zclass.commit/dropAll` 负责多类语义校验、原子安装、注解与反射元数据同步；zlib `BusinessPublisher` + `publishBatch` 负责 IoC 两阶段注册注入、路由重建与失败逆序恢复。完整步骤与命令见 **[zlib 能力演示与推荐指南](docs/ZLIB-DEMO-GUIDE.md)**，设计与边界见 `zlib/docs/BUSINESS-PUBLISH.md`，含可跳转目录的 CSDN 完整推荐文见 `zlib/docs/CSDN-zlib-推荐文章.md`（另附图片内嵌可直接粘贴版 `zlib/docs/CSDN-zlib-可直接粘贴.html`）。

**依赖与同步**：`zlib` 主干配套 `zlang` 的 `v0.9.x` 主干（ZBC3 v10、216 个 Z 源码标准类内嵌于 `lib/z.jar`）；现已将 zlib 全栈功能迁移到 `zlang-web/src/main/z` + `resources/`，与 `zlang-core/target/z.jar` 共用同一内核 jar。独立仓库仍可通过 `bash sync-lib.sh ../zlang` 同步内核。

**启动**：解压发行包后 `bash run.sh`（Windows 双击 `run.bat` / IDEA 运行配置 `Zlib Web Demo`），访问 `http://127.0.0.1:28080`（需 `--net --process --fs-root .` 显式授权）。控制器、Bean、业务逻辑、DAO 乃至框架组件本身都是 Z 类，发布后继续由容器管理，校验失败整体回滚，服务不重启。

**限制与依赖边界**：Z 目前无 Maven/npm 式第三方包生态，引入外部能力只有三条路径——① 用 Z 源码自行实现（`zlib` 全框架即如此，类与方法可纳入 TSL 事务在线改类与回滚）；② 通过 [TSL-J8](#tsl-j8java-8-及以下-jar-加载支持范围与限制) 导入 Java 8 及以下 jar（`major ≤ 52`，不支持 `invokedynamic`、`jsr/ret`、`tableswitch/lookupswitch`、完整 Java 反射、动态代理、JNI/Unsafe 与未映射 `java.*`）；③ 经 `NativeRegistry` / `std.host.Host` / `ZEmbed` 桥接宿主，但 `extern` 降级调用**不受 Z 事务回滚保护**。此外默认存储为单机内存库 `zdb`，SQL 不支持 `JOIN` / 子查询，尚未内建持久化业务存储、鉴权限流、多租户与集群；框架 API 随 `zlang` 主干演进，未冻结兼容性承诺，不提供生产 SLA。

**推荐给**：想读轻量框架源码的人、关注 TSL 与在线演化语言的人、需要简单业务快速原型与实时改代码的人、做教学演示或 Agent 自迭代（观测 → 改写 → 静态校验 → 提交 / 回滚）实验的人。完整演示步骤见 [ZLIB-DEMO-GUIDE.md](docs/ZLIB-DEMO-GUIDE.md)，7 张运行截图见 `zlib` 仓库 `docs/csdn-shots/`，设计记录见 `docs/ZLIB-FRAMEWORK-DESIGN.md`。

## 作者与关联项目

以下概念、协议与项目均为作者本人提出或开发，仓库均在 Gitee 账号 https://gitee.com/zhouzuoli 下：

| 类型 | 名称 | 简介 | 仓库 |
| --- | --- | --- | --- |
| 首创概念 | **事务型静态语言（TSL）**（Transactional Static Language） | 静态类型检查 + 数据库级严格事务 + 运行中实时改类合入语言内核，即本仓库 `zlang` | [zlang](https://gitee.com/zhouzuoli/zlang) |
| 提出协议 | **MUCP v1.0.0**（Model Unified Connection Protocol） | 面向 AI Agent / 模型运行时的统一接入控制协议：管「连得上、认证过、会话在、能力可移交」，补齐 MCP 之下的探测、驱动、登录与会话托管层，内置 4 类连接器与 45 个型号 | [mucp](https://gitee.com/zhouzuoli/mucp) |
| 提出概念 | **WWAIC**（Whole-Week AI Engineering，全周项目 AI 工程） | 一周内将项目完整上下文一次性交给 AI、直接生成可运行完整系统的开发范式，首个实证为 CodeStats | [CodeStats](https://gitee.com/zhouzuoli/code-stats) |
| 项目 | **CodeStats** | 完全自研的轻量级 Java Web 平台：Mini Tomcat / Mini Spring / Mini MVC / Mini MyBatis，集成 zdb、zlang 运行态、MUCP、AI Agent、3D 可视化与工具台 | [code-stats](https://gitee.com/zhouzuoli/code-stats) |
| 项目 | **Omni Agent**（omni-code） | Spring Boot 后端驱动的 Java Agent：77 项自有 `domain.action` 能力、分层记忆、对抗验证与结构化 AST 编辑 | [omni-code](https://gitee.com/zhouzuoli/omni-code) |
| 项目 | **zlib** | `v0.9.3-beta` 已迁入 `zlang-web`；182 个 `.z`、88 个路由、`zlite + zedit` 7 页签工作台 + 与 `omni-code` 完全一致的 OmniCode 界面，配置归拢 `resources/`，已迁入 `zlang-web`（唯一默认入口 z main，兼容 Spring 风格配置；zlib 保留单独 z 入口），见 [ZLIB-MIGRATION.md](docs/ZLIB-MIGRATION.md) | [zlib](https://gitee.com/zhouzuoli/zlib) · [演示指南](docs/ZLIB-DEMO-GUIDE.md) |
| 项目 | **zedit** | 纯 JS 零依赖统一前端基座：模型驱动块级编辑器 + Agent 流式对话工作台 + 可视化组件，单文件 `zedit.min.js` | [zedit](https://gitee.com/zhouzuoli/zedit) |
| 项目 | **zlite** | 纯 JS 类 Vue 响应式前端框架：模板编译、组件化、路由、71 个 UI 组件与 107 枚 SVG 图标，单文件 `zlite.min.js` | [zlite](https://gitee.com/zhouzuoli/zlite) |
| 项目 | **zlang** | Z 语言内核、216 个 Z 源码标准类、`ZEmbed` 嵌入式与 Spring 内嵌实时改类演示、Web 演示台 | [zlang](https://gitee.com/zhouzuoli/zlang) |

## 贡献与许可

欢迎 Issue 与 PR，请先阅读 [CONTRIBUTING.md](CONTRIBUTING.md) 与 [行为准则](CODE_OF_CONDUCT.md)。

本项目采用 **Apache-2.0**（见 [LICENSE](LICENSE)）：允许自由使用、修改、分发与商用（含闭源产品），需保留版权与许可证声明、标注修改过的文件，并附带 LICENSE 副本；专利授权与免责条款见 LICENSE 全文。持续集成验证命令见 `.github/workflows/ci.yml`。
