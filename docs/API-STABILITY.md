# 公共 API 稳定性政策

本项目当前版本 `0.9.2-beta`（组织 `dev.zlang`，ZBC3 v9、`z.stdlib 3.5.0`），为 1.0 正式版前的公开测试版。本政策说明哪些对外入口可安全依赖、哪些可能随版本变化。

## 成熟度分级

| 级别 | 含义 |
|---|---|
| **stable** | 签名与语义在 1.x 内保持向后兼容；破坏性变更需升主版本并提供迁移说明 |
| **experimental** | 可用但可能调整签名或行为；建议封装在宿主适配层后使用 |
| **frozen** | 历史兼容入口，仅维持可用，不再扩展功能；后续主版本可能移除 |

## 宿主入口

| 入口 | 级别 | 说明 |
|---|---|---|
| `z.host.ZHost` | experimental | 框架无关宿主门面：源码引擎 + SQL 数据面板；`sql()` / `execute()` 等核心方法已稳定，运行态快照结构仍可能扩充 |
| `z.engine.ZEngine`（`create` / `withStandardLibrary` / `withCapabilities` / `withFileSystem` / `loadFile` / `runMain`） | stable | 源码引擎主入口；安全能力需显式授权 |
| `z.db.ZdbDataEngine` | experimental | 统一数据引擎门面（对象数据面板 + 关系表） |
| `z.db.ZdbEngine` | experimental | 纯关系表引擎门面 |
| `z.runtime.Interpreter` / `z.vm.Vm` | experimental | 底层执行器；双模式一致性由内部测试保证，不建议直接耦合 |
| `z.compiler.Compiler` / `z.compiler.Zbc3` | experimental | 编译与 ZBC3 v9 读写；格式随 `Zbc3.VERSION` 演进 |
| `z.embed.ZEmbed` | experimental | 嵌入式门面：`inMemory()` / `persistent(Path)`、多实例隔离、加载/调用/改类，见 [EMBEDDED-API.md](EMBEDDED-API.md) |
| `z.Launcher` | stable | `java -jar dev.zlang-zlang-core-0.9.2-beta.jar`（兼容 `z.jar`）统一命令行入口 |
| `z.compiler.Main` / `z.runtime.Main` / `z.vm.Main` / `z.engine.Main` / `z.sql.Main` | frozen | 历史兼容入口，保持可用，不再新增参数 |

## 数据与标准库契约

| 契约 | 级别 | 说明 |
|---|---|---|
| ZBC3 v9 二进制格式 | stable（v9 内） | `zlib.json` 的 `minZbcVersion=9`；格式升级时递增 `Zbc3.VERSION` 并保持向后读取 |
| `stdlib/zlib.json` manifest | stable | 名称、版本、最低 ZBC 版本、原生函数白名单 |
| `std.lang` / `std.util` / `std.util.function` / `std.time` / `std.io` / `std.text` | experimental | 214 个 Z 源码类按 Java 8 常用语义实现，方法集仍在补齐 |
| `extern` 原生函数白名单（`NativeRegistry`） | stable（白名单机制） / experimental（具体函数集） | 白名单外函数不可调用；文件与网络能力运行期默认拒绝 |
| Web REST API（`/api/*`） | experimental | 演示台专用，见 [WEB-DEMO.md](WEB-DEMO.md#rest-api) |
| 内嵌 REST API（`/embed/*`） | experimental | Spring 内嵌运行时专用，见 [EMBEDDED-API.md](EMBEDDED-API.md) |

## 版本策略

- 当前处于 `0.x → 1.0` 收敛阶段，前缀版本号暂不承诺；`1.0.0` 发布后遵循语义化版本：`MAJOR.MINOR.PATCH`。
- 标准库独立版本 `z.stdlib 3.5.0` 与 `minZbcVersion` 联动：新增字节码特性须同步升级 `Zbc3.VERSION` 与 manifest 最低版本。
- 宿主集成建议：优先依赖 `z.engine.ZEngine` + `z.host.ZHost` 并隔离在适配层；避免直接调用 `z.db.data.*` 内部类或 `z.legacy.*`。

## 许可证与集成边界

本项目采用 Apache-2.0 许可证，允许以独立进程、网络边界或直接嵌入（`z.embed.ZEmbed`）方式集成到宿主应用，包括闭源商业产品；需保留版权与许可声明，详见 [LICENSE](../LICENSE)。
