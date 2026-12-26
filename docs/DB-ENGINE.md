# Z 语言数据库引擎：已实现架构与完整执行流程

> 基于 `v0.9.0-beta` 源码逐层核对，描述**当前已经实现**的 `z.db` 数据引擎：类目录、对象堆、SQL 全链路、严格语义事务、并发隔离、元数据、持久化与重启恢复。所有结论标注实现位置，示例输出均由 `z.jar` 真实执行采集。
>
> 本文聚焦「数据库完整流程与原理」；类/对象存储结构、改类影响与多版本引用的图解见 [Z-STORAGE-ARCHITECTURE.md](Z-STORAGE-ARCHITECTURE.md)；目标重构架构见 [ARCHITECTURE.md](ARCHITECTURE.md)。

---

## 0. 一句话总览

**Z 把类定义（`ClassDef`）、方法体源码与对象实例（`ZObject`）放进同一个 SQL 数据平面：输入经 `SqlStatements → SqlLexer → SqlParser → SqlEngine` 执行，变更先作用于 `BEGIN` 深拷贝的事务副本，经同一套 `Parser + Sema` 全量静态校验后，以「WAL + 全量快照」落盘；进程重启从快照与命令日志重放恢复。**

```text
SQL 文本
  → SqlStatements.split（顶层分号 / 注释 / 字符串 / $$ 美元块）
  → SqlLexer.scan → SqlParser.parseOne → SqlAst.Command + normalized
  → SqlEngine.sql()（synchronized）→ exec → dispatch（activeCatalog / activeStore）
  → 变更记入 WAL（事务内先暂存）→ COMMIT 全量校验 → 写 WAL → 原子安装 → dir.persist()
  → SqlResult（OK / ERROR + rows + message）
```

---

## 1. 分层架构与模块边界

### 1.1 四层职责

| 层 | 包 | 职责 | 核心文件 |
|---|---|---|---|
| SQL 前端 | `z.db.data.sql` | 语句切分、词法、语法、AST、规范化命令文本、CLI 薄入口 | `SqlStatements.java`、`SqlLexer.java`、`SqlParser.java`、`SqlAst.java`、`ZsqlMain.java` |
| 执行引擎 | `z.db.data.engine` | 命令调度、DDL/DML/CALL/RUN、探针校验、全量校验、事务、WAL 触发、`SqlResult` | `SqlEngine.java`、`SchemaSource.java`、`SqlResult.java`、`Repl.java` |
| 存储层 | `z.db.data.store` | 内存目录与对象表、`Catalog`/`ClassDef`/`ObjectStore`、JSON 编解码、值编码、`.zrun` 编排、WAL、快照 | `Catalog.java`、`ClassDef.java`、`ObjectStore.java`、`Values.java`、`Json.java`、`RuntimeDirectory.java`、`CommandLog.java`、`Snapshot.java` |
| 运行时 | `z.runtime` / `z.lang` | `ZObject`、`ZString`、`Interpreter`、`Values` 的数值转换、`Parser` 与 `Sema` 静态类型检查 | `ZObject.java`、`Interpreter.java`、`Parser.java`、`Sema.java` |

### 1.2 入口与调用链

| 使用方式 | 入口 | 链路 |
|---|---|---|
| SQL 控制台 / 批处理 | `z.Launcher --sql` → `z.sql.Main`（薄适配）→ `z.db.data.sql.ZsqlMain` | `Repl.run()` / `runFile()` / 单条命令 → `SqlEngine.sql()` → `SqlResult.render()` |
| 交互终端 / Web | `z.host.ZHost.sql(command)`（`ZHost.java:418`） | `synchronized (lock)` → `ensureSqlEngine()` → `SqlStatements.split` → 逐条 `engine.sql()` |
| 源码直跑共享数据 | `ZHost` 构造 `ZEngine` 时注入 `() -> ensureSqlEngine().store()`（`ZHost.java:166,191,335,369`） | 源码 `new` 的对象与 SQL `INSERT` 共用同一 `ObjectStore` 与 OID 序列 |
| 嵌入式 Java 宿主 | `SqlEngine.open(Path)` / `ZHost` | 直接调用 `sql()` 与读取 `runtimeSnapshot()` |

`ZsqlMain` 支持 `--dir <目录>`（默认 `.zrun`）、`--file <脚本>`、`--fresh`（清空运行目录）、行内 SQL；无参数时进入 `Repl` 交互模式，多行命令以分号结束累积（`Repl.java:16-35`）。

### 1.3 依赖边界（项目硬规则）

```text
db.data.sql    不得依赖 compiler / db.engine / host / web
db.data.store  不得依赖 db.data.sql / db.engine / host / web
db.data.engine 可依赖 lang / runtime / db.data.*（数据面板编排层）
host           只做宿主编排，不写语言 / SQL / 存储规则
```

实际代码遵守该边界：`SqlParser` 只产出 `SqlAst.Command`，不触碰 `SqlEngine`；`store` 只处理结构与编解码，不解析 SQL；`engine` 调用 `z.lang.Parser/Sema` 完成所有静态校验，不存在「SQL 一套类型规则、源码另一套规则」的漂移。

---

## 2. 内存真相源：类目录与对象堆

### 2.1 `Catalog` → `ClassDef`

`Catalog`（`Catalog.java:10`）只有 `Map<String, ClassDef> classes`，**按类名单值、没有版本维度**。`ClassDef`（`ClassDef.java`）是结构化事实源：

| 字段 | 含义 |
|---|---|
| `name` | 类名 |
| `version` | 类版本：新建 `1`；`CREATE OR REPLACE` / `ALTER` 每次 `+1` |
| `source` | 类级 Z 源码（`FROM SOURCE` 原始源码；SQL 建类时可为 `null`） |
| `fields` | `List<FieldDef>`：`name`、`ZType type`、`defaultValue`、`slot`（字段槽位） |
| `methods` | `List<MethodDef>`：`name`、`descriptor`（如 `()int`）、`source`（**方法体 Z 源码**） |

`Catalog.copy()`（`Catalog.java:40`）深拷贝全部 `ClassDef`、字段与方法，供 `BEGIN` 使用。

### 2.2 `ObjectStore` → `ZObject`

`ObjectStore`（`ObjectStore.java:16`）实现 `z.runtime.ObjectTable`，是**全引擎唯一 OID 分配器**：

- `ConcurrentSkipListMap<Long, ZObject> objects`：按 OID 有序索引；
- `ConcurrentHashMap<String, ZString> interned`：字符串驻留池，同时是 GC 常驻根；
- `AtomicLong nextOid`：单调递增，从 1 开始；`fromJson` 恢复时设为 `maxOid + 1`，不复用 OID。

`ZObject`（`ZObject.java:16`）：

| 字段 | 含义 |
|---|---|
| `final long oid` | 全局唯一身份，SQL 显示为 `@1`、`@2` |
| `final String className` | 所属类名（**不携带类版本**） |
| `final List<String> interfaces` | 实现的接口与父类传递闭包，支撑多态 / catch / 类型检查 |
| `Map<String, Object> fields` | 字段名 → Java 值（八类型精确宽度包装，或另一个 `ZObject` 引用） |
| `marked` / `monitor` | GC 标记位 / `synchronized` 可重入监视器 |

### 2.3 事务副本与双引擎共享

- `SqlEngine` 同时维护 `catalog / store`（已提交态）与 `txCatalog / txStore`（事务态），由 `activeCatalog()` / `activeStore()` 决定当前读写哪一份（`SqlEngine.java:35-41,81-82`）。
- `ZHost` 注入对象表供应器给源码解释器，`SqlEngine.interpreter(program)` 又把 `this::activeStore` 传给 `Interpreter`（`SqlEngine.java:651`），因此源码与 SQL 共享同一堆。
- SQL 建的 `class` 通过 `ZHost.catalogSourcePrefix()` 渲染成 Z 源码拼在用户程序前；`ZHost.publishSourceObjects()` 将源类经 `CREATE OR REPLACE CLASS ... FROM SOURCE` 注册进 `Catalog`（`ZHost.java:243-290,379-388`）。

---

## 3. 磁盘格式：`.zrun` 运行目录

一个 `.zrun` 目录就是一轮运行世界（`RuntimeDirectory.java`），格式版本由 `meta.properties` 的 `format=zrun/2` 标识。

| 文件 | 格式 | 内容 | 写入时机 |
|---|---|---|---|
| `catalog/<类名>.zclass` | JSON | 单个 `ClassDef` 的 `name / version / source / fields / methods` | `persist()`（COMMIT 或 CHECKPOINT） |
| `data/objects.zdata` | JSON | `{"objects":[{oid,className,value?,fields}]}` | 同上 |
| `commands.log` | JSONL | `{"seq","schemaVersion","normalized","ts"}` 成功变更命令的规范化文本 | 非事务即时写；事务内暂存、COMMIT 批量写 |
| `snapshot.zsnap` | JSON | `{"logSeq","catalog","objects"}` 全量快照 | 显式 `CHECKPOINT` |
| `meta.properties` | Properties | `format=zrun/2`、`lastSeq`、`createdAt` | `persist()` |

**值编码（`Values.java:13-71`）**：八种基础类型用带标签对象保留精确宽度，例如 `{"$t":"int","v":10}`、`{"$t":"byte","v":1}`、`{"$t":"char","v":"a"}`；对象引用编码为 `{"$ref":7}`；`ZString` 以 `className="String"` + `value` 落盘。

**两阶段反序列化（`ObjectStore.fromJson`, `ObjectStore.java:112-145`）**：① 先按 `oid` 建所有对象壳（含 `ZString`）；② 再按 `Catalog` 字段类型填字段，`Values.vdecode(value, store::get)` 将 `$ref` 解析为真实对象引用；缺失的非引用字段回落为字段默认值；最后 `nextOid = maxOid + 1`。

**落盘方法**：`persist()` 逐个写 `catalog/*.zclass` 与 `data/objects.zdata` 并更新 `meta`；`checkpoint()` 先写 `snapshot.zsnap` 再 `persist()`（`RuntimeDirectory.java:79-96`）。

---

## 4. SQL 全链路：从文本到结果

### 4.1 语句切分 `SqlStatements.split`

不能简单按 `split(";")` 切分——Z 源码方法体里的分号、字符串/字符字面量里的分号、`--` / `/* */` 注释里的分号、`$$...$$` 美元块里的分号都不是语句边界。`SqlStatements`（`SqlStatements.java`）逐字符扫描，识别注释、引号、美元块，只在顶层 `;` 切分；`isComplete()` 供 REPL 判断多行命令是否结束。

`$$...$$` 美元块把 Z 源码原样嵌入 SQL，内部引号、换行、分号无需转义，是 `ALTER CLASS ... ADD/DROP/REPLACE METHOD AS $$...$$` 与 `RUN SOURCE $$...$$` 的基础。

### 4.2 词法、语法与规范化

`SqlParser.parseOne(command)`（`SqlParser.java:20`）：
1. `new SqlLexer(sql).scan()` 生成 token 流；
2. `parseCommand()` 按首关键字分派到 `CREATE / ALTER / DROP / DESCRIBE / SHOW / INSERT / SELECT / UPDATE / DELETE / CALL / RUN / BEGIN / COMMIT / ROLLBACK / CHECKPOINT / EXIT`；
3. `command.normalized = sql.trim().replaceAll("\\s+", " ")`，作为 WAL 重放的唯一命令文本。

### 4.3 调度与执行

`SqlEngine.sql(command)`（`SqlEngine.java:85`）是唯一公开执行入口，捕获 `RuntimeException` 转成 `SqlResult.error()`。内部 `exec(command, writeLog)`：

```text
exec(command, writeLog)
  ├─ 控制命令：BEGIN / COMMIT / ROLLBACK / CHECKPOINT / EXIT 直接处理
  └─ try { dispatch(cmd, activeCatalog(), activeStore(), normalized) }
       catch (RuntimeException e) { if (inTransaction) discardTransaction(); throw e; }
  └─ if (writeLog && isMutating(cmd))
       ├─ inTransaction → txCommands.add(normalized)
       └─ 否则         → appendLog(normalized)（写 WAL + dir.persist()）
```

`isMutating`（`SqlEngine.java:125-130`）明确列出 7 类变更：`CreateClass / DropClass / AlterClass / Insert / Update / Delete / Call`。`CALL` 因会改对象字段也算变更；`SELECT / DESCRIBE / SHOW` 不写 WAL；`RUN SOURCE / RUN CLASS` 是执行入口，不进 WAL。

`dispatch()`（`SqlEngine.java:140`）把命令路由到对应处理方法，读写的是 `activeCatalog()` / `activeStore()`，即事务开启时自动落到事务副本。

### 4.4 结果对象

`SqlResult`（`SqlResult.java`）包含 `Status.OK/ERROR`、`command`、`rows`、`message`、`error`；`render()` 输出消息与 `列名 | 值` 表格（`ERROR: ...` 表示失败）。Web 与 REPL 使用同一个结构化结果。

---

## 5. 严格语义事务

### 5.1 生命周期

| 阶段 | 实现 | 行为 |
|---|---|---|
| `BEGIN` | `SqlEngine.java:676` | 若已开启事务抛「事务已开启」；否则 `txCatalog = catalog.copy(); txStore = store.copy(); txCommands.clear(); inTransaction = true` |
| 事务内 | `exec` / `dispatch` | 所有读写落在深拷贝副本；每条变更命令的 `normalized` 暂存 `txCommands`；任一命令抛错立即 `discardTransaction()` 丢弃整事务 |
| `COMMIT` | `SqlEngine.java:685` | 全量 `validateAll(txCatalog, null)` → 逐条 `appendLog()` 写 WAL → `catalog = txCatalog; store = txStore` 原子换引用 → `dir.persist()` |
| `ROLLBACK` | `SqlEngine.java:711` | `discardTransaction()`，不写 WAL，类、方法体、对象字段、version 一并回到 `BEGIN` 之前 |
| `CHECKPOINT` | `SqlEngine.java:724` | 事务中禁止；写 `snapshot.zsnap` 并 `persist()` |

### 5.2 双重校验链

**① 方法级探针校验**（`ADD / REPLACE METHOD`）：构造「探针类」——当前类的全部字段 + 全部已有方法（REPLACE 时排除同名方法）+ 候选方法，拼成 `public class C {...}`，经 `Parser.parse` + `SemaCheck.check` 校验，再 `buildFromSource` 抽取 descriptor；`REPLACE` 还要求新 descriptor 与原方法完全一致（`SqlEngine.java:278-345`）。

**② 全 Catalog 全量校验**（`validateAll`，`SqlEngine.java:739`）：把当前所有 `ClassDef` 用 `SchemaSource.renderProgram(defs)` 渲染成一份完整 Z 源码（含全参构造器与空 `main`），调用 `Parser.parse` + `Sema.check`。任何字段/方法引用不兼容都会抛异常并回滚整个事务或命令。`CREATE OR REPLACE` 传 `toReplace` 参数，避免同名新旧定义同时渲染报重复定义。

`SchemaSource.coerce()`（`SchemaSource.java:129`）对所有字面量与迁移字段做 checked 转换，溢出或类型不符直接失败，不会产生截断后的脏值。

### 5.3 失败语义

- 失败命令不写 WAL（`exec` 只在 `dispatch` 成功后追加日志）。
- 事务内失败会丢弃整个事务副本；`COMMIT` 时 WAL 写失败则不安装新状态，事务保持打开以便重试或回滚。
- `SHOW COMMANDS` 里的记录与最终状态严格一致。

---

## 6. 并发、隔离级别与一致性边界

### 6.1 两层互斥

| 层 | 机制 | 位置 |
|---|---|---|
| 宿主编排 | `synchronized (lock)`，覆盖 `sql()`、源码 `runMain()`、快照读取，串行化「Z 源码执行 + SQL 命令」 | `ZHost.java:64,210,418` |
| SQL 引擎 | `public synchronized SqlResult sql(...)`；`CommandLog.append / readAll / lastSeq` 也 `synchronized` | `SqlEngine.java:85`、`CommandLog.java:27,41,46` |

### 6.2 多事务与隔离级别

`SqlEngine` 只有一个 `inTransaction` 布尔量与一组 `txCatalog / txStore`：**同一实例同一时刻只允许一个活动事务**，第二个 `BEGIN` 直接报错 `ERROR: 事务已开启`（实测：`BEGIN; ALTER ...; BEGIN; COMMIT;` → 第二条 BEGIN 报错，第一条事务正常提交）。

因此没有 READ UNCOMMITTED / READ COMMITTED / REPEATABLE READ 的分级配置，也**未实现 MVCC、行级锁或版本化快照读**；实际表现等价于最严格的**串行化（Serializable）**：无脏读、不可重复读、幻读，写冲突在 `BEGIN` 阶段即被拒绝。改类时类目录与对象堆在同一事务副本上修改，提交时整体切换，不会出现「改到一半被读到」。

### 6.3 跨进程风险

`RuntimeDirectory` 没有文件锁，`persist()` 直接覆盖写 `catalog/*.zclass`、`data/objects.zdata`、`meta.properties`（无临时文件 + rename）。**两个进程/实例同时打开同一 `.zrun` 目录会丢失更新甚至写坏快照**。正确用法是一个 `.zrun` 目录只由一个 `SqlEngine` 进程持有；Web 端每个 `sessionId` 一个独立 `ZHost`。

---

## 7. 命令全集与行为对照

### 7.1 DDL（改类，`version +1`，写 WAL）

| 命令 | 改哪里 | 对已有对象/引用的影响 |
|---|---|---|
| `CREATE CLASS C (...)` | `Catalog.put(ClassDef(version=1))` | 新类对 Z 源码可见；无对象 |
| `CREATE OR REPLACE CLASS C FROM SOURCE $$...$$` | `Parser` 解析 Z 源码 → `buildFromSource` → `version+1` → `cat.put` | 整类替换（不做字段迁移）；`validateAll` 带 `toReplace` 避免重复定义 |
| `ALTER CLASS C ADD FIELD f T DEFAULT v` | `next.fields.add(slot=size)`；`version+1` | 该类所有已有对象写入 `f = dv` |
| `ALTER CLASS C DROP FIELD f` | `next.fields.remove` + `reindexSlots()`；`version+1` | 该类所有对象删除该字段 |
| `ALTER CLASS C MODIFY FIELD f FROM T1 TO T2` | 替换 `FieldDef` 类型与默认值；`version+1` | 该类所有对象 `SchemaSource.coerce` checked 转换，溢出则失败 |
| `ALTER CLASS C ADD METHOD m AS $$...$$` | 探针校验 → `next.methods.add`；`version+1` | 老对象立刻可调用新方法；重名同签名拒绝 |
| `ALTER CLASS C DROP METHOD m` | 按方法名移除；`version+1` | 引用方经 `validateAll` 校验，不兼容则失败 |
| `ALTER CLASS C REPLACE METHOD m AS $$...$$` | 探针校验 → descriptor 一致 → `next.methods.set`；`version+1` | 方法体改变、签名不变；老对象下次 `CALL/RUN` 执行新体 |
| `DROP CLASS C` | `cat.remove(C)` | 先扫描对象引用：若有其他对象引用 `C` 则拒绝删除；否则删该类全部对象 |

### 7.2 DML 与查询

| 命令 | 改哪里 | 写 WAL |
|---|---|---|
| `INSERT INTO C (...) VALUES (...) [RETURN OID]` | `ObjectStore.allocateOid()` + `new ZObject` + 填默认值/列值 | 是 |
| `SELECT ... FROM C [WHERE ...]` | 只读 `ObjectStore.ofClass(C)`；按当前 `ClassDef` 校验列名，`WHERE` 支持 `AND/OR/IS NULL/比较` | 否 |
| `UPDATE C SET ... WHERE ...` | 就地改匹配对象的 `fields`，`SchemaSource.coerce` 保证类型 | 是 |
| `DELETE FROM C WHERE ...` | `store.remove(oid)`；仅删对象，不检查被引用 | 是 |

### 7.3 运行入口

| 命令 | 行为 | 写 WAL |
|---|---|---|
| `CALL @<oid>.m(args)` | 用当前 `Catalog` 渲染全程序 → `Parser + Sema` → `Interpreter.callMethod`；直接改该对象字段 | 是 |
| `RUN CLASS C [CALL m(args)]` | 同上，一次渲染、一次校验、一个解释器，遍历 `st.ofClass(C)` 批量执行并逐实例返回 `OID/status/result` | 否 |
| `RUN SOURCE $$...$$` | 直接 `Parser + Sema + runMain()`，共享 `activeStore`，可与 SQL 对象互操作 | 否 |

### 7.4 事务与控制

`BEGIN` / `COMMIT` / `ROLLBACK` / `CHECKPOINT` / `EXIT` 由 `exec()` 直接处理，不参与 WAL 重放（`isControlCommand`，`SqlEngine.java:66`）；事务内变更已逐条写日志，重放逐条 apply 即可复现。

---

## 8. 元数据与可观测入口

元数据**不另存一份副本**，全部由内存 `Catalog` + `ObjectStore` + `commands.log` 实时计算；DDL 由 `SchemaSource.renderClassDdl(def)`（`SchemaSource.java:72`）按 `ClassDef` 反渲染。

| 入口 | 命令 / 接口 | 数据来源 | 返回内容 |
|---|---|---|---|
| SQL 控制台 | `SHOW CLASSES` | `Catalog` | `class / version / fields数 / methods数` |
| SQL 控制台 | `DESCRIBE CLASS <名>` | `Catalog` + `ObjectStore` | `class / version / fields(含 slot,default) / methods(含 descriptor) / objects实例数` |
| SQL 控制台 | `SHOW COMMANDS` | `commands.log` | `seq / schemaVersion / normalized` |
| SQL 控制台 | `SHOW STATUS` | `RuntimeDirectory` + 事务态 | `dir / classes / objects / logSeq / transaction(OPEN/NONE)` |
| 宿主 API | `ZHost.runtimeSnapshot().sqlEngine` | `Catalog` + `ObjectStore` | `classDetail()`：`name/version/ddl/source/fields/methods/instances/objects/references` + `logSeq` + `history` |
| 关系图 | `ZHost.graphSnapshot()` | `Catalog` + `ObjectStore` | 类节点 + 对象节点 + 类型引用边 + 实例归属边 + 对象引用边，不截断 |
| Web HTTP | `/api/status?sessionId=`、`/api/graph` | `ZHost` 快照 | 前端类面板、全局环境、关系图的状态源 |
| 磁盘直读 | `catalog/*.zclass`、`commands.log` | `.zrun` | 离线审计与重放依据 |

> `schemaVersion` 是写日志时的 `maxVersion()`（当前所有类的最大 version），是全局命令序号配套的 schema 标记，不是某个类自己的 version。

---

## 9. 重启恢复与事件溯源

`SqlEngine.open(directory, out)`（`SqlEngine.java:50-64`）：

```text
RuntimeDirectory.open()
  ├─ 读 snapshot.zsnap → catalog / store / baseSeq（无快照则空目录、baseSeq=0）
  └─ 取 commands.log 中 seq > baseSeq 的 normalized
       └─ 逐条 exec(normalized, false) 重放（跳过 BEGIN/COMMIT/ROLLBACK/CHECKPOINT，不重复写日志）
```

- **快照恢复**：`CHECKPOINT` 之后的命令由 WAL 补齐，避免重放全部历史。
- **纯 WAL 重放**：删除 `snapshot.zsnap` 后仍可从空状态按 `commands.log` 顺序完整重建（下方实测已验证）。
- **版本现状**：`Catalog` 按类名单版本，不支持「指定版本查询」；回退历史状态靠 `ROLLBACK`、`CHECKPOINT` 或按 `SHOW COMMANDS` 的 `seq` 用 `--fresh` 清空后重放前 N 条命令。详见 [Z-STORAGE-ARCHITECTURE.md](Z-STORAGE-ARCHITECTURE.md#63-多版本现状与指定版本能力)。

---

## 10. 端到端实测：事务、回滚、落盘、恢复

命令：

```bash
java -jar zlang-core/target/z.jar --sql --dir D:/tmp/.zrun-db-doc \
  "CREATE CLASS Demo (v int DEFAULT 1); \
   INSERT INTO Demo (v) VALUES (10) RETURN OID; \
   BEGIN; ALTER CLASS Demo ADD FIELD bonus int DEFAULT 5; \
   UPDATE Demo SET v = 20 WHERE v = 10; ROLLBACK; \
   DESCRIBE CLASS Demo; SELECT v FROM Demo; \
   BEGIN; ALTER CLASS Demo ADD FIELD bonus int DEFAULT 5; \
   UPDATE Demo SET v = 20 WHERE v = 10; COMMIT; \
   CHECKPOINT; DESCRIBE CLASS Demo; SELECT v, bonus FROM Demo; SHOW COMMANDS;"
```

真实输出（关键段）：

```text
CREATED Demo version=1
@1
BEGIN / ALTERED Demo version=2 / UPDATED 1 / ROLLBACK
class | version | fields | methods | objects
Demo | 1 | [v:int(slot=0,default=1)] | [] | 1
v
10
BEGIN / ALTERED Demo version=2 / UPDATED 1 / COMMIT / CHECKPOINT seq=4
class | version | fields | methods | objects
Demo | 2 | [v:int(slot=0,default=1), bonus:int(slot=1,default=5)] | [] | 1
v | bonus
20 | 5
seq | schemaVersion | normalized
1 | 1 | CREATE CLASS Demo (v int DEFAULT 1)
2 | 1 | INSERT INTO Demo (v) VALUES (10) RETURN OID
3 | 2 | ALTER CLASS Demo ADD FIELD bonus int DEFAULT 5
4 | 2 | UPDATE Demo SET v = 20 WHERE v = 10
```

回滚事务的命令未进入 `SHOW COMMANDS`；第二次 `BEGIN` 提交后 `version` 到 2，老对象 `@1` 自动获得 `bonus=5` 且 `v` 被更新为 `20`。落盘文件：

```text
catalog/Demo.zclass
commands.log
data/objects.zdata
meta.properties
snapshot.zsnap
```

`commands.log` 首行：

```json
{"seq":1,"schemaVersion":1,"normalized":"CREATE CLASS Demo (v int DEFAULT 1)","ts":"..."}
```

重启读取与纯 WAL 重放（删除 `snapshot.zsnap` 后再打开同一目录）：

```bash
java -jar zlang-core/target/z.jar --sql --dir D:/tmp/.zrun-db-doc "SELECT v, bonus FROM Demo; DESCRIBE CLASS Demo;"
```

两次均返回 `v | bonus → 20 | 5`、`Demo | 2 | [...] | 1`，证明快照恢复与事件溯源重放一致。

---

## 11. 当前边界与演进方向

| 边界 | 现状 | 后续方向 |
|---|---|---|
| 多版本共存 | `Catalog` 每类名单版本，无 `VERSION n` 语法 | `(类名, version)` 多版本目录 + 版本化渲染 + `VERSION` 语法与跨版本互操作语义 |
| 多事务并发 | 单活动事务 + 实例互斥，等价 Serializable | 跨进程目录锁 / WAL 序列号 CAS、`Catalog` 版本化、读写锁或 MVCC、类变更冲突检测 |
| 持久化原子性 | `persist()` 覆写文件，无临时文件 + rename | 原子替换与校验和，避免中断留下半写文件 |
| SQL 能力范围 | DDL/DML/CALL/RUN + 简单 `WHERE`，无 `JOIN`/子查询/聚合/索引 | 按规格扩展查询计划与索引 |
| 程序内直接发 SQL | `.z` 方法体无内置 SQL 语句，改类由 SQL 通道或宿主驱动 | 语言级 SQL 语句或受控内置 API |

---

## 12. 关键文件索引

| 文件 | 职责 |
|---|---|
| `z/db/data/sql/SqlStatements.java` | 顶层分号切分、注释/字符串/美元块识别 |
| `z/db/data/sql/SqlLexer.java` / `SqlParser.java` / `SqlAst.java` / `SqlToken.java` | SQL 词法、语法、AST、规范化命令 |
| `z/db/data/sql/ZsqlMain.java` | SQL 控制台 CLI 入口（`z.sql.Main` 薄适配转发到此） |
| `z/db/data/engine/SqlEngine.java` | 命令调度、DDL/DML/CALL/RUN、事务、全量校验、WAL 触发 |
| `z/db/data/engine/SchemaSource.java` | `ClassDef` → Z 源码 / DDL 渲染 + `Parser + Sema` 校验 + checked 转换 |
| `z/db/data/engine/SqlResult.java` / `Repl.java` | 结构化结果与交互 / 批处理 REPL |
| `z/db/data/store/Catalog.java` / `ClassDef.java` | 类目录与类定义结构、深拷贝、JSON |
| `z/db/data/store/ObjectStore.java` / `Values.java` | OID 分配、对象索引、驻留池、事务深拷贝、带标签编解码、两阶段还原 |
| `z/db/data/store/RuntimeDirectory.java` / `CommandLog.java` / `Snapshot.java` / `Json.java` | `.zrun` 编排、WAL JSONL、全量快照、JSON 解析 |
| `z/runtime/ZObject.java` / `ZString.java` | 对象与字符串运行时结构 |
| `z/host/ZHost.java` | 源码与 SQL 共享对象表、锁、元数据快照、关系图 |
