# Z 语言 v0.9.0-beta 发行说明

> 公开测试版（Beta），1.0 正式版前的收敛版本。版本号 `0.9.0-beta`，ZBC3 v9，`z.stdlib 3.5.0`。

## 这次发行包含什么

| 交付物 | 说明 |
|---|---|
| `z.jar` | 语言内核 + 统一数据引擎可执行 fat jar（约 737 KB），**零第三方依赖**，已内嵌 212 个标准类（ZBC3 v9） |
| `zlang-web-0.9.0-beta.jar` | Spring Boot Web 演示台 fat jar（约 18 MB），**已包含 Spring Boot 与 zlang-core 全部依赖**、HTML/JS 与 `zedit.min.js` |
| `stdlib/` | 212 个 Z 源码标准类、`zlib.json`、构建与测试脚本 |
| `examples/` `demos/` `tests/` | 可运行示例、演示与 golden 期望输出 |
| `docs/` `spec/` `README.md` | 架构、快速开始、CLI 参考、Web 演示台与 API 稳定性政策 |
| `demos/screenshots/` | Web 演示台真实交互截图（命令交互、运行态代码页、智能补全） |

## 运行要求

- JDK 8 及以上（构建使用 Maven Wrapper，无需单独安装 Maven）
- 无需外部数据库、无需联网下载依赖：所有运行依赖已打进 fat jar

## 开箱运行

```bash
# 1) 核心 CLI：查看入口与直接运行示例
java -jar z.jar --help
java -jar z.jar

# 2) 源码直跑（无需预编译）
java -cp z.jar z.SourceMain examples/v2/main.z

# 3) 统一 Z + SQL 交互 shell
java -jar z.jar --shell

# 4) Web 演示台（浏览器打开 http://localhost:8080）
java -jar zlang-web-0.9.0-beta.jar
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

## 本版本验证结果

- `./mvnw clean verify`：core 195 + web 31 个 JUnit 用例通过（0 失败、1 跳过）
- `bash stdlib/test.sh`：61 个 Z 源码级标准库测试全部通过
- `bash tests/run-tests.sh`：7 个 golden 测试通过（Windows CRLF 检出时需先归一化行尾）
- 双 jar 实测：`z.jar --help` / `z.SourceMain` 输出正常；`zlang-web-0.9.0-beta.jar` 启动后 `/api/health` 与首页均返回 200

## 核心能力

- 单一内核：编译执行（`.z` → `.zbc` → VM）、源码直跑、SQL 热更新共享同一 AST、类型系统与对象堆
- 212 个 Z 源码标准类，内嵌进 `z.jar`；`std.lang` / `std.util` / `std.util.function`（Java 8 全部 43 个函数式接口）/ `std.time` / `std.json` / `std.concurrent` 等
- SQL 实时数据平面：`CREATE/ALTER/DROP CLASS`、对象 CRUD、`CALL`/`RUN`、事务/WAL/快照恢复；运行中加方法立即生效
- Web 演示台：cmd 一体 Z + SQL 终端、右侧全局环境、运行态源码树 + 无边框 zedit 编辑区、标准类库与上下文智能补全、堆关系图、命令手册

## 已知边界（非 1.0 正式版原因）

- `docs/API-STABILITY.md` 中多数对外 API 仍标记 `experimental`；仅 `z.engine.ZEngine`、`z.Launcher`、ZBC3 v9 与 manifest 为 `stable`
- SQL 平面与 zdb 关系表引擎尚未合并为同一 Catalog / 同一事务日志；不支持 `JOIN` / 子查询 / `ORDER BY` / 聚合
- 动态代理、FFI 与完整 Java 反射 API 尚未实现
- 文件与网络能力运行期默认拒绝，需宿主显式授权

详见 [README.md](README.md)、[docs/API-STABILITY.md](docs/API-STABILITY.md) 与 [docs/PROJECT-STRUCTURE.md](docs/PROJECT-STRUCTURE.md#当前状态与边界)。
