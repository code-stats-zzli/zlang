# Z 语言 v0.9.1-beta 发行说明

> 公开测试版（Beta），1.0 正式版前的迭代版本。组织标识 `dev.zlang`，版本 `0.9.1-beta`，ZBC3 v9，`z.stdlib 3.5.0`。Git 标签：`v0.9.1-beta`。

## 这次发行包含什么

| 包（Maven 坐标） | 发行 jar | 说明 |
|---|---|---|
| `dev.zlang:zlang-core:0.9.1-beta` | `dev.zlang-zlang-core-0.9.1-beta.jar`（兼容别名 `z.jar`） | 语言内核 + 统一数据引擎可执行 fat jar（约 846 KB），**零第三方依赖**，已内嵌 214 个标准类（ZBC3 v9）；含 `z.embed.ZEmbed` 嵌入式门面 |
| `dev.zlang:zlang-web-demo:0.9.1-beta` | `dev.zlang-zlang-web-demo-0.9.1-beta.jar` | Spring Boot Web 演示台 fat jar（约 18 MB），**已包含 Spring Boot 与 zlang-core 全部依赖**、HTML/JS、`zedit.min.js` 与「内嵌」tab |
| `stdlib/` | 214 个 Z 源码标准类、`zlib.json`、构建与测试脚本 | 含 `std.net` 服务端 Socket 与 `std.io.Process` |
| `examples/` `demos/` `tests/` | 可运行示例、演示与 golden 期望输出 | 含 `examples/embed/ZEmbedDemo.java` |
| `docs/` `spec/` `README.md` | 架构、快速开始、CLI 参考、嵌入式 API、Web 演示台与 API 稳定性政策 | README 首要演示为「内嵌 + Spring 实时改类」 |
| `demos/screenshots/` | Web 演示台真实交互截图 | 含 `04-embed-live-reclass.png`（内嵌 tab 改类实测） |

## 运行要求

- JDK 8 及以上（构建使用 Maven Wrapper，无需单独安装 Maven）
- 无需外部数据库、无需联网下载依赖：所有运行依赖已打进 fat jar

## 开箱运行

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

## v0.9.1-beta 相对 v0.9.0-beta 的主要变化

- **内嵌能力成为首要能力**：`z.embed.ZEmbed` 统一 `inMemory()` / `persistent(Path)` 双模式，支持多套独立实例并存；Java 宿主可手动加载类/脚本、新建并调用带类信息的 ZObject。
- **Spring 实时改类**：启动时由 `embed-init.sql` 初始化类与固定 `@1` 对象；`/embed/object` 返回带 `oid/class/fields` 的固定对象，`/embed/object/call` 按 OID 手动调用，`/embed/sql` 实时改类；**同一对象、同一运行中的服务无需重启即执行修改后的方法**，且改动受 `BEGIN/COMMIT/ROLLBACK` 保护。
- **Web 内嵌页签**：新增「内嵌」tab 与 `GET /embed/source` 真实接口，展示当前执行的 Z 源码、固定对象与 10 步一键演示；修复三列排版对齐并补真实截图。
- **网络与进程能力**：`net.serverBind/serverAccept/serverClose`、`net.socketReadSome`、`process.exec`（需宿主 `--net` / `--process` 显式授权），并落地 `zlib` Web 演示框架。
- **标准库与许可**：标准类 212 → 214；README 与许可说明同步 Apache-2.0。

## 本版本验证结果

- `./mvnw clean verify -pl zlang-core`：232 个 JUnit 用例通过（0 失败、0 跳过）
- `./mvnw verify -pl zlang-web-demo -am`：core 232 + web 36 个 JUnit 用例通过（0 失败、1 跳过）
- 双 jar 实测：`dev.zlang-zlang-core-0.9.1-beta.jar --help` 与 `dev.zlang-zlang-web-demo-0.9.1-beta.jar` 启动后 `/api/health`、首页与 `/embed/*` 全链路通过
- Chrome CDP 实测「内嵌」tab 一键演示 10 步全 OK、无 JS 异常

## 核心能力

- 单一内核：编译执行（`.z` → `.zbc` → VM）、源码直跑、SQL 热更新共享同一 AST、类型系统与对象堆
- 214 个 Z 源码标准类，内嵌进内核 jar；`std.lang` / `std.util` / `std.util.function`（Java 8 全部 43 个函数式接口）/ `std.time` / `std.net` / `std.io` / `std.json` / `std.concurrent` 等
- 程序即 SQL 数据：`CREATE/ALTER/DROP CLASS`、对象 CRUD、`CALL`/`RUN`、严格语义事务/WAL/快照恢复；运行中改类方法立即生效，失败一键回滚
- 嵌入式与 Web 演示台：Java/Spring 内嵌运行时、cmd 一体 Z + SQL 终端、右侧全局环境、运行态源码树、智能补全、堆关系图、「内嵌」实时改类演示

## 已知边界（非 1.0 正式版原因）

- `docs/API-STABILITY.md` 中多数对外 API 仍标记 `experimental`；仅 `z.engine.ZEngine`、`z.Launcher`、ZBC3 v9 与 manifest 为 `stable`
- SQL 平面与 zdb 关系表引擎尚未合并为同一 Catalog / 同一事务日志；不支持 `JOIN` / 子查询 / `ORDER BY` / 聚合
- 动态代理、FFI 与完整 Java 反射 API 尚未实现
- 文件与网络能力运行期默认拒绝，需宿主显式授权
- 同一持久化目录不可并发打开两套 `ZEmbed`；`Json.quote` 未全局转义 `\r` / `\t`

详见 [README.md](README.md)、[docs/API-STABILITY.md](docs/API-STABILITY.md)、[docs/EMBEDDED-API.md](docs/EMBEDDED-API.md) 与 [docs/PROJECT-STRUCTURE.md](docs/PROJECT-STRUCTURE.md#当前状态与边界)。
