# Web 演示台与 REST API

> 真实交互截图见 `demos/screenshots/`（cmd 一体命令窗口、运行态代码页、标准类库智能补全）。

> 启动方式：`./mvnw clean verify` 后执行 `java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.2-beta.jar`，浏览器打开 `http://localhost:8080`（自定义端口加 `--server.port=8081`）。

#### 4.1.1 启动 Web 演示界面

```bash
# 方式一：Spring Boot 可执行 jar（推荐）
java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.2-beta.jar
# 自定义端口
java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.2-beta.jar --server.port=8081

# 方式二：Maven 插件启动
./mvnw -pl zlang-web -am spring-boot:run
```

浏览器打开 `http://localhost:8080`（默认端口 8080），即可看到 HTML/JS 演示台（顶层入口含「内嵌」「导入 Jar」与原有开发者视图；「导入 Jar」页签一键演示 Java 8 及以下 jar 导入 → 正常业务 API 请求 → SQL 事务改类 → 再请求 → 回滚 → 新增类 → 不兼容 jar 报错，支持范围与限制见 [README TSL-J8 章节](README.md#tsl-j8java-8-及以下-jar-加载支持范围与限制)）；原有开发者视图说明如下：
- **Z + SQL 交互终端**：顶层入口下方分「命令交互」与「批量执行」两个子页签，均基于 `zedit.min.js` 块级编辑器（`html[data-theme="dark"]` 启用 zedit 深色主题）；示例全部迁移到终端上方（12 组 Z 语言 / 数据与热更新交互示例 + 批量脚本下拉）；标准类库（内嵌 `std.*`）与运行态上下文类、字段、方法、对象 OID 由 `/api/completions` 提供智能提示，Tab / Enter 采纳、↑ / ↓ 切换，按变量声明类型精确提示成员（如 `d.` 只提示 `LocalDate` 方法）；
- **命令交互**：cmd 风格**一体命令窗口**——命令输入、回车、结果按先后顺序在同一窗口滚动混排，底部 `>` 提示符后直接输入（**编辑行无边框**，与终端背景融为一体），↑ / ↓ 翻阅命令历史，Ctrl+Enter 或点「执行」亦可提交；文本输出由 zedit 的 `sw-markdown` 渲染，查询表格由 `sw-table` 渲染（自带复制 CSV / 导出，暗色令牌与窗口统一）；右侧「全局环境」实时显示当前会话的 REPL 变量（名称、类型、值）与运行态类（字段/方法/实例来自 `/api/status` 的 `variables` 与 `sqlEngine.classes`）；支持 `@LAST` 自动替换最近 `INSERT ... RETURN OID` 的 OID；
- **批量执行**：编辑完整 Z 源码或 SQL 脚本，按顶层分号拆分（保留 `$$...$$` 源码块），Ctrl+Enter 或点「执行」逐条提交，状态显示在右侧、查询类结果以表格显示；原「源码运行」与「一键示例」的能力已全部并入本页；
- **运行态**：实时工作台，每 1 秒自动刷新，按功能分区而非堆叠：
  - **左侧默认显示工作目录源码树**：采用 zedit 的 `<sw-tree>` 组件（矢量图标、计数徽章、折叠展开、无描边融合式样式），项目根下全部 `.z`（排除 `target`/`build`/隐藏目录），文件与目录节点只显示类名/目录名、完整路径悬浮显示；单击文件/目录即在代码页显示内容并设为当前加载目标；原左侧整块类列表已移走；
  - **顶部运行控制**：与工具按钮同层级，下拉配置**主类**（工作目录即主项目空间，`GET /api/workspace/run-targets` 列出全部 `.z`），**只显示类名**，完整相对路径、入口与 main 信息在悬浮提示中；默认选中多类实时对象演示 `demos/live-graph/main.z`（主类 `Sensor`，加载 `Sensor / Reading / Dashboard` 三个类）；「▶ 运行」走 `POST /api/workspace/run`，合并入口 + 同目录非 main 依赖，**启动独立 JVM 进程**执行一次真实 main；会话只负责 Z + SQL 交互，不承载程序运行态。按「程序会不会结束」自然分成三种模式，不额外造常驻循环：① main 与所有线程结束 → JVM 自然退出、释放内存，没有进程 ID，属于一次性运行；② main 启动常驻服务（Web 服务、无限循环、长时等待）→ 进程不结束，返回进程 ID，出现「■ 停止服务」按钮（`POST /api/workspace/stop`）和交互命令输入框（`POST /api/workspace/send`），可向同一进程实时发送 Z/SQL 命令并看到输出；③ 点「▶ 纯交互」（`POST /api/workspace/interactive`）启动无主类的纯交互式进程，全局变量跨命令保留，点「■ 关闭交互」或关闭页面即退出。没有 main() 时不启动进程，直接结束，不补 main、不做方法级运行；
  - **中栏五个顶层页签**：`代码`（第一位，默认激活） / `类` / `Z + SQL 交互终端` / `关系图` / `命令手册`；`类` 下恰好四个子页 `数据` / `字段` / `方法` / `引用`；`Z + SQL 交互终端` 提供 Z 与 SQL 一体逐条 REPL 交互与批量脚本执行、无子页；`命令手册` 为两栏工作台（左侧 Z + SQL 交互终端、右 SQL 命令手册）；
  - **代码页**：目录树常驻左侧（`<sw-tree>`，默认显示，不随顶层页签切换），本页右侧为 zedit 编辑区（无边框、Z 语言语法高亮、Tab 采纳标准类库与上下文补全），进入运行态默认载入第一个 `.z` 文件而非拼接全部源码；在左侧树点选即自动切到代码页显示内容并设为「当前文件或目录修改指向」，当前类与 DDL 入口实时跟随；**含 `main()` 的源码在编辑器内 main 声明行上方显示 CodeLens 风格「▶ 运行」按钮**（编辑区头也同步显示「main() 入口 / ▶ 运行」），点击走 `POST /api/workspace/run-source`，以编辑器当前内容为入口并叠加同目录类依赖，改完即跑、输出进底部「运行日志」；「仅加载类」**只按完整类定义加载**（`CREATE OR REPLACE CLASS ... FROM SOURCE`），不补 main、不执行入口、不调用顶层函数；DDL 不占独立面板，点按钮在弹窗查看/复制/修改；**中栏不再保留任何结果块**；
  - **类 DDL 弹窗**：按 `类 / 字段 / 方法` 三个区块独立切换，各自显示自己的内容与 DDL——类区显示类 DDL 与渲染源码，字段区点字段看字段详情与 `ADD/MODIFY/DROP FIELD` DDL，方法区点方法看方法源码与 `ADD/DROP METHOD` DDL；点 DDL 行填入 SQL 编辑器，底部「复制 DDL → SQL 执行」填当前类 DDL；字段/方法的增删改在各自区块内操作；
  - **Z + SQL 交互终端示例**：顶层「Z + SQL 交互终端」页上方是逐条 Z/SQL REPL（示例分类下拉「全部示例 / Z 语言 / 数据与热更新」、12 组一键示例按钮、回显输出、输入框与执行，另提供 `help` / 清屏按钮），回显只留在终端内、不覆写右侧结果；下方「批量 SQL 脚本」区自带脚本下拉（含「删除实例 · DELETE」`DELETE FROM ... WHERE OID = @n`、「实例不存在」与「语法错误」示例）与 `▶ 执行`，结果在右侧「结果（批量 SQL 脚本）」与查询结果表显示；每条 Z 声明、赋值与语句成功执行后回显 `[OK]`，表达式与裸变量回显求值结果，SQL 以状态行或表格回显，失败语句以红色 `[ERR]` 连同错误详情显示并记入底部 SQL 日志；
  - **关系图页**：从无入边的入口类开始按引用层次展开并带方向箭头；显示全部类、全部堆对象与类型/实例/对象引用边（不做快照截断）；入口类高亮，悬浮节点查看字段、方法、实例数、DDL 或对象字段值与引用；**单个类节点可独立拖拽**，相连边实时重连且位置在重绘后保留；按住画布空白处拖动可平移，滚轮或按钮以指针为中心缩放（比例标签、放大/缩小/复位），点「全屏」占满视口，`Esc` 退出，离开运行态也会自动退出；点「重新渲染」重新拉取并整图重画且保留当前视图比例与平移，状态轮询时也会自动刷新；
  - **命令手册页**：关系图之后的同级页签，为**两栏工作台**——左侧是**持久化 Z + SQL 一体交互终端**（与顶层「Z + SQL 交互终端」页、运行态「Z + SQL 交互终端」页共用 `js/repl-console.js` 的 `App.Repl` 与同一 `sessionId`，变量与对象跨面板互通）（一次提交一条命令，`help` / `help examples` / `help <命令名>` 给帮助；可直接输入 `int x = 1;`、`x + 2;`、`Counter c = new Counter(x);`、`@1.inc();` 等 Z 语句与 SQL 混用，走 `POST /api/shell` 共享同一对象表，变量与函数跨提交保留、历史语句不重放），输入框上方提供示例分类下拉与 12 组一键示例（按「Z 语言 / 数据与热更新」筛选），点击即逐条串行运行，输入时自动提示关键字、运行态类、字段、对象数据 OID 与类方法，Tab/↑/↓ 采纳提示，Enter 执行、Ctrl+Enter 直接执行，查询结果以表格回显，Z 输出与裸表达式求值结果以文本行回显；右侧仍按 `DDL / DML / CALL·RUN / DESCRIBE·SHOW / 事务与持久化` 分类列出**全部 24 条已实现命令**，每条给出语法、说明、注意事项与一段完整可运行示例，可「复制语法」「复制示例」「填入 SQL 执行」「填入控制台」，也可一键复制全部示例；两栏中间的分隔条可拖动改变宽度（保存本地偏好）；窄屏自动改为上下堆叠并允许工作台滚动，控制台保持最小高度，示例按钮、输出区与输入框始终可见可点；只展示解析器真实支持的语法，设计稿中未实现的 `ORDER BY` / `LIMIT` / `CASCADE` / `USING` / `CALL Class.method(...)` 明确标注为未实现；
  - **底部日志窗口**：保留 `运行日志（含执行记录）/ SQL执行 / 查询结果 / 类列表` 四个页签；最右侧「类列表」承载完整类树（字段 / 方法 / 实例 / 引用），单击类名选中并在中栏显示，双击打开编辑弹窗；`SQL执行` 统一收录每条 SQL 的状态、返回行摘要以及代码页目录加载/建类摘要；`查询结果` 把 SELECT / SHOW / DESCRIBE / CALL 等带返回行的语句单独渲染成表格（列名、全部行，可复制），SQL 执行后自动切到对应页；顶部 SQL 数据面板的查询也以表格单独显示（有查询行时自动激活表格容器，无结果时收起并保留提示）；拖动顶部分隔条可上下调整高度，点「停靠：下方/右方」可切换到底部或右侧；
- **一次运行，一次执行**：Web 不再持有后台运行循环或定时刷新执行；点顶部「▶ 运行」或编辑器内 main() 上方「▶ 运行」都在**独立 JVM 进程**中运行一次真实 main，真实 stdout 与退出码写入运行日志，正常退出后进程句柄与内存全部释放；只有常驻服务进程才登记在 `status.processes` 并可随时停止；会话（sessionId）只表示 Z + SQL 交互环境，不代表程序处于运行态；
- **类弹窗编辑**：在底部「类列表」双击类名或在「代码」页点「当前类 DDL / 修改」打开弹窗，三个独立区块分别处理类 DDL、字段与方法，可查看/复制 DDL、编辑/应用 DDL、新增/删除字段、改字段类型、新增/删除方法；
- **滚动条**：全站统一细窄圆角滚动条，hover 高亮；
- **会话隔离**：每个浏览器会话有独立 `.zrun` 临时目录，可点「新会话」重置。

REST API（前端全部走这些接口真执行）：

```text
GET  /api/health              健康检查
POST /api/session             新建隔离会话 → sessionId
POST /api/source/run          {sessionId, source}        运行源码
POST /api/source/directory    {sessionId, dir}           加载白名单示例目录并运行 main
GET  /api/directories         白名单示例目录清单（源码运行/一键示例使用；顶部运行控件已改用工作目录）
GET  /api/workspace/run-targets  工作目录全部 .z 运行主类候选（label 类名/path 全路径/hasMain/entry/mainClass/runnable/className）
GET  /api/source/tree         白名单源码目录 + 文件清单（含文件内容）
GET  /api/workspace/tree      工作目录树：项目根下所有目录与 .z 文件（含内容，排除构建/隐藏目录）
POST /api/workspace/file      {path}                   读取工作目录单个 .z 文件内容（越界会被拒绝）
POST /api/workspace/run       {sessionId, path}        运行项目/主类：独立 JVM 进程执行真实 .z 入口与依赖，线程结束自然退出；常驻服务保留进程句柄
POST /api/workspace/run-source {sessionId, path, source} 运行编辑器当前源码：以编辑器内容为入口，叠加同目录类依赖，同样走独立进程
POST /api/workspace/interactive {sessionId}            启动纯交互式进程（无主类，全局变量跨命令保留）
POST /api/workspace/send      {id, command}            向存活进程发送交互式 Z/SQL 命令
POST /api/workspace/stop      {id}                     停止常驻服务/纯交互进程（一次性运行结束后进程已不存在）
POST /api/source/create-class {sessionId, scope?, dir, file?}  选中目录或单文件仅按完整类加载（不运行入口/函数）；scope=workspace 时 dir 走工作目录安全路径
POST /api/invoke              {sessionId, source, function, args}  调用顶层函数
POST /api/sql                 {sessionId, sql}           执行 SQL 数据面板
POST /api/shell               {sessionId, input}         统一交互 shell：混输 Z 语句与 SQL 命令
POST /api/completions         {sessionId, prefix, line}  智能补全：标准类库 + 运行态上下文类/字段/方法/OID + 关键字
GET  /api/examples            内置示例列表
POST /api/demo                {sessionId, id}            一键运行完整示例
GET  /api/status?sessionId=   运行态快照（类详情/引用/运行日志/SQL执行日志/REPL 变量 variables/常驻服务进程 processes，供前端轮询）
GET  /api/graph?sessionId=    完整堆关系图（类 + 全部对象 + 类型/实例/对象引用边，不截断）
```

### Web 统一 REPL 能力与边界

`POST /api/shell`（`{sessionId, input}`）与命令行 `--shell` 共用 `z.shell.ZShell` 与 `ZEngine.ReplSession`，同一个 `sessionId` 内会话持续存活：

| 能力 | 说明 |
|---|---|
| 自动分流 | 首标识符为 16 种 SQL 动词之一走 `SqlEngine.sql()` 并返回 `results` 结果集；其余走 Z REPL 并返回 `output` 行；`EXIT` 结束会话 |
| 真增量求值 | `Sema.Session` 全局符号表 + `Interpreter.globalEnv` 跨提交保留；`int x = 10;` 后可直接 `x`、`x;`、`x + 1;`、`x = x + 5;`；顶层函数与类声明后可持续调用；每次只执行当前输入，不重放历史，对象与副作用不重复 |
| 表达式回显 | 裸变量、字段访问、算术表达式与 `@1.inc()` 等直接求值并回显；`print(...)` 只输出一次；类型错误或运行异常只回滚当前片段 |
| SQL 对象互操作 | SQL Catalog 类在 Z 侧直接 `new`，`ALTER CLASS` 后自动同步类定义且不丢失变量；SQL 已插入的对象可在 Z 中用 `@<OID>` 直接读写字段或调用方法（配合 `ALTER CLASS ... ADD METHOD` 补方法），改动即时反映到 `SELECT` 与关系图 |
| 会话隔离与并发 | 每个 `sessionId` 持有独立 `ZHost` / `.zrun` 目录与 REPL 会话；单会话内 Z 与 SQL 串行交替、共享 `ObjectStore`；点「新会话」重置变量与对象 |

示例（`sessionId` 相同，逐条提交）：

```text
int x = 10;                 → Z 输出：[]
x;                          → Z 输出：["10"]
CREATE CLASS Counter (value int DEFAULT 0);   → SQL results
INSERT INTO Counter (value) VALUES (10) RETURN OID;  → SQL results：@1
@1.value;                   → Z 输出：["10"]
SELECT OID, value FROM Counter;  → SQL results：@1 | 10
```

### Z + SQL 交互终端示例（分组可选）

三个 Z + SQL 交互终端（顶层「Z + SQL 交互终端」页、运行态中栏「Z + SQL 交互终端」页、「命令手册」页左侧控制台）上方的分类下拉与示例按钮共用 `js/repl-console.js` 中 `App.Repl.groups` 与 `App.Repl.scenarios`，可按「全部示例 / Z 语言 / 数据与热更新」筛选；每步都是一条真实的 Z 语句或 SQL 命令，通过 `POST /api/shell` 逐条串行执行，任一步失败即中止；三个面板共享同一个 `sessionId`，在任一面板定义的变量与对象在其他面板立即可见。

**Z 语言分组（纯 Z，零 SQL）**

| 按钮 | 覆盖能力 | 主要步骤 |
|---|---|---|
| Z 变量与表达式 | 变量跨输入保留、裸变量/表达式回显、不重放历史 | `int x = 10;` → `x` → `x = x + 5;` → `x;` → `x * 2;` |
| 类与继承多态 | 父类构造器链、子类重写与动态分派 | `public class ZAnimal ...` → `public class ZDog extends ZAnimal ...` → `ZAnimal pet = new ZDog("Rex");` → `pet.speak();` |
| 泛型与集合 | 自定义泛型类与标准库 `ArrayList` | `public class ZBox<T> ...` → `ZBox<String> box = ...` → `box.get();` → `list.add(...)` → `list.size();` |
| Lambda 函数式 | `std.util.function.Function` 与 Lambda 实现 | `Function<String, Integer> f = (String s) -> s.length();` → `f.apply("hello");` |
| 异常与 finally | 抛出、捕获与 `finally` 块 | `public static void risky(int n) ...` → `risky(4);` → `try { risky(-1); } catch ... finally ...` |
| 锁与原子计数 | `synchronized` 保护 `AtomicInt`、`Mutex` 可重入锁 | `synchronized (hits) { ... }` → `hits.get();` → `m.lock();` → `m.tryLock();` |
| 标准库日期与 HashMap | `LocalDate` 日期运算与 `HashMap` 存取 | `LocalDate.of(2026, 12, 24)` → `plusDays(7)` → `map.put("a", 1);` → `map.get("a");` |

**数据与热更新分组（Z + SQL）**

| 按钮 | 覆盖能力 | 主要步骤 |
|---|---|---|
| SQL 建类 ↔ Z 对象 | SQL Catalog 类在 Z 中 `new`，SQL 立即查到 | `CREATE OR REPLACE CLASS ScCounter ...` → `ScCounter c = new ScCounter(x);` → `SELECT` |
| 运行中加方法 | `ALTER CLASS ADD METHOD` 热更新后 Z 侧调用 | `ALTER CLASS ScCounter ADD METHOD inc AS $$...$$;` → `c.inc();` → `SELECT` |
| @OID 操作 SQL 对象 | `@LAST` 自动替换为 `INSERT ... RETURN OID` 返回的真实 OID | `INSERT ... RETURN OID;` → `@LAST.inc();` → `@LAST.value;` → `SELECT` |
| 事务与回滚 | `BEGIN` / `ROLLBACK` 后查询确认事务内插入未落库 | `BEGIN;` → `INSERT ... (99);` → `ROLLBACK;` → `SELECT` |
| 源码建类 + CALL | `CREATE OR REPLACE CLASS ... FROM SOURCE` + `CALL @LAST.step()` | `FROM SOURCE $$...$$;` → `INSERT ... RETURN OID;` → `CALL @LAST.step();` |

`@LAST` 是前端占位符：执行时由 `extractOid()` 从最近一条 `INSERT ... RETURN OID` 的结果中提取真实 OID 并替换，因此会话中已有对象时也不会写死 `@1`。`ZDemoServiceScenarioTest` 用同样的替换规则逐条回放全部 12 组示例，保证示例与内核能力不脱节。
