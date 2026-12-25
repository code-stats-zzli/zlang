# AI 使用说明：开发 Z2 项目 & 用 Z2 写程序

> 本文有两个读者：
> 1. **维护项目的 AI**：按目录、职责、依赖规则安全重构和扩展 Z2。
> 2. **作为宿主使用 Z2 的 AI**：生成 Z2 源码、SQL 命令、Java 调用代码。
>
> 先读 `AGENTS.md` 和 `docs/ARCHITECTURE.md`，再读本文。

### 实现状态与真实包名（重要）

`ARCHITECTURE.md` 与本文的任务路由表描述的是**目标架构契约**，其中的包名（如 `lang.token`、`bootstrap.ModeRouter`、`console.format`）是设计态的命名。项目已完成**单一内核收敛**，`z.z2.*` 已删除，v1 旧前端归档到 `z.legacy`。**按真实路径改代码，不要按设计态包名找文件**：

| 设计态角色 | 当前真实包/文件 | 状态 |
|---|---|---|
| 语言内核前端 | `z.lang.*`（TokenType/Lexer/ZType/Token/Ast/Parser/Sema） | 已实现，单一内核（Java 风格 + 八类型 + v1 兼容语法） |
| 编译 | `z.compiler.*`（Main/Compiler/Bytecode） | 已实现（.zbc 写出，委托内核） |
| 运行 | `z.runtime.*`（Main/Interpreter/ObjectHeap/Values/ZObject） | 已实现（解释器 + GC） |
| 字节码虚拟机 | `z.vm.*`（Vm/Main） | 已实现 |
| 引擎整合 | `z.engine.*`（ZEngine/EngineKernel/api/Main） | 已实现（热重载 + 宿主调用，委托内核） |
| SQL 解析 | `z.sql.*`（SqlLexer/SqlParser/SqlAst/SqlToken/Main） | 已实现 |
| SQL 存储 | `z.store.*`（ClassDef/Catalog/ObjectStore/CommandLog/Snapshot/RuntimeDirectory/Json/Values） | 已实现 |
| SQL 编排 | `z.console.*`（SqlEngine/SqlResult/SchemaSource/Repl） | 已实现 |
| 宿主门面 | `z.host.ZHost`（ZEngine + SqlEngine + 运行态快照，不依赖 Spring/Jackson） | 已实现（SQL 类对源码可见、类详情/引用/DDL、运行日志） |
| Web 演示 | `zlang-web/src/main/java/z/web/*` + `zlang-web/src/main/resources/static/*` | 已实现（REST 真执行 + 三栏运行态 + 编辑器内运行 main） |
| 入口 | `z.Launcher`、`z.SourceMain`、`z.compiler.Main`、`z.runtime.Main`、`z.vm.Main`、`z.engine.Main`、`z.sql.Main` | 全部可用 |
| 归档 | `z.legacy.*`（v1 前端 + 历史单测） | 只读归档，不被生产代码依赖 |
| `bootstrap.ModeRouter` | 无对应实现；入口由各 `Main` + `Launcher` 承担 | 设计态，未实现 |

`SqlEngine` 已承担设计文档中 `CommandExecutor` 的职责（校验→事务副本→执行→WAL→原子安装）。新增能力时优先扩展真实类，不要新建设计态包。给语言加语法/类型时只改 `z.lang`/`z.vm`，不要碰 `z.legacy`。

**示例语法约定**：对外“源码运行”示例（Launcher 默认源码、`ZHost.examples()`、Web 前端示例、`examples/v2/*.z`、`demos/dynamic-render/*.z`、`demos/live-graph/*.z`、`examples/sql/*.sql`、AI 生成的 Z 代码）统一使用类 Java 语法；`fn/var/->` v1 语法仅用于 `examples/*.z` 的历史 golden 回归，后续废弃，不再作为新示例或演示入口。

**Web 运行态约定**：当前工作目录即主项目空间，Web 不持有后台运行循环，也不把 main 的执行塞进会话 `ZHost`；`sessionId` 只代表 Z + SQL 交互环境。点「▶ 运行」由 `ZRunProcess` 启动**独立 JVM 进程**（`z.RunProcessMain`）执行真实 main，按「程序会不会结束」分三种模式：① main 与所有非守护线程结束 → JVM 自然退出、无进程 ID、不可交互（一次性）；② main 未结束（常驻服务/循环/长时等待）超过退出判定窗口 → 返回 PID，登记到 `status.processes`，可通过 `POST /api/workspace/send` 向同一进程发送交互式 Z/SQL 命令（与主程序共享对象表），通过 `POST /api/workspace/stop` 停止；③ `POST /api/workspace/interactive` 启动纯交互进程（`z.RunProcessMain --repl`，不运行 main，stdin 读取器为非守护线程），全局变量跨命令保留，关闭界面或停止即退出。进程 stdout 与退出码写入运行日志，不污染会话类面板和对象库。中栏顶层页签固定为 `代码 / 类 / SQL / 关系图 / SQL命令`；SQL 只有执行区，代码独立成页且排在第一位。顶部运行控件与工具按钮同层级：候选来自 `GET /api/workspace/run-targets`，列出工作目录全部 `.z`（`label` 类名 / `path` 全路径 / `hasMain` / `entry` / `mainClass` / `runnable` / `className`），前端下拉与代码页文件树只显示类名/目录名，完整路径通过 `title` 悬浮显示；默认 `demos/live-graph/main.z`（主类 `Sensor`，同目录加载 `Reading` / `Dashboard`）；「▶ 运行」走 `POST /api/workspace/run`，由 `ZDemoService.runWorkspaceOnce` 合并入口 + 同目录非 main 依赖后交由 `ZRunProcess` 在独立 JVM 中执行一次真实 main；没有 main() 时不补入口、不启动进程，直接结束。代码页为 zedit 编辑区，含 `main()` 的源码在 main 声明行上方显示 CodeLens 风格「▶ 运行」按钮（编辑区头同步显示），点击走 `POST /api/workspace/run-source`，以编辑器当前内容为入口并叠加同目录类依赖；`POST /api/source/create-class` 固定 `scope=workspace`，`dir` 是相对项目根的安全路径（文件或目录均可，单文件传 `file`），只按完整类定义加载——抽取 `class` 块走 `CREATE OR REPLACE CLASS ... FROM SOURCE` 注册，不补 `main`、不运行入口、不调用顶层函数。工作目录源码树（`GET /api/workspace/tree`）常驻左侧「类列表」原位置，默认显示且不随顶层页签切换；原整块类列表已迁至底部最右「类列表」页签（`#classListPanel` / `#classTree`），点类名切到中栏「类」页、双击打开编辑弹窗。DDL 弹窗按 `类 / 字段 / 方法` 三个独立区块显示各自内容与 DDL；SQL 运行示例覆盖删除实例、实例不存在与语法错误，失败进底部 SQL 日志。底部固定为 `运行日志（含执行记录）/ SQL执行 / 查询结果 / 类列表` 四个页签；带返回行的语句由 `js/common.js` 的 `queryTablesHtml` 单独渲染成表格（顶部 SQL 面板与底部查询结果页共用）。

**Web 关系图约定**：`GET /api/graph?sessionId=` 返回 `nodes`（`kind=class|object`）+ `edges`（`kind=type|own|heap`），实例不做截断。`js/graph-tab.js` 从无入边类作入口按层次布局，实线箭头表示引用、虚线表示实例归属；悬浮节点显示类/对象详情；全部图元挂在 `graphViewport` 变换组下，按住 `graphStage` 拖动平移，滚轮/按钮按指针锚点缩放并更新 `graphZoomLabel`，「复位」回到 100% 与原点；单个类节点可独立拖拽，偏移量存在 `nodeOffsets`，`effectivePos/edgePath/redrawEdges` 让相连边实时重连并在重绘后保留；「全屏」切换 `graphStage.fullscreen`，`Esc` 或离开运行态自动退出；点「重新渲染」重新拉取并整图重画，保留当前视图变换，禁止只靠局部 DOM 拼贴。交互回归脚本：`tests/graph-interaction-check.js`（`node tests/graph-interaction-check.js`）。

**Web SQL 命令手册与控制台约定**：`js/sql-doc-tab.js` 只收录 `SqlParser` 真正实现的 24 条命令，按 `DDL / DML / CALL·RUN / DESCRIBE·SHOW / 事务与持久化` 分类；每条必须有语法、说明与一段自包含完整示例，通过「复制语法 / 复制示例 / 填入 SQL 执行 / 填入控制台」输出，禁止写成设计稿里未实现的 `ORDER BY`、`LIMIT`、`CASCADE`、`USING`、`CALL Class.method(...)`。`SqlDocExamplesTest` 会把手册里全部示例逐条在真实引擎上执行，新增命令必须同时补示例与测试。SQL命令页为两栏：左侧控制台一次提交一条命令（`help` 本地处理，其余走 `/api/sql`），提示词由固定关键字表 + `App.on('status')` 拿到的 `sqlEngine.classes`（类名 / 字段 / 方法 / 对象 OID）组成，按 `FROM/INTO/CLASS`→类、`SELECT/SET/WHERE`→字段、点号→方法、`@`→数据的上下文优先排序，Tab/↑/↓ 采纳；中间分隔条拖动写 `#sqlConsolePane.style.width`，不再另起面板。新增提示种类时同步补 `tests/graph-interaction-check.js` 的 DOM 契约。

**Web 前端约定**：`static/js/common.js` 只放会话、API、弹窗、格式化与轮询；每个页签一个 `*-tab.js`，通过 `ZApp.register(name, module)` 注册并在 `app.js` 统一初始化；新增页签不要继续把逻辑堆进 `app.js`。运行态页面以 `/api/status` 为唯一状态源，运行通过 `/api/workspace/run` 与 `/api/workspace/run-source` 触发，所有改类都走 `/api/sql`。

SQL 现支持 `RUN CLASS [CALL m(args)]` 批量执行实例方法、`RUN SOURCE $$...$$` 直接跑一段 Z 程序，以及 `$$` 美元块原样承载 Z 源码；`RUN` 是求值命令，不写 WAL。多语句切分统一走 `z.sql.SqlStatements`，不要在各入口重复写分号切分逻辑。

**内置 `count(类名)`**：语言级内置函数（非 SQL 命令），参数是类名标识符，返回数据平面中该类当前实例数。贯穿 `Sema`（识别为 int）、`Interpreter`（`ToIntFunction<String>` 数据源）、`Compiler`/`Vm`（`INSTANCES` 指令）四层；`ZHost` 用 `ZEngine.withStore` 注入 `SqlEngine::store`，计数从统一对象表实时读取。示例 `demos/live-graph/main.z` 用 `if (count(Sensor) >= 100 ...) return;` 让源码自己封顶对象数。新增类似内置函数时：Sema 开特例、解释器在参数求值前拦截类名参数、编译器发新指令、VM 加分支，并保持源码直跑与编译执行一致。

**统一对象表不变量**：`ZObject` 不再有静态 `NEXT_OID`；oid 唯一由 `ObjectStore.allocateOid()` 分配。`ObjectHeap` 通过 `Supplier<ObjectTable>` 持有当前生效表（兼容事务提交替换），`alloc()` 直接写入该表，`collect()` 从表中移除未标记对象。`ZHost.publishSourceObjects()` 只负责注册类与核对统计，不再搬运对象。新增运行时对象分配路径时必须走 `ObjectHeap.alloc` 或 `ObjectTable.allocateOid()+put`，禁止另建计数器。

**方法重载**：`Sema` 按方法名 + 参数类型选重载（重复签名不含返回类型）；`Bytecode.ClassCode.methods` 以 `Bytecode.methodKey(name, paramTypes)` 为键，`Interpreter` 与 `Vm` 按方法名 + 实参运行时类型选择重载。禁止再按方法名单点索引类方法表。

**String 标准库类**：`ZType.STRING = ZType.ref("String")`，不新增 `Kind`；`ZString extends ZObject` 占 oid、进关系图；`ObjectStore.intern` 驻留字面量，拼接走 `StringMethods.newString` 非驻留分配；字节码用 `LDC_STRING` 存文本而非对象引用；`Interpreter` 与 `Vm` 共享 `StringMethods` 与 `Values.binary(..., ObjectTable)`。完整规格见 `spec/String-standard-library-design.md`，测试见 `z.P0AndStringTest`。

---

## 第一部分：AI 维护项目

### 1. 开场必读顺序

每次接手任务，按这个顺序读取，不要跳步：

```text
1. AGENTS.md
2. README.md
3. docs/ARCHITECTURE.md
4. spec/Z2-Java-SQL-Design.md
5. 相关目录的职责表（ARCHITECTURE 第 4 节）
6. 相关 api/ 接口
7. 相关测试
8. 最后才打开具体实现文件
```

如果任务涉及 SQL，还要读：

```text
spec/sql-command-engine-design.md
spec/Z2-Java-SQL-Design.md 第 5-7 节
```

### 2. 工作原则

#### 2.1 先契约，后实现

任何新功能必须按这个顺序落地：

```text
规格文档 → api 接口 → 测试 → 实现 → 文档回写 → 全量验证
```

禁止先写实现再补文档。文档不是装饰，是模块边界的唯一契约。

#### 2.2 一次只跨一层

一次任务最多允许改动：

- 一个主目录的实现；
- 它直接依赖的一个接口；
- 它对应的测试；
- 必要的文档链接。

如果发现自己要改 5 个以上一级目录，说明任务切得太大，应拆分。

#### 2.3 测试先行

- 新语法：先写 `LexerTest` / `ParserTest` / `TypeCheckerTest`。
- 新指令：先写 `CodegenTest` 与 `VmTest`。
- 新 SQL 命令：先写 `SqlParserTest` 与 `SqlExecutorTest`。
- 新迁移：先写 `MigrationTest`，覆盖成功、失败回滚、溢出三类。
- 端到端必须有 golden 或双模式一致性测试。

#### 2.4 不改测试期望值来解释失败

如果 golden 失败，先判断是否是：

1. 实现 bug；
2. 规格变更；
3. 格式/换行差异。

只有确认是规格变更，才允许改期望值，并在提交说明里写明原因。

### 3. 任务路由表

| 用户说 | 先读 | 允许改 | 禁止改 | 验收 |
|---|---|---|---|---|
| 加关键字/字面量 | `lang.token`, `lang.lexer`, spec | `lang.token`, `lang.lexer` | `runtime`, `sql` | LexerTest |
| 加 Java 风格类语法 | `lang.ast`, `lang.parser`, Z2 spec | `lang.ast`, `lang.parser`, `lang.sema` | `compiler`, `runtime` 先别动 | ParserTest + SemaTest |
| 加类型提升规则 | `lang.type`, Z2 spec | `lang.type`, `lang.sema`, 对应测试 | `sql` 自动推断除外 | TypeOpsTest |
| 加控制流语句 | `lang.ast`, `lang.parser`, `lang.sema` | AST/Parser/Sema + 对应后端 | 其他语句实现 | 双模式 golden |
| 加字节码指令 | `bytecode/Opcode.java` | `bytecode`, `compiler.codegen`, `runtime.instr` | `engine`, `sql` | CodegenTest + VmTest |
| 加 native 函数 | `runtime.natives` | `runtime.natives`, `NativeRegistry` | `lang` | VmTest |
| 改热重载 | `engine.hotswap` | `engine.hotswap`, `engine.program` | `sql.store` | ReloadTest |
| 加 SQL 命令 | `sql.ast`, `sql.parser`, `sql.api` | `sql.*`, `console.format`, `store.log` | `compiler` | SqlParserTest + ExecutorTest |
| 加 schema 迁移 | `store.migrate`, `sql.validate` | `store.migrate`, `store.catalog`, 测试 | `lang.parser` | MigrationTest |
| 改持久化格式 | `store.fs`, `store.log`, `store.snapshot` | 对应 codec 与 reader/writer | 业务层 | 兼容/重放测试 |
| 改启动入口 | `bootstrap`, `Launcher` | `bootstrap`, `Launcher` | 语言/运行时实现 | 四个入口手动验收 |
| 更新文档 | 本文与 ARCHITECTURE | 对应 `docs/`, `spec/`, `README` | 源码 | 链接检查 |

### 4. 标准执行循环

```text
1. 确认边界
   从 ARCHITECTURE 找到主目录、依赖、禁止依赖。

2. 写失败测试
   测试放在镜像目录，命名与源码目录一致。

3. 实现最小改动
   只实现当前任务需要的行为，不做顺手重构。

4. 跑定向测试
   ./mvnw -Dtest=XXXTest test

5. 跑全量验证
   ./mvnw clean verify

6. 回写文档
   若接口/行为/目录边界变了，改 ARCHITECTURE 或 spec。

7. 汇报
   用第 6 节格式输出。
```

### 5. 任务卡模板

复制这个模板给 AI：

```markdown
## 任务
用一句话说明目标。

## 需求边界
- 必须实现：
- 明确不做：
- 兼容性要求：

## 先读
- docs/ARCHITECTURE.md 第 X 节
- spec/Z2-Java-SQL-Design.md 第 X 节
- 相关 api 接口

## 允许修改
- src/main/java/z/...
- src/test/java/z/...
- docs 或 spec（如需要）

## 禁止修改
- 其他目录
- 测试期望值（除非规格变更并说明）

## 验收
- [ ] 定向测试通过
- [ ] ./mvnw clean verify 通过
- [ ] v1 golden 通过
- [ ] 双模式一致性通过（如涉及语言/字节码）
- [ ] 文档已回写

## 汇报格式
按 AI-USAGE.md 第 6 节输出。
```

### 6. AI 汇报格式

每次完成改动，按下面格式汇报：

```text
[边界]
本次改动属于哪个目录/层，依赖了谁，没有依赖谁。

[文件]
- 新增：...
- 修改：...
- 删除：...

[行为]
用户可观察到的变化。

[测试]
- 定向测试：...
- 全量验证：BUILD SUCCESS / FAIL
- golden / 双模式：通过 / 未跑及原因

[风险]
未覆盖场景、兼容性风险、后续任务。
```

### 7. AI 禁止事项

1. 禁止一次性重排所有包路径。
2. 禁止把新逻辑塞进 `Util/Manager/Helper`。
3. 禁止 `lang` 依赖 `runtime`，即使只是取一个值类。
4. 禁止 `sql` 直接调用 `compiler`；需要校验方法源码时走 `lang.sema`。
5. 禁止静默吞异常；所有失败必须形成 `Diagnostic`。
6. 禁止失败命令写 `commands.log`。
7. 禁止绕过 TypeChecker 动态执行 SQL 生成的方法体。
8. 禁止为了让测试通过而改 golden 期望值。
9. 禁止在 REPL 中拼接未转义的 SQL 字面量。
10. 禁止新增一个入口类来绕过 `bootstrap.ModeRouter`。

### 8. 断点续做

如果任务中断，恢复时先做：

```text
1. git status 看改动范围
2. TaskList 看任务状态
3. ./mvnw test 判断当前是否可编译
4. 读最近修改文件的 api 契约
5. 从失败测试继续，不从头重写
```

---

## 第二部分：AI 作为宿主使用 Z2

### 9. 稳定入口（重构完成后）

| 场景 | 推荐 API | 不推荐 |
|---|---|---|
| 运行 Z2 源码 | `z.engine.api.ZEngine` | 直接 new Parser |
| 编译 `.z` | `z.compiler.api.Compiler` | 直接调用 CodeGenerator |
| 运行 `.zbc` | `z.runtime.api.Vm` | 直接操作 Frame |
| SQL 实时修改 | `z.sql.api.SqlEngine` | 手写 Catalog 文件 |
| 宿主输出 | `OutputSink` | 直接 `System.out` |
| GC 根注册 | `RootProvider` | 全局静态列表 |
| 结果渲染 | `console.format.ResultRenderer` | 自己拼表格 |

### 10. 生成 Z2 源码的规则

AI 生成 Z2 代码时必须遵守：

1. 所有变量、参数、字段、返回值都要显式类型。
2. 基本类型用八种：`byte short int long float double char boolean`；文本用标准库 `String`（`"..."`，占 oid、按内容驻留、`==` 比较内容）。
3. `void` 只用于不返回值的方法。
4. 引用类型必须是已存在的类名；`null` 只能用于引用。
5. 支持 `T[]` 数组、类继承 `extends`、`static` 字段与 `static {}`、`final`、`synchronized`、接口、异常与类级泛型（类型擦除）、`enum` 与 `switch`、`@interface` 注解与运行期读取、8 个包装类与自动装箱拆箱、`try (AutoCloseable r = ...)`、增强 `for (T x : array)`、`instanceof`；`abstract` 仅保留 token，暂不可用于声明抽象类/方法；`String` 已实现为内置类，但不支持 `new String(...)`；标准库在 `stdlib/`，标准异常体系由 `stdlib/std/lang/*.z` 实现，内核仅保留未加载类库时的兼容引导签名，加载标准库后短名优先解析到 `std.lang.*`。
6. 整数字面量要匹配类型：`long` 用 `L`，`float` 用 `f`，`double` 用 `d` 或默认小数。
7. 窄化转换必须显式强转。
8. 优先写小而纯的方法，便于类型检查与测试。
9. 不要写依赖执行顺序的副作用链；赋值是语句，不是表达式。
10. 生成后应能被 `TypeChecker` 无诊断通过。

示例：

```java
public class ScoreBoard {
    private int score;
    private boolean active;

    public ScoreBoard(int score) {
        this.score = score;
        this.active = true;
    }

    public int add(int delta) {
        this.score = this.score + delta;
        return this.score;
    }

    public boolean isActive() {
        return this.active;
    }
}

public static void main() {
    ScoreBoard board = new ScoreBoard(10);
    print(board.add(5));
    print(board.isActive());
}
```

### 11. 生成 SQL 命令的规则

1. 每条命令以 `;` 结尾。
2. 一次只做一件事；复杂变更用 `BEGIN/COMMIT`。
3. DDL 中的类型用 Z2 八类型；引用字段用 `REF(ClassName)`。
4. oid 引用写成 `@1`、`@2`。
5. 不要使用 JOIN、子查询、聚合函数、GROUP BY。
6. 方法源码必须包在双引号字符串中，内部使用 Java 风格 Z2 语法。
7. 不要依赖失败命令产生任何效果；失败命令不会写日志。
8. 多步数据修改必须显式事务，便于回滚。

示例：

```sql
BEGIN;
CREATE CLASS Counter (
    value int DEFAULT 0,
    step  int DEFAULT 1
);
INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID;
COMMIT;

SELECT OID, value, step FROM Counter WHERE value >= 10;
```

### 12. Java 宿主调用示例

```java
import z.engine.api.ZEngine;
import z.sql.api.SqlEngine;
import z.sql.api.SqlResult;

import java.nio.file.Path;

public class AiHostExample {
    public static void main(String[] args) {
        ZEngine engine = ZEngine.open(Path.of(".zrun"));

        engine.load(Path.of("examples/v2/main.z"));
        engine.runMain();

        SqlEngine sql = engine.sql();

        SqlResult created = sql.execute(
            "CREATE CLASS Counter (value int DEFAULT 0, step int DEFAULT 1);"
        );

        SqlResult inserted = sql.execute(
            "INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID;"
        );

        SqlResult queried = sql.execute(
            "SELECT OID, value FROM Counter WHERE value >= 10;"
        );

        engine.checkpoint();
    }
}
```

宿主应检查 `SqlResult` / `Diagnostic`，不要只看是否抛异常。失败命令会以诊断形式返回，且不会落盘。

### 13. AI 处理诊断

所有错误都应结构化：

```text
Diagnostic(code, severity, position, message)
```

推荐处理流程：

```text
1. 读 code 判断错误类别
2. 读 position 定位源码或 SQL 片段
3. 做最小修复
4. 重新提交同一命令/源码
5. 最多重试 3 次；仍失败则向用户报告，不要猜着改规格
```

常见错误类别：

| code 前缀 | 含义 |
|---|---|
| `LEX` | 非法字符、字面量格式错误 |
| `PARSE` | 语法结构错误 |
| `TYPE` | 类型不匹配、窄化、重载歧义 |
| `SEMA` | 未定义符号、访问控制、return 检查 |
| `SQL` | SQL 语法或命令不支持 |
| `SCHEMA` | 类/字段不存在、迁移不兼容 |
| `TX` | 事务冲突、回滚 |
| `STORE` | 文件损坏、日志校验失败 |

### 14. AI 与用户的交互建议

当需求信息不足时，AI 应按优先级询问：

1. 目标是**设计确认**还是**直接实施**？
2. 是否允许破坏 v1 兼容？
3. 是否允许改持久化格式？
4. 是否接受新增依赖？
5. 验收标准是单元测试、golden，还是端到端 REPL 演示？

不要在信息不足时擅自：

- 删除旧入口；
- 改 golden 数据；
- 改 `.zbc` 老版本兼容策略；
- 把 `String` 塞进八类型；
- 让 SQL 绕过类型检查。

---

## 14A. 独立类库契约（已实现）

语言层已补齐独立类库所需的五项能力，改动必须同时通过源码直跑与编译执行：

| 能力 | 实现落点 | 约定 |
|---|---|---|
| `package` / `import` / 全限定名 | `TokenType`/`Lexer`/`Ast.Program`/`Ast.ClassDecl`/`Parser`/`Sema` | 类表按 `qualifiedName` 建键；`resolve` 顺序为当前包 > 显式 import > 唯一短名；无包源码完全兼容 |
| `T[]` 数组与下标 | `ZType.ARRAY`/`ZArray`/`Ast.ArrayNew|ArrayInit|Index`/`Bytecode.Op.NEW_ARRAY|ARRAY_*` | `new T[n]`、`new T[] {...}`、`a[i]`、`a.length`；GC 根遍历数组元素 |
| `extern` 原生函数 | `NativeRegistry` 白名单、`Ast.ExternDecl`、`Bytecode.Op.EXTERN` | 仅允许已注册签名（math/time/io/str/object/array/system/annotation/concurrent/fs/codec/regex/net/reflect），`Sema` 校验返回与参数类型，禁止任意宿主 Java 反射与静态方法调用 |
| 接口 / 异常 / 泛型 | `Ast.ClassDecl.isInterface|interfaces|typeParams`、`ZThrowSignal`、`TypeHierarchy`、`Generics` | 接口方法契约由 `Sema` 校验；`try/catch/finally/throw` 双模式一致；泛型按类型擦除实现，运行时无类型实参 |
| 按类编译 + ZBC3 符号表 | `Zbc3`/`ZbcLibrary`/`ZbcMain`/`LibraryBridge` | 详见 `spec/zbc-format.md` 第 5 节；`Sema.check(program, signatures, natives)` 可从 `.zbc` 读签名，无需源码 |

**静态调用**：`ClassName.method(args)` / `pkg.ClassName.method(args)` 在 `Sema` 按 `classRef` 解析，
`Compiler` 发 `CALL_STATIC`（操作数 `全限定类名.方法名`），`Vm` 与 `Interpreter` 分别按静态方法分派。
静态字段支持 `GET_STATIC`/`PUT_STATIC` 与 `<clinit>` / `static {}`；源码直跑跨库访问静态字段经 `LibraryBridge` 转发到 `Vm`。

**类库调用桥**：`z.runtime.LibraryBridge` 由 `z.engine.EngineKernel` 实现并注入 `Interpreter`，
把库方法调用转发到共享同一 `ObjectTable` 与 `NativeRegistry` 的 `Vm`。`runtime` 不得依赖 `compiler`/`vm`，
跨层只走 `LibraryBridge` 接口；库对象分配必须走 `ObjectTable.allocateOid()+put`，保证统一 OID。

**命令行**：`z.compiler.ZbcMain <源文件或目录> --out-dir <目录> [--lib <已编译目录>]` 独立编译 `.zbc`；
`z.compiler.Main` 与 `z.vm.Main` 支持 `--lib <目录>` 挂载类库；`ZEngine.loadLibrary(Path)` 可在源码直跑模式挂载 `.zbc`。
**标准目录**：标准类库源码与构建工具统一放在仓库根 `stdlib/`，按 package 分目录（`stdlib/std/<pkg>/<Class>.z`），
每个源文件恰好一个顶层类，可带顶层 `extern` 声明；禁止把标准库源码放进 `examples/`。
`bash stdlib/build.sh [输出目录]` 逐文件编译为 ZBC3 `.zbc`（默认 `build/stdlib/lib/<pkg>/<Class>.zbc`）。
当前 `z.stdlib` 版本 `3.5.0`（`minZbcVersion = 9`），共 212 个 Z 源码类，按包分目录：
`std.concurrent.{Mutex,AtomicInt,AtomicLong,Thread,ReentrantLock,Semaphore,CountDownLatch,ConcurrentHashMap,ThreadLocal,Callable,Future,ExecutorService}`、
`std.codec.{Base64,Charsets,Hex,UrlCodec,Zip}`、
`std.io.{AutoCloseable,InputStream,OutputStream,Reader,Writer,ByteArrayInputStream,ByteArrayOutputStream,FileInputStream,FileOutputStream,FileReader,FileWriter,BufferedReader,BufferedWriter,PrintStream,StdoutStream,StderrStream,File,Path,Files,Stdio,Console,ObjectSerializer,RandomAccessFile,Resources}`、
`std.json.{Json,JsonValue,JsonParser,ObjectJson}`、`std.log.Logger`、
`std.net.{HttpClient,Socket,Uri}`、`std.regex.{Pattern,Matcher,Regex}`、
`std.lang`（8 个包装类、`StringBuilder`、`System`、41 个标准异常/错误类）、
`std.math.{Math,MathExt}`、`std.reflect.{Annotations,Class,Method,Field}`、`std.test.Assert`、`std.text.Strings`、
`std.time.{Clock,Time,Duration,Instant,LocalDate,LocalDateTime,LocalTime,Period,ZoneOffset,OffsetTime,OffsetDateTime,Year,YearMonth,MonthDay,Month,DayOfWeek,ChronoUnit,DateTimeException,DateTimeFormatter,ZoneId,ZonedDateTime}`、
`std.util.{List,ArrayList,Map,HashMap,Set,HashSet,Objects,Optional,Arrays,ArrayUtil,Counter,IntList,Pair,StringList,Iterator,Iterable,Comparator,Queue,Deque,ArrayListIterator,HashSetIterator,ArrayIterator,Collections,LinkedList,ArrayDeque,LinkedHashMap,TreeMap,TreeSet,Stream,function.*}`（其中 `function.*` 为 Java 8 全部 43 个函数式接口）；
`String` 仍由 `Sema.builtinStringClass()` 内置。
`stdlib/zlib.json` 是类库清单（名称、版本、最低 ZBC 版本、原生白名单与依赖），
`z.compiler.ZbcDocMain` 可导出 `API.md`，`z.engine.ZTestMain` 运行 `stdlib/tests/*.z` 里的 `test*` 函数（当前 61 个用例），
`z.compiler.ZbcPackMain pack/unpack/inspect` 打成 `.zpak` 分发包，`z.compiler.ZbcRepo install/resolve` 管理本地版本仓库，
Web 演示台通过 `/api/library` 与 `/api/library/load` 挂载白名单类库。
示例见 `examples/zbc/build.sh`（调用 `stdlib/build.sh`），双模式与符号表测试见
`z.test.StdlibFeatureTest`、`z.test.ZbcLibraryTest`、`z.test.StdlibLibraryTest`。

**jar 内嵌标准库**：`z.compiler.ZbcBundleMain` 在 Maven `process-classes` 阶段把 `stdlib/std/**/*.z`
编译为单个 ZBC3 库包 `z/stdlib/stdlib.zbc`（212 类）并附带 `zlib.json`，
随 `z.jar` 一起分发。`ZbcLibrary.standard()` 从 classpath 读取该库包（未内嵌时返回 `empty()`），
`ZEngine.withStandardLibrary(sink)` / `loadStandardLibrary()` 直接挂载；
`z.Launcher --stdlib <源文件或目录>`、`z.compiler.Main --stdlib`、`z.vm.Main <program.zbc2> --stdlib`、
`z.compiler.ZbcMain --stdlib`、`z.engine.ZTestMain --stdlib` 均可免外部 `--lib` 运行。
显式 `--lib` 与内嵌库可同时使用，`ZbcLibrary.merge` 负责合并（外部条目优先）。

### 14B. 多线程与并发契约（已实现）

| 能力 | 实现落点 | 约定 |
|---|---|---|
| 宿主安全点 | `z.runtime.ExecutionGate`、`ZEngine.gate()` | 读写锁：多读者并发、单写者独占；`install` 持写锁，`runMain`/`invoke`/Z 线程持读锁，`atSafepoint` 供宿主 STW 维护 |
| 线程安全对象表 | `z.db.data.store.ObjectStore`、`z.runtime.ObjectHeap`、`z.runtime.StaticStore` | OID 原子分配；堆同步分配/回收并支持多解释器帧注册 GC 根；静态字段按类初始化互斥量 |
| 监视器 | `z.lang.Synchronized`、`Bytecode.Op.MONITOR_ENTER/MONITOR_EXIT`、`z.runtime.Monitors` | `synchronized (objOrArray) { ... }` 可重入；ZObject/ZArray 各持 `ReentrantLock`；异常/return/break/continue 均释放锁 |
| 原生并发白名单 | `NativeRegistry.standard()` 的 `concurrent.*` | `mutexLock/mutexUnlock/mutexTryLock/threadStart/threadJoin/threadAlive/threadActiveCount/sleep/yield`；启动器由 `ZEngine` 通过 `withThreads` 装配 |
| Z 线程 | `z.engine.ZThreads`、`std.concurrent.Thread` | 每个线程独立 `Interpreter` 调用帧，共享 `ObjectTable`/`StaticStore`/`Monitors`；入口为无参顶层函数或 `ClassName.staticMethod`；子线程异常输出到宿主输出流 |
| 标准并发类 | `stdlib/std/concurrent/*.z` | `Mutex`（可重入锁）、`AtomicInt`（基于 `synchronized (this)` 的原子计数）、`Thread`（启动/等待/休眠） |

**跨线程共享不变量**：Z 对象直接共享同一 `ZObject` 实例与 OID；对共享字段的复合读改写必须由
`synchronized` / `Mutex` / `AtomicInt` 保护；禁止在 Z 线程中调用 `ZEngine.load`/`reload`（写锁会等待读锁释放导致自锁）。
`ZType.OBJECT` 的文本形式为 `Object`，可作为 `extern` 参数类型并安全往返 `.zbc`。

### 14C. 枚举、注解、集合、字符串工具与异常体系契约（已实现）

| 能力 | 实现落点 | 约定 |
|---|---|---|
| `enum` 与 `switch` | `TokenType`/`Lexer`/`Parser.parseEnum|parseSwitch`/`Ast.ClassDecl.isFinal` | `enum` 降级为 `final class`，生成 `name()/ordinal()/toString()/values()/valueOf()`，常量为 `<clinit>` 构造的 `public static final` 字段；`switch` 降级为 `if/else` 链，支持 int/String/枚举常量与空 case 穿透 |
| `@interface` 与运行期注解 | `Ast.Annotation`、`AnnotationStore`、`Zbc3.VERSION=4`、`std.reflect.Annotations` | 编译期内置 `@Override/@Deprecated` 校验；注解与 `@interface` 默认值写入 `.zbc`，运行期通过 `annotation.*` 原生与 `std.reflect.Annotations` 只读查询 |
| 包装类与自动装箱拆箱 | `Values.unbox/convertWithTable/cast`、`Sema.isBoxingCompatible`、`Vm.matchesParam` | 8 个包装类为 `std.lang.*` 普通 `ZObject`（字段名 `value`）；赋值/传参走溢出检查，显式强转 `(byte)/(short)/(char)` 走回绕语义；`Object` 参数接受任意值并自动装箱 |
| 集合框架 | `stdlib/std/util/{List,ArrayList,Map,HashMap,Set,HashSet}.z` | 泛型擦除后的 `Object` 元素；`HashMap` 开放定址 + 线性探测，依赖 `object.hash/object.equals`；`ArrayList` 基于可扩容 `Object[]` |
| 字符串与工具 | `Sema.builtinStringClass()`、`StringMethods.invoke|invokeStatic`、`stdlib/std/lang/StringBuilder.z`、`stdlib/std/util/{Objects,Optional,Arrays}.z` | `StringBuilder` 以 `char[]` 缓冲倍增扩容；内置 `String` 与 `std.text.Strings` 提供 `split/join/format/startsWith/endsWith/repeat/...`；`Arrays.sort` 覆盖 `int[]/long[]/double[]/String[]` |
| 标准异常体系 | `stdlib/std/lang/*.z`（23 个类）、`Sema.builtinClasses()`、`Compiler.builtinClassCodes()` | 标准异常由 Z 源码实现并通过 `TypeHierarchy` 层级匹配；内核仅保留未加载类库时的兼容引导签名；`Sema.resolve`、`Interpreter`（经 `LibraryBridge.resolveClassName`）与 `Vm.resolveShortName` 在同名冲突时优先带包的 `std.lang.*` |

**构建注意**：标准库类间存在继承与前向引用，`stdlib/build.sh`、`StdlibLibraryTest.buildStdlib()` 与
`ConcurrencyTest.buildStdlib()` 采用多遍编译（先容忍前向引用产出签名，最后一遍完整编译）。
编译单文件时 `ZbcMain` 会排除当前源文件自身的旧签名，避免同名类重复定义。

### 14D. IO/网络/数据格式/日期时间与语言进阶契约（已实现）

| 能力 | 实现落点 | 约定 |
|---|---|---|
| 宿主能力授权 | `z.runtime.FsService`、`CodecService`、`NetService`、`NativeRegistry.withFileSystem/withCapabilities/withNetwork`、`ZEngine.withFileSystem/withCapabilities/withNetwork` | `NativeRegistry.standard()` 注册全部官方签名以便离线编译标准库；文件与网络默认在运行期抛 `SecurityException`，需宿主显式授权。所有路径经 `FsService.within` 限制在授权根目录内，禁止 `../` 越界；网络默认关闭，CLI 用 `--net` 开启 |
| `try-with-resources` | `Parser.parseTry` 降级 | `try (AutoCloseable r = expr; ...)` 降级为资源声明 + 外层 `try/finally` 逆序调用 `close()`，不新增 AST 节点；异常路径同样关闭 |
| IO 流继承关系 | `stdlib/std/io/*.z` | `AutoCloseable` 为根接口；`InputStream`/`OutputStream`/`Reader`/`Writer` 实现 `AutoCloseable`；`ByteArrayInputStream`/`FileInputStream` 继承 `InputStream`，`ByteArrayOutputStream`/`FileOutputStream`/`PrintStream` 继承 `OutputStream`，`FileReader`/`BufferedReader` 继承 `Reader`，`FileWriter`/`BufferedWriter` 继承 `Writer`；`File`/`Path`/`Files`/`Stdio` 为值对象与静态工具门面 |
| 网络与下载 | `NetService`、`stdlib/std/net/{HttpClient,Socket,Uri}.z` | `HttpClient.get/post/status/download` 与 `Socket` 支持；`download` 返回写入字节数，目标路径仍须位于授权根目录；`Uri` 解析 scheme/host/port/path/query 参数 |
| 编解码与正则 | `CodecService`、`stdlib/std/codec/*`、`stdlib/std/regex/*` | Base64/Hex/URL/字符集转换；`Pattern`/`Matcher`/`Regex` 由宿主持有 `java.util.regex` 句柄（Z 层仅见 long 句柄），用毕须 `close()` |
| JSON 真解析 | `stdlib/std/json/{Json,JsonValue,JsonParser}.z` | `Json.parse(String)` 递归下降解析为 `JsonValue` 值树，`Json.stringify(JsonValue)` 序列化；`JsonValue` 记录键的首次插入顺序，避免 `HashMap` 哈希槽位序导致输出不稳定；保留原有 `Json.field/object/array` 片段构造器 API |
| 日期时间 | `stdlib/std/time/{Duration,Instant,LocalDate,LocalDateTime,DateTimeFormatter}.z` | `LocalDate` 支持 epochDay 与加减天，`LocalDateTime` 支持 millis 与加减，`DateTimeFormatter` 支持 `yyyy/MM/dd HH:mm:ss` 格式解析与格式化 |
| 语言进阶 | `TokenType.ABSTRACT`/`INSTANCEOF`、`Parser.lowerEnhancedFor`、`Parser.parseBinary` | `instanceof` 降级为原生 `object.instanceOf(value, "TypeName")`；`for (T x : array)` 降级为缓存数组 + 下标循环；`Compiler` 对带点号的原生降级调用发 `EXTERN` 而非 `CALL` |

**CLI 能力参数**：`z.engine.Main` 与 `z.vm.Main` 均支持 `--lib <zbc-dir>`、`--fs-root <dir>|--no-fs`、`--net`、`--args <...>`；`z.engine.ZTestMain` 支持 `--fs-root`（默认系统临时目录）与 `--lib`。`ZEngine.withOutput(...)` 不授权文件系统与网络，测试涉及 IO/网络须显式使用 `ZEngine.withFileSystem/withCapabilities`。

### 14E. 抽象类、构造器重载与 Iterable 契约（M1–M3，已实现）

| 能力 | 实现落点 | 约定 |
|---|---|---|
| `abstract` 类与方法 | `Ast.ClassDecl.isAbstract`、`Ast.MethodDecl.isAbstract`、`Sema.check`、`Zbc3.VERSION=5` | 抽象类不可实例化；非抽象子类必须实现全部抽象方法；调用抽象方法在运行期报错；抽象标志随 `.zbc` 与无源码符号表往返 |
| 构造器重载与 `this(...)` | `Ast.ClassDecl.constructors`、`Ast.ThisCall`、`Parser`、`Sema`、`Compiler`、`Interpreter`、`Vm` | 按参数列表分派构造器，支持 `this(...)` / `super(...)` 首句委托；`Zbc3` v5 持久化全部构造器签名 |
| `Iterable` 与增强 for | `Ast.ForEach`、`Parser.lowerEnhancedFor`、`Compiler.execForEach`、`stdlib/std/util/{Iterator,Iterable,Comparator,Queue,Deque,ArrayListIterator,HashSetIterator,ArrayIterator,Collections,LinkedList,ArrayDeque,LinkedHashMap,TreeMap,TreeSet}.z` | `for (T x : array)` 降级为缓存数组 + 下标循环；`for (T x : iterable)` 降级为 `iterator()/hasNext()/next()`；迭代器对底层容器取快照数组，避免容器内修改导致的循环依赖 |
| 类库回调源码对象 | `Vm.MethodCallback`、`EngineKernel` 的 `libraryVm` 回派 | 类库 VM 遇到未定义类（即源码类）时回派 `Interpreter.callMethod`，使 `Comparator` 等回调接口可由 Z 源码实现；`Values.cast` 向 `Object` 转型保留装箱对象，避免拆箱后引用赋值失败 |
| 双模式一致性 | `AbstractAndConstructorOverloadTest`、`CollectionsAndIterableTest`、`StdlibLibraryTest` | 源码直跑与 `.zbc` 编译执行共享 `ObjectTable`/`StaticStore`/`NativeRegistry`，输出逐行一致 |

### 14F. System 门面、异常谱系与对象序列化契约（M4，已实现）

| 能力 | 实现落点 | 约定 |
|---|---|---|
| `System` 门面 | `stdlib/std/lang/System.z`、`stdlib/std/io/{StdoutStream,StderrStream}.z`、`NativeRegistry` 的 `system.arraycopy` | `System.out/err` 为行缓冲 `PrintStream`（`io.print`/`io.err` 白名单）；`currentTimeMillis/nanoTime/lineSeparator/getProperty/setProperty/println/readLine/args/arraycopy/gc`；`System.exit(int)` 抛受控 `RuntimeException`，不终止宿主进程 |
| 标准异常谱系 | `stdlib/std/lang/*.z`（41 个异常/错误类） | 补齐 `ArrayIndexOutOfBoundsException`/`ArrayStoreException`/`IllegalMonitorStateException`/`ConcurrentModificationException`、`ClassNotFoundException`/`IllegalAccessException`/`InstantiationException`/`NoSuchMethodException`/`NoSuchFieldException`、`EOFException`、`VirtualMachineError`/`OutOfMemoryError`/`StackOverflowError`/`LinkageError`/`NoClassDefFoundError`、`TimeoutException`/`CancellationException`/`ExecutionException`；全部继承 `Throwable` 层级 |
| 包装类 Java 风格别名 | `stdlib/std/lang/{Integer,Long,Double,Float,Boolean,Byte,Short}.z` | 补充 `parseInt/parseLong/parseDouble/parseFloat/parseBoolean/parseByte/parseShort`、`compare`、`hashCode` |
| 字段与数组白名单 | `NativeRegistry` 的 `object.{unbox,typeOf,fieldNames,fieldType,getField,setField,alloc}`、`array.{length,elementType,get,set,allocate}`、`setTypeFields/typeFieldsOf` | 仅能读写已加载 Z 类声明的实例字段与 `ZArray`；`object.alloc` 只允许白名单类名并填充字段零值，禁止构造任意宿主 Java 类；`EngineKernel` 与 `z.vm.Main` 从源码 AST + `.zbc` 签名注入字段声明 |
| 对象序列化 | `stdlib/std/json/ObjectJson.z`、`stdlib/std/io/ObjectSerializer.z` | JSON 使用 `{"t":类型,"v":值,"e":数组元素类型}` 类型标签无损往返；二进制使用 `0x5A534552` 魔数 + 版本 + 类型标签 + 长度前缀 UTF-8 文本，支持 `write/read` 授权文件；仅支持有向无环图（深度 ≤ 64） |
| 一致性验证 | `SystemAndSerializationTest`、`stdlib/tests/system_serialization.z` | 源码直跑与 `.zbc` 编译执行输出逐行一致；未知类反序列化被拒绝 |

---

## 15. 当前任务切片建议

结合现有任务列表：

| 任务 | 主目录 | AI 任务卡重点 |
|---|---|---|
| #21 类型与词法 | `lang.token`, `lang.lexer`, `lang.type` | 只扩前端值定义，不动后端 |
| #22 Parser | `lang.ast`, `lang.parser` | visitor 全部同步，先失败测试 |
| #23 语义与代码生成 | `lang.sema`, `compiler.codegen`, `bytecode` | 描述符统一，禁止重复 Opcode |
| #24 VM 与输出 | `runtime.vm`, `runtime.instr`, `runtime.natives` | long/double 双槽，OutputSink |
| #25 示例与验证 | `examples/v2`, `src/test` | golden + 双模式，不改旧期望 |
| 后续 SQL-A | `store.api`, `store.fs`, `store.catalog` | 先 Java API，无 SQL 解析 |
| 后续 SQL-B | `sql.lexer/parser/ast` | 只到 Command AST |
| 后续 SQL-C | `sql.validate/plan/execute/dml/tx` | 加事务与失败回滚 |
| 后续 SQL-D | `console`, `z.sql.Main` | REPL 与结果渲染 |
| 后续 SQL-E | `store.log/snapshot/migrate` | 重放、快照、迁移策略 |

---

## 16. 一句话给 AI

> 把每一次改动都当作“给一个目录写契约”：先读规格和接口，再写测试，再做最小实现，最后用 golden、双模式和 `./mvnw clean verify` 证明没有破坏旧世界。

### 14G. Lambda、函数式接口与泛型方法契约（N1–N2，已实现）

| 能力 | 实现落点 | 约定 |
|---|---|---|
| Lambda 与方法引用 | `TokenType.ARROW`、`Ast.Lambda`、`ZClosure`、`Parser.parseUnary`、`Sema.resolveLambda`、`Compiler`、`Interpreter`、`Vm`、`Zbc3.TAG_LIST` | 支持 `(T x) -> expr`、`x -> expr`、`() -> expr`、`(T x) -> { ... }` 与 `Class::method`；源代码直跑以 AST + 捕获环境执行，编译模式生成 `$$lambdaN` 合成方法并由 `CLOSURE` 指令绑定捕获值；`ZClosure` 继承 `ZObject` 共享 OID，`Vm` 对源码捕获闭包回派解释器；ZBC3 v9 通过 `TAG_LIST` 持久化捕获变量列表，使捕获型 Lambda 在编译模式也能往返 |
| 函数式接口与 Stream | `Sema.functionalMethod`、`stdlib/std/util/function/*`、`stdlib/std/util/Stream.z` | 单抽象方法的接口可作为 Lambda 目标（沿继承链传播类型实参替换并跳过 `default` 方法）；Java 8 全部 43 个接口含 `compose/andThen/and/or/negate` 等默认方法；`Stream.of/filter/map/forEach/reduce/collect` 由 Z 源码实现，双模式输出逐行一致 |
| 泛型方法与有界泛型 | `Parser.parseTypeParams`、`Ast.MethodDecl.typeParams/typeBounds`、`Generics.erase/substitute`、`Sema.inferMethodTypes`、`Zbc3.VERSION=9` | 支持 `<T>` 与 `<T extends Bound>` 类/方法级类型参数、`obj.<T>method(...)` 显式类型实参、调用点实参类型推断与上界校验；类型变量擦除为上界（无上界为 `Object`）；`.zbc` 与无源码符号表往返保留类型参数及上界 |
| 双模式测试 | `LambdaAndStreamTest`、`GenericMethodTest`、`stdlib/tests/{functional_stream,generic_methods}.z` | 覆盖捕获、块体、方法引用、类型推断、显式类型实参、上界拒绝与 ZBC3 v9 往返 |

### 14H. 并发包、ZIP、随机访问文件与时区契约（N3–N4，已实现）

| 能力 | 实现落点 | 约定 |
|---|---|---|
| 并发包 | `stdlib/std/concurrent/{AtomicLong,ReentrantLock,Semaphore,CountDownLatch,ConcurrentHashMap,ThreadLocal,Callable,Future,ExecutorService}.z`、`NativeRegistry.concurrent.threadId` | 以 `synchronized`/`Mutex`/`AtomicInt` 与协作等待实现；`ThreadLocal` 按宿主线程 id 隔离；`ExecutorService` 在当前调用线程执行 `Callable` 并封装为 `Future`（协作式，不新建宿主 OS 线程） |
| ZIP 压缩 | `CodecService.zip/unzip`、`NativeRegistry.codec.zip/unzip`、`stdlib/std/codec/Zip.z` | 单条目 ZIP（`data`），支持字节与 UTF-8 文本无损往返 |
| 随机访问文件 | `stdlib/std/io/RandomAccessFile.z` | 打开时按 fs-root 授权读取字节到内存缓冲，`seek/read/write` 按指针操作，`close` 回写；只读模式禁止写入 |
| 时区与 HTTPS | `stdlib/std/time/{ZoneId,ZonedDateTime}.z`、`NetService` | 固定小时偏移时区与同一 instant 的时区换算；`HttpClient` 底层 `HttpURLConnection` 支持 HTTPS/TLS（需 `--net` 授权） |
| 测试 | `ConcurrentAndExtrasTest`、`stdlib/tests/concurrent_extras.z` | 双模式逐行一致 |

### 14I. 受限反射、资源加载与工程化契约（O 阶段，已实现）

| 能力 | 实现落点 | 约定 |
|---|---|---|
| 受限反射元数据 | `NativeRegistry.reflect.classNames/methodNames/fieldNames`、`NativeRegistry.setReflectMetadata/mergeReflectMetadata`、`EngineKernel.installLocked`、`Vm.initReflection` | 仅暴露已加载源码类与 `.zbc` 类库的类名/方法名/字段名；源码解释器与字节码 VM 共享同一 `NativeRegistry`，`Vm` 使用 `mergeReflectMetadata` 补齐而非覆盖源码类元数据，`setReflectorIfAbsent` 不覆盖宿主已装配的反射回调 |
| 受限反射调用 | `NativeRegistry.Reflector`、`reflect.newInstance/invoke/invokeStatic`、`Interpreter.newObject/callMethod/callStatic` | `Object[]` 实参经 `Values.unbox` 自动拆箱；只能分配/调用已加载 Z 类与 `ZObject`，禁止反射任意宿主 Java 类；短名按源码 import/包解析；`Object` 返回值按 Z 装箱规则参与赋值 |
| 标准反射门面 | `stdlib/std/reflect/{Class,Method,Field}.z` | `Class.forName/getDeclaredMethods/getDeclaredFields/newInstance/invoke/invokeStatic`；找不到类抛 `std.lang.ClassNotFoundException` |
| 资源加载 | `stdlib/std/io/Resources.z`、`NativeRegistry.io.*`、`FsService` | 只读查询/读取授权 `fs-root` 内资源（`find/exists/size/readText/readBytes`），路径禁止 `../` 穿越 |
| 断言库 | `stdlib/std/test/Assert.z` | `assertTrue/assertFalse/assertEquals/assertNull/assertNotNull/assertThrows`，失败抛 `std.lang.AssertionError`，供 Z 源码级测试使用 |
| 分发包 | `z.compiler.ZbcPackMain` | `pack <libDir> <out.zpak>` / `unpack <archive.zpak> <outDir>` / `inspect <archive.zpak>`；ZIP 内容包含 `.zbc` 与 `zlib.json`，解包校验 `..` 与绝对路径 |
| 本地版本仓库 | `z.compiler.ZbcRepo` | `install <libDir> <repoDir>` 按 `<name>/<version>` 安装，`resolve <repoDir> <name> [versionPrefix]` 按 `zlib.json` 依赖做拓扑排序并检测循环依赖 |
| 内嵌标准库 | `ZbcBundleMain`、`ZbcLibrary.standard/loadBundle`、`ZEngine.withStandardLibrary`、`--stdlib` | Maven `process-classes` 自动将 212 个标准类打成 `/z/stdlib/stdlib.zbc` 进 `z.jar`；`java -jar z.jar --stdlib Main.z` 可直接运行，无需 `--lib` 目录或源码 |
| 测试 | `ReflectionAndToolingTest`、`EmbeddedStdlibTest`、`stdlib/tests/reflection_tools.z` | 覆盖源码类与库类反射、拆箱构造/调用、宿主类拒绝、资源根目录约束、`.zpak` 与仓库端到端往返、jar 内嵌标准库与 CLI 免 `--lib` 运行 |

**未实现边界**：动态代理、FFI（原生共享库直调）、运行期模块化热插拔与 Java 完整反射 API。
