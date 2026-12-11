# Z 语言：独立设计的极简面向对象语言

Z 是一门独立设计的**静态类型**语言，**用 Java 实现**：编译器、字节码运行时与源码直跑引擎全部在同一个 Java 项目里，但 Z 有自己独立的关键字、文法、类型系统和二进制字节码格式，与 Java 语法无继承关系。

```
编译模式：Z 源码 (.z) --z.compiler.Main--> Z 字节码 (.zbc) --z.runtime.Main--> 执行
源码模式：Z 源码 (.z) 或目录 --z.engine.Main / Launcher(解析+类型检查+AST 解释)--> 执行
                              \-------- 共享同一套内核、对象堆 / GC --------/
```

**单一内核**：编译执行与源码直跑共享同一套语言内核（`z.lang` 前端 + `z.runtime` 解释器 + `z.vm` 字节码虚拟机）。类型检查一次完成，后续可走字节码或 AST 解释。源码模式面向 zbox 浏览器侧脚本宿主、热重载与动态渲染。

> **一种内核，两种语法**：内核原生支持类 Java 语法 + 八大数据类型（`byte/short/int/long/float/double/char/boolean`），同时兼容早期 `fn/var/->` 语法——两者解析到同一套 AST，由同一个类型检查器与解释器处理。在此之上外挂可持久化的 **SQL 实时数据平面**（`z.sql.Main`），可在运行中像数据库一样创建类、改类、增删查改对象，重启后从 `.zrun` 恢复。旧语法的实现已归档到 `z.legacy`，仅供历史单测参考，不参与任何执行路径。

---

## 快速开始（单模块 Maven）

环境：JDK 11+。项目自带 **Maven Wrapper**，无需全局安装 Maven；首次运行自动下载 Maven 3.9.11。

```bash
cd z

# 1. 构建并运行全部测试（推荐入口）
./mvnw clean verify

# 2. 一键启动（零参数，直接加载源码运行示例）
java -jar target/z.jar

# 3. 编译执行：源码 -> 字节码 -> 运行
java -cp target/z.jar z.compiler.Main examples/factorial.z -o out.zbc
java -cp target/z.jar z.runtime.Main out.zbc

# 4. 源码直跑（无需生成 .zbc）
java -cp target/z.jar z.engine.Main examples/factorial.z

# 5. 按目录加载并调用单个函数（动态渲染常用）
java -cp target/z.jar z.engine.Main demos/dynamic-render --call render 4

# 6. 类 Java 语法 + 八类型（与上面同一内核）：源码直跑 / 编译 / 字节码运行
java -cp target/z.jar z.SourceMain examples/v2/main.z
java -cp target/z.jar z.compiler.Main examples/v2/main.z -o out.zbc2
java -cp target/z.jar z.vm.Main out.zbc2

# 7. SQL 实时数据平面：批处理 / 交互 / 单条命令
java -cp target/z.jar z.sql.Main --dir .zrun --file examples/sql/demo.sql
java -cp target/z.jar z.sql.Main --dir .zrun            # 交互 REPL
java -cp target/z.jar z.sql.Main --dir .zrun "SHOW CLASSES;"
java -jar target/z.jar --sql --dir .zrun                # 通过统一启动器转发
java -cp target/z.jar z.sql.Main --dir .zrun --file examples/sql/run-demo.sql  # RUN 批量执行 + $$ 美元块

# 8. 源码引擎 + SQL 调试控制台：加载示例后立即用 SQL 调试
java -cp target/z.jar z.EngineSqlDebugMain              # 加载 3 个示例并进入 REPL
java -jar target/z.jar --debug                          # 通过统一启动器转发
java -cp target/z.jar z.EngineSqlDebugMain --sql "SHOW CLASSES; UPDATE Counter SET step = 2 WHERE OID = @1; CALL @1.inc();"

# 宿主门面（Java API）：源码引擎 + SQL 引擎 + 运行态快照，SQL 建的类对源码直接可见
// ZHost host = new ZHost(Paths.get(".zrun"));
// host.sql("CREATE CLASS Acc (total int DEFAULT 0); ALTER CLASS Acc ADD METHOD bump AS $$...$$; RUN CLASS Acc CALL bump(2);");
// host.execute("fn main() { var a: Acc = new Acc(0); print(a.bump(2)); }");

# 9. zdb 内嵌内存数据库：无参数运行 SQL 演示 / 文件 / 内联 SQL / REPL
java -cp target/z.jar z.db.ZdbEngineMain
java -cp target/z.jar z.db.ZdbEngineMain --file examples/zdb/demo.sql
java -cp target/z.jar z.db.ZdbEngineMain --sql "CREATE TABLE t (id INT PRIMARY KEY); INSERT INTO t VALUES (1); SELECT * FROM t;"
java -jar target/z.jar --zdb --file examples/zdb/demo.sql

# 10. 只跑测试 / 只打包
./mvnw test
./mvnw package
```

Windows 可用 `mvnw.cmd`。`factorial.z` 的输出：

```
11
120
1
2
```

> **一个 jar，四个入口**：`target/z.jar` 是包含全部代码的 fat jar，`Main-Class` 为 `z.Launcher`；其余入口用 `java -cp` 指定主类即可，无需多模块或多 jar。

---

## 在 IntelliJ IDEA 中运行

项目已内置 6 个运行配置（打开项目后出现在顶部运行下拉框）：

| 配置 | Main class | 作用 |
|---|---|---|
| `Z5 启动器（源码直跑示例）` | `z.Launcher` | **推荐**：无参数直接加载源码运行示例 |
| `Z1 编译 factorial` | `z.compiler.Main` | 把 `examples/factorial.z` 编译为 `out.zbc` |
| `Z2 运行字节码` | `z.runtime.Main` | 运行上一步生成的 `out.zbc` |
| `Z3 源码直跑 factorial` | `z.engine.Main` | 不生成字节码，直接解释执行源码 |
| `Z4 动态渲染热重载演示` | `z.demo.DynamicRenderDemo` | 按目录加载 + 热重载演示 |
| `Z6 zdb 内嵌数据库演示` | `z.db.ZdbEngineMain` | 无参数运行 `examples/zdb/demo.sql`，演示内存 SQL 与事务 |
| `Z7 源码引擎 + SQL 调试` | `z.EngineSqlDebugMain` | 加载 3 个源码示例并进入 SQL 控制台，可直接 SHOW/SELECT/CALL |

**启动类 `z.Launcher`**（`src/main/java/z/Launcher.java`）是专为 IDE 设计的一键入口：

- 无参数运行：加载内置源码 + `examples/factorial.z`；自动定位项目根（向上找 `pom.xml` + `examples/`），不依赖工作目录。
- Program arguments 可切模式：`<示例名.z>` / `--all` / `--dir demos/dynamic-render` / `--demo` / `--sql` / `--zdb` / `--debug` / `--help`。

> 若报 `找不到或无法加载主类 IDEA`：那是某个旧运行配置的「Main class」被填成了字面量 `IDEA`。删掉它，改用上面内置的 Z1–Z5 配置。

其他 IDEA 注意事项：

1. `File → Open` 选择项目根目录 `z/`，IDEA 识别为**单模块** Maven 项目（只有一个 `pom.xml`）。
2. `Project SDK` 选 JDK 11+。
3. 4 个 Z 配置的 working directory 为 `$PROJECT_DIR$`。

---

## 语言特点与能力

### 语言特点

- **独立语言**：自有关键字（`fn` / `var` / `class` / `this` / `new` / `print`）、自有 EBNF 与 `.zbc` 格式；返回类型用 `->`，语句显式分号结尾。
- **静态类型**：`int` / `bool` / 类引用三种类型（`void` 仅作返回类型）；`bool` 用 `0/1` 复用整数指令；类型错误在编译/加载期拦截。
- **表达式驱动**：算术、比较、逻辑、字段访问、方法调用、`new` 均为表达式；`&&`/`||` 短路；优先级由文法层级保证。
- **函数与调用栈**：`fn` 定义、参数、返回值、递归；槽式局部变量；`call` / `callvirt` 两种调用约定。
- **控制流**：`var` 声明、赋值、`if/else`、`while`、`return`、块与嵌套。
- **极简 OOP**：`class` = 字段 + 方法；`this`；`new C()` 零初始化后显式 `init`；引用语义；无继承/接口/构造器/多态。
- **双执行模式**：同一源码可编译为 `.zbc` 执行，也可 AST 直接解释；共享静态语义与内存模型。
- **面向嵌入**：按目录加载、宿主接管 `print`、`invoke` 调用函数、整程序热重载，可作 zbox 浏览器侧脚本内核。

### 能力清单

| 层次 | 已实现 |
|---|---|
| 词法 | 全部关键字、标识符、32 位整数、行/块注释、全部运算符、行列号 |
| 语法 | 完整 EBNF、优先级链、方法链 `a.f().g()`、`print` 语句、块与嵌套 |
| 语义 | 名字解析链、类型检查、参数匹配、入口检查、return 检查、槽分配 |
| 代码生成 | 43 个操作码、常量池去重、跳转回填、短路、栈深统计、兜底返回 |
| 运行时（字节码） | .zbc 加载、方法区、栈帧、调用约定、对象堆、零初始化、引用语义 |
| 运行时（源码） | AST 解释器、按目录合并、`invoke` API、热重载、共享堆与 GC |
| GC | 标记-清除、可插拔根集、free list 复用、trace 统计 |
| 工具 | 单模块 Maven + Wrapper、统一 fat jar、`Launcher` 启动器、IDEA 配置 Z1–Z5、JUnit 5 golden/双模式测试、`-v` 执行轨迹 |

**v1 不实现**：继承、接口、多态、构造器、异常、数组、字符串、泛型、包、多线程、反射、JIT。详细迭代计划见 `DESIGN.md` 第 9 节。

---

## 目录结构

```
z/
  pom.xml                   唯一 POM（单模块：Java 11 + JUnit 5 + shade fat jar）
  mvnw / mvnw.cmd           Maven Wrapper
  src/main/java/z/
    Launcher.java           统一启动器（java -jar 入口，含 --sql/--zdb/--debug 转发）
    EngineSqlDebugMain.java 源码引擎 + SQL 调试控制台启动类
    host/ZHost.java         框架无关宿主门面：源码/SQL 双引擎、运行态快照、SQL 类对源码可见
    SourceMain.java         类 Java 语法源码直跑入口
    lang/                   语言内核前端：Token/Lexer/ZType/Ast/Parser/Sema（八类型 + 双语法）
    compiler/               编译：Main / Compiler / Bytecode（.zbc 写出）
    runtime/                运行：Main / Interpreter / ObjectHeap(GC) / Values / ZObject
    vm/                     字节码虚拟机：Vm / Main
    engine/                 引擎整合：ZEngine / EngineKernel / api / Main（热重载 + 宿主调用）
    sql/                    SQL 解析层 + z.sql.Main 控制台入口：SqlLexer / SqlParser / SqlAst
    store/                  SQL 存储层：ClassDef / Catalog / ObjectStore / CommandLog / Snapshot / RuntimeDirectory / Json
    console/                SQL 编排层：SqlEngine / Repl / SqlResult / SchemaSource
    db/                     完整移植的 zdb 内嵌内存数据库：SQL/AST/Executor/Table/B+Tree/Txn/Lock/API/JDBC
    db/ZdbEngine.java       宿主用内存数据库引擎门面（单会话、execute/executeFile/repl）
    db/ZdbEngineMain.java   可直接 Run 的启动类（默认跑 examples/zdb/demo.sql）
    legacy/                 归档的 v1 前端（仅历史单测参考，不参与执行路径）
  src/test/java/z/
    lang/ ... / engine/ ... / test/ ... / demo/ ...（Z2+SQL 测试已提升到顶层）
    legacy/                 v1 前端历史单测
  examples/
    *.z                     7 个 v1 可运行示例
    v2/main.z               Z2 Java 风格示例（八类型 + 类 + 方法 + 控制流）
    sql/demo.sql            Z2 SQL 实时修改演示脚本
    sql/run-demo.sql        RUN 批量执行 + $$ 美元块演示（omni-dev 迁移）
    zdb/demo.sql            zdb 内嵌内存数据库 SQL 演示脚本
  demos/dynamic-render/     按目录组织的动态渲染演示（Z 源码 + Java 宿主）
  tests/golden/             golden 期望输出
  spec/                     语言规格、.zbc 格式、Z2+SQL 完整设计
  docs/                     ARCHITECTURE.md / AI-USAGE.md
  README.md / DESIGN.md / AGENTS.md
```

功能包即功能分区：`lang/compiler/runtime/vm` 是唯一语言内核，`engine` 是宿主引擎层，`sql/store/console` 是 Z2 可持久化数据平面，`db` 是完整移植的 zdb 纯内存 SQL 数据库，`legacy` 是只读归档。目录即文档。依赖单向：SQL 层调用语言层（`Parser/Sema/Interpreter`）校验方法源码，语言层不依赖 SQL；`db` 自成一体，不依赖 `z.sql/store/console`；`legacy` 不被任何生产代码依赖。

---

## 示例

| 文件 | 覆盖内容 |
|---|---|
| `examples/hello.z` | 最小入口与 `print` |
| `examples/arith.z` | 算术、优先级、常量池 `ldc` |
| `examples/logic.z` | 比较、逻辑运算、短路求值 |
| `examples/loop.z` | `while` 循环与跳转回填 |
| `examples/factorial.z` | 递归函数 + 类 + 对象 + 字段 + 实例方法 |
| `examples/class_field.z` | 多参数方法、方法链、字段读写 |
| `examples/gc_stress.z` | 大量对象分配与 GC 验证 |

### 按目录加载与动态渲染演示

`demos/dynamic-render/` 把程序拆到三个文件：`model.z`（类）、`render.z`（渲染函数）、`main.z`（入口）。引擎按目录合并、统一类型检查，再执行：

```bash
bash ./demos/run-demo.sh
```

演示输出：

```
--- 初次加载 ---
<div class="z-value">11</div>
--- 热重载后 ---
<div class="z-value">17</div>
```

Java 宿主 `z.demo.DynamicRenderDemo`（`src/test/java/z/demo/`）演示 zbox 浏览器侧典型用法：接管 `print` 为 DOM 片段、按目录加载、修改 `render.z` 后热重载。Z 侧保持静态类型，渲染逻辑更新无需重编译整个程序。

---

## 测试结构

`./mvnw test` 共 **59 个 JUnit 用例，全部通过**；其中 `z.db.ZdbPortedSuiteTest` 一次性驱动 zdb 原仓库 **43 个自包含用例**：

- `z.engine`（9）：`ZEngineTest` 验证 7 个示例源码直跑与 golden 一致、目录加载 + `invoke` + 热重载、`gc_stress` 共享堆 GC。
- `z.test`（15）：`GoldenTest` 子进程调用 `z.compiler.Main` → `z.runtime.Main`（8）；`DualModeParityTest` 同一源码编译执行与源码直跑逐字节比对（7）。
- 顶层 `z.*`（25）：`Z2LanguageTest`（3）验证 Java 风格程序在 AST 解释器与字节码 VM 上输出一致；`SqlEngineTest`（10）覆盖类/对象 CRUD、`CALL`、事务、失败命令不写 WAL、只读命令不入日志、重启恢复、字段宽化；`V1CompatibilityTest`（7）验证**单一内核跑通全部 v1 示例**且双模式一致；`Z2GcTest`（1）验证标记-清除 GC；`EngineSqlDebugMainTest`（1）验证源码类注册进 SQL 控制台后 `CALL` 可修改字段；`SqlRunTest`（3）验证 `RUN CLASS/RUN SOURCE`、`$$` 美元块、关键字标识符与 `CREATE OR REPLACE` 修复。
- `z.host`（1）：`ZHostTest` 验证 SQL 建的类对源码可见、批量 RUN 与运行态快照。
- `z.db`（5）：`ZdbEngineTest`（4）验证内存引擎、SQL 演示脚本、启动类与 JDBC ServiceLoader；`ZdbPortedSuiteTest`（1）驱动 43 个移植用例，覆盖 Value/Lexer/Parser/B+Tree/Table/Txn/SQL 端到端/并发插入/JDBC。
- `z.legacy`（4）：归档的 v1 前端 `LexerTest` / `ParserTest`，验证历史词法位置与 AST 形状，不参与执行链路。

端到端测试走真实进程和 `.zbc` 文件，覆盖模块间契约、退出码与跨平台换行差异；双模式一致性测试防止两条路径漂移；SQL 测试用 JUnit `@TempDir` 隔离每个 `.zrun` 目录。

---

## 代码一览

```z
class Counter {
    var count: int;

    fn init() {
        this.count = 0;
    }

    fn inc() -> int {
        this.count = this.count + 1;
        return this.count;
    }
}

fn factorial(n: int) -> int {
    if (n <= 1) {
        return 1;
    }
    return n * factorial(n - 1);
}

fn main() {
    var a: int = 3;
    var b: int = 4;
    var c: int = a + b * 2;
    print(c);              // 11
    print(factorial(5));   // 120

    var counter: Counter = new Counter();
    counter.init();
    print(counter.inc());  // 1
    print(counter.inc());  // 2
}
```

---

## 文档

### 当前实现（v1）
- `spec/Z-Language.md` — v1 语言规格（词法、EBNF、语义规则）
- `spec/zbc-format.md` — 二进制格式与 43 条指令契约
- `DESIGN.md` — 当前单模块架构、四大功能包、内存模型、GC 与迭代路线

### Z2 重构与 AI 协作
- `spec/Z2-Java-SQL-Design.md` — **Z2 完整设计**：Java 风格语法、八大数据类型、SQL 实时修改、持久化运行目录
- `docs/ARCHITECTURE.md` — **目标架构**：按目录实现、最小职责、依赖矩阵、扩展点、分阶段重构计划
- `docs/AI-USAGE.md` — **AI 使用说明**：AI 维护项目的任务路由/任务卡模板，以及 AI 生成 Z2 源码与 SQL 的规则
- `AGENTS.md` — AI 入口规则与不可违反的边界

---

## 当前状态

- 单 Maven 项目构建通过，**59 个 JUnit 测试全绿**（9 引擎 + 15 端到端/双模式 + 25 顶层内核/SQL/调试入口 + 1 宿主门面 + 5 zdb 内嵌数据库 + 4 legacy 历史单测；zdb 套件内部还执行 43 个原仓库自包含用例，详见测试结构）。
- **单一内核**：v1 与类 Java 两种语法解析到同一套 AST，共享 `z.lang/compiler/runtime/vm`；四个原入口保持兼容（`z.compiler.Main`/`z.runtime.Main`/`z.engine.Main`/`Launcher`），新增 `z.SourceMain`（源码直跑）、`z.vm.Main`（字节码运行）、`z.sql.Main`（SQL 入口，亦可 `java -jar --sql` 转发）。原 `z.z2.*` 包已删除，v1 旧前端归档到 `z.legacy` 仅供历史单测。
- **zdb 完整移植**：`z.db.*` 保留 zdb 的 SQL→AST→Executor→B+Tree→Row→ResultSet、表级 2PL、UndoLog、Java API、JDBC 与 REPL 全链路；新增 `ZdbEngine`/`ZdbEngineMain`，可用 `java -jar target/z.jar --zdb` 直接运行 `examples/zdb/demo.sql`。该库是纯内存关系表引擎，当前不替代 Z2 的 `z.sql/store/console` 对象数据平面。
- **omni-dev 功能回迁**：从 omni-dev 的 `com.omni.framework.z` 回迁 `RUN CLASS/RUN SOURCE`、`$$` 美元块、关键字作为标识符、`CREATE OR REPLACE` 校验修复、`ADD METHOD` 探针修复；新增框架无关的 `z.host.ZHost` 宿主门面，SQL 建的类可直接被源码 `new`。omni 的 Spring/JSON zdb 后端运行时因强耦合未直接迁移。
- 双执行模式（编译执行 vs 源码直跑）经 GoldenTest、DualModeParityTest、V1CompatibilityTest 三重逐字节一致性验证。
- Z2 支持八大数据类型、Java 风格类/字段/构造器/方法/访问控制、`for/while/do/break/continue`、三元、复合赋值、强转、位运算；SQL 平面支持类与对象 CRUD、方法调用、事务、checked 类型转换、WAL 与快照恢复。
- **v2.0 明确不实现**：继承、接口、多态、数组、异常、字符串核心类型、JOIN/子查询/聚合。以设计文档 `spec/Z2-Java-SQL-Design.md` 第 1.3、12 节为准。
- 详细语言特点、能力清单与迭代路线见上文及 `DESIGN.md`；Z2 取舍见 `spec/Z2-Java-SQL-Design.md`。
