# Z 语言发行说明

## v0.9.3-beta（当前版本）

> 公开测试版（Beta）。组织标识 `dev.zlang`，版本 `0.9.3-beta`，ZBC3 v10，`z.stdlib 3.5.0`，216 个 Z 源码标准类；Git 标签 `v0.9.3-beta`。
> **本版本核心：三种运行形态的真实场景演示 + 三个独立发行包 `zlang` / `web` / `zweb`**，全部基于当前仓库真实项目代码与运行态服务，附 4 张真实运行截图（详见 [三场景演示文档](docs/THREE-SCENARIOS.md)）。

### 这次发行包含什么（三个包）

| 包 | 文件 | 说明 |
|---|---|---|
| **zlang**（内核） | `dev.zlang-zlang-core-0.9.3-beta.jar`（兼容别名 `z.jar`） | 零第三方依赖内核 fat jar，内嵌 216 个 Z 标准类、ZBC3 v10；`ZEmbed` / `ZEngine` / CLI / TSL-J8 导入导出 |
| **web**（三场景演示台） | `dev.zlang-zlang-web-embed-0.9.3-beta.jar` | Spring Boot Web 演示台（8080）：真实演示「① 内嵌脚本」「② 内嵌 Spring」，并真实探测「③ Z 语言服务自己」；含 `/embed/*` 与 `/api/scenarios/*` 真实接口、TSL-J8 示例 jar 与 4 张实拍截图 |
| **zweb**（z + zlib + 前端整合包） | `dist/zweb-v0.9.3-beta.zip` | 解压即跑：`lib/z.jar` + `src/main/z/`（zlib 全栈纯 Z 实现）+ `resources/`（配置与 zlite/zedit/原版 OmniCode 前端）+ `run.sh`，**唯一 z main 入口**（28080），兼容 Spring 风格配置、不启动 Java Spring 容器 |
| **整包** | `dist/zlang-v0.9.3-beta.zip`、`dist/web-v0.9.3-beta.zip`、`dist/zweb-v0.9.3-beta.zip`、`dist/zlang-suite-v0.9.3-beta.zip` | 独立包与整包均附 `SHA256SUMS.txt` 与启动脚本 |

### v0.9.3-beta 相对 v0.9.2-beta 的主要变化

- **三种运行形态真实演示**（`web/` 新模块 + `docs/THREE-SCENARIOS.md`）：
  - **内嵌脚本**：`ZEmbedService` 执行 `embed-init.sql` 并固定持有 ZObject，SQL 实时改类 / 回滚后同一对象按新定义分派（`v1: hello ZLang` → `v2: 你好 ZLang` → `times(21)=42` → `ROLLBACK` 恢复）；
  - **内嵌 Spring**：`ZEmbedController` + `ZScenarioController` 提供 `/embed/*` 与 `/api/scenarios/*` REST 边界，演示页「一键跑 Spring 内嵌链路」逐步展示 8 步真实请求与响应；
  - **Z 语言服务自己**：`zweb` 由 `z.engine.Main` 单一入口运行纯 Z 全栈服务，88 路由 / 18 Bean / 182 `.z` / 13 项 OmniCode 能力，原版 `omni-code` 界面与 `Zedit.mountWorkbench` 完全一致；`web` 通过 `/api/scenarios/zweb/probe` 真实探测其运行态。
- **zlib 全栈迁入 zlang-web**：IoC / MVC / MyBatis / 连接池 / JDBC / zdb / 动态业务变更集事务发布 / 统一工作台全部纯 Z 实现；配置与前端归拢 `zlang-web/resources/`，`sources.roots`、`business.root` 可配置；日志路径改为相对 fs-root 沙箱解析。
- **单一入口收拢**：`zlang-web` 移除 Java Spring 容器启动，仅保留 `ZWebApplication` 转调 `z.engine.Main`，自动定位 `zlang-web` 模块根（IDEA 以仓库根为工作目录可直接运行）；Spring 仅体现在 `application.properties` 等配置格式兼容。

### 快速启动

```bash
# 内核 CLI
java -jar dev.zlang-zlang-core-0.9.3-beta.jar --help

# Web 三场景演示台（8080）
java -jar dev.zlang-zlang-web-embed-0.9.3-beta.jar
# http://127.0.0.1:8080/?tab=overview

# zweb 整合包（28080，z + zlib + 前端）
cd zweb && bash run.sh
# http://127.0.0.1:28080/
```

### 本版本验证结果

- `./mvnw verify`：内核 249 + web 42 JUnit 用例通过；zlib 迁入的 Z 源码级测试 `zlang-web/test.sh` **17 通过, 0 失败**（169/169 类库单元）。
- 真实服务验证：`/embed/info` → `mode=memory, classes=7, fixedOid=1`；`/embed/object/call` 改类前后返回 `v1: hello ZLang` → `v2: 你好 ZLang`；`/api/scenarios/zweb/probe` → `ok=true` 且 OmniCode 13 项能力；zweb `/api/framework/overview` → 88 路由 / 18 Bean / 182 `.z` / 198 AST 类。
- 真实截图：`demos/screenshots/v093-00-overview.png`、`v093-01-embed-script.png`、`v093-02-embed-spring.png`、`v093-03-zweb-service.png`。

---

## v0.9.2-beta（当前版本）

> 公开测试版（Beta）。组织标识 `dev.zlang`，版本 `0.9.2-beta`，ZBC3 v9，`z.stdlib 3.5.0`，214 个 Z 源码标准类；Git 标签 `v0.9.2-beta`。**本版本核心新增 TSL-J8：Java 8 及以下 jar 加载与双向互操作**，自 `feat/tsl-java8` 分支合入 `master`；其余能力沿用 v0.9.1-beta（历史说明见下文）。

### 这次发行包含什么

| 包（Maven 坐标） | 发行 jar | 说明 |
|---|---|---|
| `dev.zlang:zlang-core:0.9.2-beta` | `dev.zlang-zlang-core-0.9.2-beta.jar`（兼容别名 `z.jar`） | 语言内核 + 统一数据引擎可执行 fat jar（约 930 KB），**零第三方依赖**，内嵌 214 个 Z 标准类；`ZEmbed` 与 TSL-J8 反编译器 / 导出器、`--jar` / `--run-jar` / `--export-java` |
| `dev.zlang:zlang-web-demo:0.9.2-beta` | `dev.zlang-zlang-web-demo-0.9.2-beta.jar` | Spring Boot Web 演示台 fat jar（约 18 MB），含「内嵌」与「导入 Jar」两个同级演示页签、示例 jar 与全部 HTML/JS 资源 |
| `dist/zlang-v0.9.2-beta.zip` | 整包（含上述两个 jar、源码、示例、文档与 `SHA256SUMS.txt`） | 开箱即用发行包，附 `start-cli.sh/.bat` 与 `start-web.sh/.bat` |
| `examples/j8/` | `j7-demo.jar`、`j8-demo.jar`、`j8-coverage.jar`、`j8-shop.jar`（5 类）、`j8-incompatible.jar` | 覆盖 Java 7 / Java 8、try/catch、数组、extern 降级、多类业务场景与不兼容 jar 拒绝安装 |
| `docs/` `README.md` `llms.txt` | `docs/TSL-J8-DESIGN.md`、`examples/j8/README.md`、README「TSL-J8：Java 8 及以下 jar 加载（支持范围与限制）」 | 设计边界、接口参数、支持范围、降级策略与明确限制 |
| `demos/screenshots/` | `05-jar-import-live-reclass.png`、`06-jar-incompatible-error.png` | 「导入 Jar」页签真实交互截图：5 类导入与改类前后业务结果对比、不兼容 jar 拒绝安装 |

### v0.9.2-beta 相对 v0.9.1-beta 的主要变化

- **TSL-J8：Java 8 及以下 jar 加载（核心 `zlang-core`）**：`.jar`（`major ≤ 52`）离线解码为 Z AST，与 `.z` 源码、`.zbc` 字节码共享 `Parser + Sema`、`Catalog + ObjectStore`、WAL 事务与解释器 / ZBC3 执行；**不加载 `.class` 到 JVM**，导入类可被 SQL 事务实时改类、新增类、回滚，也可反向导出 Java 8 源码。
- **版本门禁放宽为 Java 8 及以下**：`JarImporter.isSupportedMajor(major) => major <= 52`（不再限定 major=52），`examples/j8/j7-demo.jar`（Java 7，major=51）实测与 `java -jar` 输出逐字一致；低版本若含未实现指令仍按指令门禁拒绝。
- **不兼容 jar 原子拒绝安装**：`Java8ToZAst.Result.requireCompatible()` 在任何 `Catalog` / REPL 替换前检查 `unsupported`，`POST /embed/jar` 返回 `ok=false` 与明确错误清单，已加载业务类与事务状态不变。
- **独立「导入 Jar」演示页签与正常业务 API**：与「内嵌」同款同级布局，左栏「导入 jar」与「SQL 新增类 / 修改类 · 加载 Z 源码」同级，右栏「所有类 · 持有树 + 源码」与「业务 API 请求」同级；`GET /embed/business/order?level=2`、`GET /embed/business/invoice?level=2` 为正常 Spring 业务接口，用于观察改类前后业务结果（`SHOP[2] CNY SUB:250 DIS:25 TOTAL:225` → 改 `ShopRule` 后 `SHOP[2] USD SUB:250 DIS:125 TOTAL:125` → `ROLLBACK` 恢复）。

### TSL-J8 支持范围

| 维度 | 已支持 |
|---|---|
| 版本门禁 | **Java 8 及以下（`major ≤ 52`）**，含 Java 7（major=51）等低版本；`major > 52` 直接拒绝 |
| 语法与指令 | 常量、局部 / 字段 / 静态字段、算术与位运算、比较与移位、`if/else`、`for`/`while`、三元、`break`/`continue`、一维与多维数组、构造器与 `new`、方法调用与继承、`try/catch/throw` 与异常表、`String` 拼接 |
| 标准库映射 | `StdlibMapper` **47 个 `java.*` 类**（`java.lang` 27、`java.io` 4、`java.util` 16）+ **4 个 String 方法名差异**（如 `toUpperCase → toUpper`）；jar 内非 `java.*` 类以短名纳入统一 `Catalog` |
| 白名单降级 | `java.lang.Math` 11 个与 `java.lang.System` 2 个静态方法，共 **13 个** 经 `NativeRegistry` 白名单降级为 `extern`（`math.abs`、`time.millis` 等）；`coverage().transactionSafe=false` 明确标记不受事务回滚保护 |
| 互操作入口 | `--jar` / `--run-jar` / `--export-java`、`ZEmbed.loadJar` / `loadJarBytes`、`POST /embed/jar` + `POST /embed/sql` 事务改类与回滚 |

### TSL-J8 明确限制

| 限制 | 说明 |
|---|---|
| 版本上限 | 不支持高于 Java 8 的 class（`major > 52`）；Java 8 lambda / 方法引用产生的 `invokedynamic` 亦不支持，以 `examples/j8/j8-incompatible.jar`（major=55 + `invokedynamic` opcode=186）演示拒绝安装 |
| 指令缺口 | `jsr / ret`、`tableswitch / lookupswitch`、非结构化跳转、栈重排指令暂不支持，导入时列入 `unsupported` 并拒绝安装 |
| 标准库与反射 | 未映射 `java.*` 类、`java.lang.reflect.*`、动态代理、JNI / Unsafe、任意 `invokedynamic` bootstrap、运行时生成字节码均不支持 |
| 事务边界与命名 | `extern` 降级调用不受 Z 事务回滚保护；jar 内类以短名纳入 `Catalog`，不同包同名类会冲突 |
| 运行定位 | 「可纳入 TSL 事务实时改写的 Java 8 及以下可表达子集 + 双向源码转换」，无 JIT，不替换 JVM 运行任意大型 Java 工程 |

### 入口速览

```bash
# CLI：入口检查、Z 指令执行（--verbose 输出兼容清单）、反向导出 Java 8 源码
java -jar dev.zlang-zlang-core-0.9.2-beta.jar --jar examples/j8/j8-demo.jar
java -jar dev.zlang-zlang-core-0.9.2-beta.jar --run-jar examples/j8/j7-demo.jar --verbose
java -jar dev.zlang-zlang-core-0.9.2-beta.jar --run-jar examples/j8/j8-shop.jar --verbose
java -jar dev.zlang-zlang-core-0.9.2-beta.jar --export-java examples/v2/main.z -o target/j8-export

# Web：打开 http://localhost:8080 →「内嵌」或「导入 Jar」页签
java -jar dev.zlang-zlang-web-demo-0.9.2-beta.jar
```

### 本版本验证结果

- `./mvnw verify`：**core 249 + web 42（1 skipped）** JUnit 用例通过，0 失败 0 错误；含 `JarImporterTest`、`Java8ToZAstTest`、`JavaSourceEmitterTest` 与 `ZEmbedControllerTest` 全部 TSL-J8 用例
- CLI 实测：`--run-jar j7-demo.jar` 输出 `J8:15`、`--run-jar j8-shop.jar` 输出 `SHOP[2] CNY SUB:250 DIS:25 TOTAL:225`，与 `java -jar` 逐字一致
- Web 端到端：`j8-shop.jar` 5 类导入 → 正常业务请求 → 事务改 `ShopRule` 后业务结果变化 → `ROLLBACK` 恢复 → 新增 `ShopTax` 发票请求 → 导入 `j8-incompatible.jar` 报错且已加载业务类不受影响

### 已知边界（非 1.0 正式版原因）

- `docs/API-STABILITY.md` 中多数对外 API 仍标记 `experimental`；仅 `z.engine.ZEngine`、`z.Launcher`、ZBC3 v9 与 manifest 为 `stable`
- SQL 平面与 zdb 关系表引擎尚未合并为同一 Catalog / 同一事务日志；不支持 `JOIN` / 子查询 / `ORDER BY` / 聚合
- 动态代理、FFI 与完整 Java 反射 API 尚未实现；TSL-J8 明确限制见上表
- 文件与网络能力运行期默认拒绝，需宿主显式授权；同一持久化目录不可并发打开两套 `ZEmbed`

---

## v0.9.1-beta（历史版本）

> 公开测试版（Beta），1.0 正式版前的迭代版本。组织标识 `dev.zlang`，版本 `0.9.1-beta`，ZBC3 v9，`z.stdlib 3.5.0`。Git 标签：`v0.9.1-beta`。

### 这次发行包含什么

| 包（Maven 坐标） | 发行 jar | 说明 |
|---|---|---|
| `dev.zlang:zlang-core:0.9.1-beta` | `dev.zlang-zlang-core-0.9.1-beta.jar`（兼容别名 `z.jar`） | 语言内核 + 统一数据引擎可执行 fat jar（约 846 KB），**零第三方依赖**，已内嵌 214 个标准类（ZBC3 v9）；含 `z.embed.ZEmbed` 嵌入式门面 |
| `dev.zlang:zlang-web-demo:0.9.1-beta` | `dev.zlang-zlang-web-demo-0.9.1-beta.jar` | Spring Boot Web 演示台 fat jar（约 18 MB），**已包含 Spring Boot 与 zlang-core 全部依赖**、HTML/JS、`zedit.min.js` 与「内嵌」tab |
| `stdlib/` | 214 个 Z 源码标准类、`zlib.json`、构建与测试脚本 | 含 `std.net` 服务端 Socket 与 `std.io.Process` |
| `examples/` `demos/` `tests/` | 可运行示例、演示与 golden 期望输出 | 含 `examples/embed/ZEmbedDemo.java` |
| `docs/` `spec/` `README.md` | 架构、快速开始、CLI 参考、嵌入式 API、Web 演示台与 API 稳定性政策 | README 首要演示为「内嵌 + Spring 实时改类」 |
| `demos/screenshots/` | Web 演示台真实交互截图 | 含 `04-embed-live-reclass.png`（内嵌 tab 改类实测） |

### 运行要求

- JDK 8 及以上（构建使用 Maven Wrapper，无需单独安装 Maven）
- 无需外部数据库、无需联网下载依赖：所有运行依赖已打进 fat jar

### 开箱运行

```bash
# 1) 核心 CLI：查看入口与直接运行示例
java -jar dev.zlang-zlang-core-0.9.1-beta.jar --help
java -jar dev.zlang-zlang-core-0.9.1-beta.jar

# 2) 源码直跑（无需预编译）
java -cp dev.zlang-zlang-core-0.9.1-beta.jar z.SourceMain examples/v2/main.z

# 3) 统一 Z + SQL 交互 shell
java -jar dev.zlang-zlang-core-0.9.1-beta.jar --shell

# 4) Web 演示台（浏览器打开 http://localhost:8080，点「内嵌」页签）
java -jar dev.zlang-zlang-web-demo-0.9.1-beta.jar
# 自定义端口：--server.port=8081
```

从源码完整重建与验证（注意顺序，core 的部分测试依赖 `build/stdlib/lib`）：

```bash
./mvnw -q -pl zlang-core -am package -DskipTests
bash stdlib/build.sh
./mvnw clean verify
bash stdlib/test.sh
bash tests/run-tests.sh
```

### v0.9.1-beta 相对 v0.9.0-beta 的主要变化

- **内嵌能力成为首要能力**：`z.embed.ZEmbed` 统一 `inMemory()` / `persistent(Path)` 双模式，支持多套独立实例并存；Java 宿主可手动加载类/脚本、新建并调用带类信息的 ZObject。
- **Spring 实时改类**：启动时由 `embed-init.sql` 初始化类与固定 `@1` 对象；`/embed/object` 返回带 `oid/class/fields` 的固定对象，`/embed/object/call` 按 OID 手动调用，`/embed/sql` 实时改类；**同一对象、同一运行中的服务无需重启即执行修改后的方法**，且改动受 `BEGIN/COMMIT/ROLLBACK` 保护。
- **Web 内嵌页签**：新增「内嵌」tab 与 `GET /embed/source` 真实接口，展示当前执行的 Z 源码、固定对象与 10 步一键演示；修复三列排版对齐并补真实截图。
- **网络与进程能力**：`net.serverBind/serverAccept/serverClose`、`net.socketReadSome`、`process.exec`（需宿主 `--net` / `--process` 显式授权），并落地 `zlib` Web 演示框架。
- **标准库与许可**：标准类 212 → 214；README 与许可说明同步 Apache-2.0。

### 本版本验证结果

- `./mvnw clean verify -pl zlang-core`：232 个 JUnit 用例通过（0 失败、0 跳过）
- `./mvnw verify -pl zlang-web-demo -am`：core 232 + web 36 个 JUnit 用例通过（0 失败、1 跳过）
- 双 jar 实测：`dev.zlang-zlang-core-0.9.1-beta.jar --help` 与 `dev.zlang-zlang-web-demo-0.9.1-beta.jar` 启动后 `/api/health`、首页与 `/embed/*` 全链路通过
- Chrome CDP 实测「内嵌」tab 一键演示 10 步全 OK、无 JS 异常

### 核心能力

- 单一内核：编译执行（`.z` → `.zbc` → VM）、源码直跑、SQL 热更新共享同一 AST、类型系统与对象堆
- 214 个 Z 源码标准类，内嵌进内核 jar；`std.lang` / `std.util` / `std.util.function`（Java 8 全部 43 个函数式接口）/ `std.time` / `std.net` / `std.io` / `std.json` / `std.concurrent` 等
- 程序即 SQL 数据：`CREATE/ALTER/DROP CLASS`、对象 CRUD、`CALL`/`RUN`、严格语义事务/WAL/快照恢复；运行中改类方法立即生效，失败一键回滚
- 嵌入式与 Web 演示台：Java/Spring 内嵌运行时、cmd 一体 Z + SQL 终端、右侧全局环境、运行态源码树、智能补全、堆关系图、「内嵌」实时改类演示

### 已知边界（非 1.0 正式版原因）

- `docs/API-STABILITY.md` 中多数对外 API 仍标记 `experimental`；仅 `z.engine.ZEngine`、`z.Launcher`、ZBC3 v9 与 manifest 为 `stable`
- SQL 平面与 zdb 关系表引擎尚未合并为同一 Catalog / 同一事务日志；不支持 `JOIN` / 子查询 / `ORDER BY` / 聚合
- 动态代理、FFI 与完整 Java 反射 API 尚未实现
- 文件与网络能力运行期默认拒绝，需宿主显式授权
- 同一持久化目录不可并发打开两套 `ZEmbed`；`Json.quote` 未全局转义 `\r` / `\t`

详见 [README.md](README.md)、[docs/API-STABILITY.md](docs/API-STABILITY.md)、[docs/EMBEDDED-API.md](docs/EMBEDDED-API.md) 与 [docs/PROJECT-STRUCTURE.md](docs/PROJECT-STRUCTURE.md#当前状态与边界)。
