# 项目结构、模块边界与工程状态

> 从 [README](../README.md) 下沉的目录说明、依赖边界、测试结构与当前能力边界。

## 模块依赖图

```mermaid
graph TD
    Web["zlang-web<br/>Spring Boot REST + HTML/JS 演示台"] --> Host["z.host<br/>宿主编排门面"]
    Web --> Data["z.db.data.*<br/>统一数据引擎"]
    Host --> Core["z.lang / z.compiler / z.runtime / z.vm<br/>唯一语言内核"]
    Host --> Data
    Data --> Core
    Data --> Store["z.db.data.store<br/>Catalog / ObjectStore / WAL / Snapshot"]
    Core --> Stdlib["stdlib/std/**/*.z<br/>212 个 Z 源码类 -> ZBC3 v9"]
    Legacy["z.legacy<br/>归档 v1 前端"] -.->|仅历史单测| Tests["z.test / golden"]
```

| 层次 | 定位 | 单向依赖约束 |
|---|---|---|
| `z.lang` / `z.compiler` / `z.runtime` / `z.vm` | **稳定内核**：Lexer/Parser/Sema/Compiler/Interpreter/VM | 不得依赖 `engine` / `db` / `host` / `web` |
| `z.db.data.*` | 数据面板编排层 | 可依赖语言层；语言层不反向依赖 |
| `z.host` | 宿主编排门面 | 只做编排，不写语言/SQL/存储规则 |
| `z.shell` | 统一交互 shell 编排层 | 复用 `z.engine.ReplSession` / `z.db.data.*` 门面，做分流、续行缓冲、Catalog 同步与 @OID 改写 |
| `zlang-web` | HTTP 边界与演示台 | 依赖 `zlang-core`，反向禁止 |
| `z.legacy` | 归档 v1 前端 | 不被生产代码依赖，仅历史单测 |
| `stdlib/` | 标准类库（Z 源码 + `.zbc`） | 通过 `extern` 白名单调用原生函数 |

## 构建与兼容性矩阵

| 项目 | 当前值 | 说明 |
|---|---|---|
| JDK | 1.8+ | `maven.compiler.source/target=1.8` |
| Maven | Wrapper（无需全局安装） | `./mvnw` / `.\mvnw.cmd` |
| Spring Boot | 2.7.18（父 pom 依赖管理） | 仅 `zlang-web` 使用；当前保持 Java 8 兼容，后续升级需同步评估运行环境 |
| ZBC3 | v9 | `zlib.json` `minZbcVersion=9` |
| z.stdlib | 3.5.0（212 类） | 构建时内嵌 `z/stdlib/stdlib.zbc` |
| License | GPL-2.0 | 见根目录 `LICENSE` |

## 工程待办（CI / 依赖 / 文档）

- **CI 徽章**：`.github/workflows/ci.yml` 已提供完整验证命令（`./mvnw clean verify`、`bash stdlib/test.sh`、`bash tests/run-tests.sh`）；接入 CI 服务后即可显示实时构建状态。
- **Spring Boot 2.7.18**：长期安全更新受限。建议后续将 `zlang-core` 与父 pom 的依赖管理解耦，再评估更高版本的运行时升级。
- **两套 SQL AST**：Z SQL 与 zdb 关系表 SQL 尚未合并；`z.db` 仍是独立纯内存关系表引擎。

### 五、其他

#### 5.1 目录结构

```
zlang/                          Spring Boot 父子多模块
  pom.xml                       父模块：聚合 + Spring Boot 2.7.18 依赖管理
  mvnw / mvnw.cmd               Maven Wrapper
  stdlib/                        标准类库源码与构建工具（不放 examples/）
    build.sh                     一键编译 stdlib/std/**/*.z -> build/stdlib/lib/**/*.zbc（6 遍解决前向引用）
    test.sh                      Z 源码级标准库测试（ztest）
    zlib.json                    类库清单 z.stdlib 3.5.0（minZbcVersion=9 + 原生白名单）
    tests/*.z                    标准库 Z 源码级测试（61 用例）
    std/
      lang/*.z                   8 包装类 + StringBuilder + System + 41 个标准异常/错误类
      util/*.z                   List/ArrayList、Map/HashMap、Set/HashSet、Stream、Objects/Optional/Arrays 等
      util/function/*.z          Java 8 全部 43 个函数式接口
      text/Strings.z             split/join/format/startsWith/endsWith/repeat 等
      reflect/Annotations.z      运行期注解读取
      io/*.z                     AutoCloseable/InputStream/OutputStream/Reader/Writer 及缓冲/文件实现、File/Path/Files/Stdio
      net/*.z codec/*.z regex/*.z  HTTP/Socket/Uri、Base64/Hex/UrlCodec/Charsets、Pattern/Matcher/Regex
      json/*.z log/*.z           JsonValue/JsonParser/Json（真解析与序列化）、Logger
      time/*.z                   LocalDate/LocalTime/LocalDateTime/Period/Duration/ZoneOffset/OffsetTime/OffsetDateTime/Year/YearMonth/MonthDay/Month/DayOfWeek/ChronoUnit 等
      math/ concurrent/           Math/MathExt、Mutex/AtomicInt/Thread
  zlang-core/                   内核模块（jar：zlang-core/target/z.jar）
    src/main/java/z/
      Launcher.java             统一启动器（java -jar 入口）
      EngineSqlDebugMain.java   源码引擎 + SQL 调试控制台
      RunProcessMain.java      独立进程入口（一次性 / 常驻服务带交互 / 纯交互 --repl）
      host/ZHost.java           框架无关宿主门面（源码 + SQL 双引擎）
      shell/                    Z 脚本 + SQL 统一交互 shell（Router/Buffer/ZShell/Main）
      lang/                     语言前端：Token/Lexer/ZType/Ast/Parser/Sema
      compiler/                 编译：Compiler / Bytecode（.zbc）
      runtime/                  解释执行：Interpreter / ObjectHeap(GC) / ZObject
      vm/                       字节码虚拟机
      engine/                   引擎整合：ZEngine / 热重载 / 宿主调用
      db/                       统一数据引擎
        data/sql/               Z SQL 前端：SqlLexer/Parser/Ast/Statements/ZsqlMain
        data/engine/            数据面板编排：SqlEngine/Result/SchemaSource/Repl
        data/store/             ClassDef/Catalog/ObjectStore/WAL/Snapshot/JSON
        api/ common/ engine/    关系表 zdb：SQL/B+Tree/Txn/Lock/JDBC
        ZdbEngine.java          关系表引擎门面
        ZdbDataEngine.java      统一门面（对象数据面板 + 关系表）
      sql/Main.java             兼容入口（转发到 z.db.data.sql.ZsqlMain）
      legacy/                   归档 v1 前端（仅历史单测，不参与执行）
  zlang-web/                    Web 模块（可执行 Spring Boot jar）
    src/main/java/z/web/        ZWebApplication / ZDemoController / ZDemoService / ZRunProcess
    src/main/resources/static/  index.html / style.css / app.js（HTML/JS 演示台）
  examples/ tests/ demos/       测试与示例资源（surefire 工作目录指向仓库根）
  spec/ docs/                   设计规格、架构、AI 使用说明
```

依赖单向：`lang/compiler/runtime/vm` 是唯一语言内核（`Sema.Session` 与 `Interpreter.globalEnv` 承载增量 REPL 会话）；`z.db.data` 调用语言层做校验，语言层不依赖数据引擎；`z.engine.ZEngine.ReplSession` 组合语言会话与对象表；`z.shell` 只复用 `z.engine` 与 `z.db.data.*` 门面；`zlang-web` 依赖 `zlang-core`，反向不依赖；`legacy` 不被生产代码依赖。

#### 5.2 测试结构

`./mvnw clean verify` 共 **185 个 JUnit 用例**（core 168 + web 17，184 通过、1 跳过）；`z.db.ZdbPortedSuiteTest` 另驱动 43 个自包含移植用例；`bash stdlib/test.sh` 运行 61 个 Z 源码级用例，`bash tests/run-tests.sh` 运行 7 个 golden 用例：

- `z.engine`（9）：示例源码直跑与 golden 一致、目录加载 + 热重载、共享堆 GC。
- `z.test`（21 个测试类）：golden 编译运行 + 双模式逐字节一致性；覆盖 IO 流与文件安全边界、网络与编解码/正则/JSON、增强 for 与 `instanceof`、枚举/注解/集合/装箱/并发/异常体系/ZBC3 类库、受限反射/资源加载/`.zpak` 分发包与本地仓库、jar 内嵌标准库。
- 顶层 `z.*`（25）：Z2 语言、SQL CRUD/CALL/事务/WAL/恢复、v1 兼容、GC、调试入口、RUN 与关键字标识符。
- `z.host`（4）：SQL 类对源码可见、批量 RUN、运行态快照、类详情/引用/DDL、目录加载与内置示例 Java 语法回归。
- `z.db`（6）：统一数据引擎 `ZdbDataEngine`、内存引擎、演示脚本、启动类、JDBC，以及移植套件。
- `z.web`（14）：独立 JVM 进程三模式（一次性自然退出、常驻服务带进程 PID 与交互式命令、纯交互进程）、工作目录源码运行主类候选与类名显示、SQL 命令手册 24 条完整示例逐条实跑、源码/工作目录浏览与越界拒绝。
- `z.legacy`（4）：归档 v1 前端历史单测。

#### 5.3 示例清单

| 文件 | 覆盖 | 状态 |
|---|---|---|
| `examples/v2/main.z` | Java 语法 + 八类型 + 控制流 + 递归 + 对象 | 默认源码运行示例 |
| `examples/v2/class_field.z` | 字段、构造器、多参数方法、方法链 | 默认源码运行示例 |
| `examples/v2/gc_stress.z` | 大量分配与 GC | 默认源码运行示例 |
| `examples/v2/directory-demo/*.z` | 多文件目录加载、跨文件引用、目录树运行态 | Web「运行态」目录加载示例 |
| `stdlib/std/**` | 标准类库 212 类：`std.lang`/`std.util`/`std.util.function`/`std.text`/`std.reflect`/`std.test`、`std.io`（流继承体系 + 文件 + 序列化 + 资源）、`std.net`/`std.codec`/`std.regex`、`std.json`/`std.log`、`std.time`、`std.math`/`std.concurrent` | `bash stdlib/build.sh` 编译为 `.zbc`，`bash stdlib/test.sh` 运行 61 个 Z 测试 |
| `examples/zbc/app/Main.z` | `package`/`import`、静态调用、无源码挂载 `stdlib` 编译产物 | 独立类库示例（`examples/zbc/build.sh`） |
| `demos/string-demo/main.z` | String 驻留、拼接、内置方法、`count(String)` 编程控制 | 标准库 String 演示 |
| `examples/sql/*.sql` | 实时改类改对象 / RUN 执行 | 默认数据面板示例 |
| `examples/zdb/demo.sql` | 内存关系表 SQL 与事务 | 默认 zdb 示例 |
| `examples/hello.z` / `arith.z` / `logic.z` / `loop.z` / `factorial.z` / `class_field.z` / `gc_stress.z` | v1 `fn/var` 语法 golden 回归 | 兼容保留，后续废弃，不作为演示入口 |

#### 5.4 文档

- `spec/Z-Language.md` — v1 语言规格；`spec/zbc-format.md` — 字节码格式（第 5 节为 ZBC3 按类格式）
- `spec/Z2-Java-SQL-Design.md` — Z2 完整设计（Java 语法、八类型、SQL 实时修改）
- `spec/String-standard-library-design.md` — String 标准库类设计（ZObject + 驻留 + LDC_STRING）
- `docs/ARCHITECTURE.md` — 目标架构与扩展点；`docs/AI-USAGE.md` — AI 维护与使用说明
- `AGENTS.md` — AI 改动硬规则；`DESIGN.md` — 单模块架构与迭代路线

#### 5.5 当前状态与边界

- 单一内核：v1 与类 Java 语法共享 AST / 类型检查 / 执行；对外示例、Web 演示与 AI 生成代码统一使用类 Java 语法，v1 语法只保留兼容回归，后续废弃。入口 `z.Launcher`、`z.SourceMain`、`z.compiler.Main`、`z.runtime.Main`、`z.vm.Main`、`z.engine.Main`、`z.sql.Main` 全部可用。
- 双执行模式经 golden、双模式一致性、v1 兼容三重验证；SQL 平面支持 CRUD、`CALL`、`RUN`、事务、WAL、快照恢复、字段宽化。
- **zdb 与数据面板已合并**：SQL 执行能力整体迁入 `z.db.data.*`，`ZdbDataEngine` 一个实例同时承载对象数据面板（可持久化/CALL/RUN）与关系表（B+Tree/UndoLog）；旧 `z.sql/z.console/z.store` 包已移除，`z.sql.Main` 保留为薄适配入口。
- **Spring Boot 父子多模块**：根聚合 + `zlang-core` + `zlang-web`；Web 模块提供 HTML/JS 演示台与 REST API，前端真执行 Z 源码与 SQL。
- 仍需后续：源码引擎与数据面板共享同一 oid 存储底座（当前 `ZHost` 通过「SQL 类渲染成源码前缀」互通，源码对象与 `.zbc` 库对象已共享 `ObjectTable`，但 SQL 类与源码类仍未合并为同一 Catalog）；SQL 的事务与 zdb UndoLog 尚未合并为一套；动态代理与 FFI 尚未实现。
- **已实现边界**：`package/import`、全限定名、`T[]` 数组、`extern` 白名单、类继承 `extends`、`abstract` 类与方法、`static` 字段与 `static {}`、`final`、`synchronized`、`std.concurrent` 多线程、接口、泛型（类型擦除，支持类/方法级类型参数、上界与调用点推断）、`enum` 与 `switch`、`@interface` 与运行期注解读取、8 个包装类与自动装箱拆箱、`ArrayList/HashMap/HashSet` 与 `List/Map/Set` 接口、`Collections/LinkedList/ArrayDeque/LinkedHashMap/TreeMap/TreeSet` 与 `Iterable/Iterator/Comparator/Queue/Deque`、`StringBuilder` 可变缓冲、`Objects/Optional/Arrays.sort`、Z 源码实现的 41 个标准异常/错误类与 `System` 门面、按类 ZBC3 v9 编译与无源码符号表加载、`zlib.json` manifest/依赖解析/API 文档导出/Z 源码测试 runner/Web 白名单类库挂载；构造器重载与 `this(...)` 委托、`try (AutoCloseable r = ...)`、增强 `for (T x : array | iterable)`、`instanceof`；接口 `default`/`static` 方法、嵌套类与匿名类、静态导入、varargs、multi-catch、受检异常强制检查、`assert`、元注解、泛型通配符与 diamond；Lambda（捕获/块体/方法引用）与 Java 8 全部 43 个函数式接口、`Stream`、`Iterable/Iterator/Comparator`、IO 流与文件系统（受根目录授权）、HTTP/Socket/下载、Base64/Hex/URL/正则、JSON 真解析器与 `ObjectJson` 对象序列化、二进制 `ObjectSerializer`、`java.time` 日期时间类库（`LocalDate`/`LocalTime`/`LocalDateTime`/`Period`/`Duration`/`ZoneOffset`/`OffsetTime`/`OffsetDateTime`/`Year`/`YearMonth`/`MonthDay`/`Month`/`DayOfWeek`/`ChronoUnit` 等）、泛型方法与有界泛型、并发包与 ZIP/随机访问文件/时区、受限反射（`reflect.classNames/methodNames/fieldNames/newInstance/invoke/invokeStatic` + `std.reflect.{Class,Method,Field}`）、授权根目录只读资源加载（`std.io.Resources`）、断言库（`std.test.Assert`）、`.zpak` 分发包（`ZbcPackMain pack/unpack/inspect`）与本地版本仓库（`ZbcRepo install/resolve`）。标准类库源码与构建工具在 `stdlib/`（212 个类，`z.stdlib 3.5.0`），构建时自动内嵌进 `z.jar`（`/z/stdlib/stdlib.zbc` + `zlib.json`），`--stdlib` 或 `ZEngine.withStandardLibrary` 即可免外部类库运行，`String` 仍由内核内置；SQL 不支持 `JOIN`、子查询、`ORDER BY`、`LIMIT`、聚合。
- **尚未实现**：动态代理与 FFI（原生库直调）、运行期模块化热插拔与完整 Java 反射 API。
- `z.db` 是独立纯内存关系表引擎，尚未替换 Z2 的 `ObjectStore`；两套 SQL AST 也未合并。
