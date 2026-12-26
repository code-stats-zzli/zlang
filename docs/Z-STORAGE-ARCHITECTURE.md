# Z 语言：类与对象存储、修改、查找、元数据与多版本原理全解

> 基于 `v0.9.0-beta` 源码梳理，所有结论均标注实现位置。核心包：`z.db.data.store`（存储）、`z.db.data.engine`（执行与校验）、`z.db.data.sql`（SQL 解析）、`z.host`（宿主编排）、`z.runtime`（运行时对象与解释器）。

---

## 0. 一句话总览

**类定义（`ClassDef`）与对象（`ZObject`）在内存中各有一张表，在磁盘上统一落在 `.zrun` 目录；所有 SQL 变更先作用于事务副本，经同一套 `Parser + Sema` 全量静态校验后，以「WAL + 全量快照」落盘；类按类名单版本原地升级，引用方不改写、靠全量校验保证一致性。**

---

## 1. 内存真相源

### 1.1 类目录 `Catalog` → `ClassDef`

`z.db.data.store.Catalog` 只有一个 `Map<String, ClassDef> classes`（`Catalog.java:10`），**按类名单值，没有版本维度**。`ClassDef`（`ClassDef.java`）是结构化事实源：

| 字段 | 类型 | 含义 |
|---|---|---|
| `name` | `String` | 类名 |
| `version` | `int` | 类版本：新建 `1`，`CREATE OR REPLACE` / `ALTER` 每次 `+1` |
| `source` | `String` | 类级 Z 源码（如 `FROM SOURCE` 的原始源码；SQL 建类时可为 `null`） |
| `fields` | `List<FieldDef>` | 每个字段含 `name`、`ZType type`、`defaultValue`、`slot`（字段槽位） |
| `methods` | `List<MethodDef>` | 每个方法含 `name`、`descriptor`（如 `()int`）、`source`（**方法体 Z 源码**） |

`Catalog.copy()` 深拷贝全部 `ClassDef`、字段、方法，供 `BEGIN` 事务快照使用（`Catalog.java:40-54`）。

### 1.2 对象表 `ObjectStore` → `ZObject`

`ObjectStore`（`ObjectStore.java:16`）实现 `z.runtime.ObjectTable`，是**全引擎唯一 OID 分配器**：

- `ConcurrentSkipListMap<Long, ZObject> objects`：按 OID 有序索引；
- `ConcurrentHashMap<String, ZString> interned`：字符串驻留池，同时是 GC 常驻根；
- `AtomicLong nextOid`：单调递增，从 1 开始；`put()` 会用 `object.oid + 1` 推进高位，保证恢复后不复用 OID。

`ZObject`（`z/runtime/ZObject.java:16`）：

| 字段 | 含义 |
|---|---|
| `final long oid` | 全局唯一身份，SQL 显示为 `@1`、`@2` |
| `final String className` | 所属类名（**不携带类版本**） |
| `final List<String> interfaces` | 实现的接口与父类传递闭包，支撑多态 / catch / 类型检查 |
| `Map<String, Object> fields` | 字段名 → Java 值（八类型精确宽度包装，或另一个 `ZObject` 引用） |
| `marked` / `monitor` | GC 标记位 / `synchronized` 可重入监视器 |

### 1.3 源码引擎与 SQL 引擎如何共享同一张对象表

`ZHost` 创建源码引擎时注入对象表供应器（`ZHost.java:166,369`）：

```java
ZEngine.withStore(this::recordOutput, () -> ensureSqlEngine().store())
```

`SqlEngine.interpreter(program)` 又把 `this::activeStore` 传给 `Interpreter`（`SqlEngine.java:651`）。因此：

- Z 源码 `new` 的对象与 SQL `INSERT` 的对象**共用同一 `ObjectStore` 与 OID 序列**；
- SQL 建的 `class` 通过 `ZHost.catalogSourcePrefix()` 渲染成 Z 源码拼在用户程序前面，对源码可见（同名类以用户源码为准，`ZHost.java:379-388`）；
- 源码 `main` 执行后，`ZHost.publishSourceObjects()` 按依赖多轮把源类经 `CREATE OR REPLACE CLASS ... FROM SOURCE` 注册进 Catalog，并核对对象已在同一表中（`ZHost.java:243-290`）。

### 1.4 事务副本

`SqlEngine` 同时维护 `catalog/store`（已提交态）与 `txCatalog/txStore`（事务态），`activeCatalog()` / `activeStore()` 决定当前读写哪一份（`SqlEngine.java:35-41,81-82`）。`BEGIN` 深拷贝两者；`COMMIT` 安装副本；`ROLLBACK` 丢弃副本。

---

## 2. 磁盘存储：`.zrun` 目录与编码

一个 `.zrun` 目录就是一轮运行世界（`RuntimeDirectory.java`）：

| 文件 | 格式 | 内容 | 写入时机 |
|---|---|---|---|
| `catalog/<类名>.zclass` | JSON (`zclass/2`) | 单个 `ClassDef` 的 `name/version/source/fields/methods` | `persist()`（COMMIT 或 CHECKPOINT） |
| `data/objects.zdata` | JSON | `{"objects":[{oid,className,value?,fields}]}` | 同上 |
| `commands.log` | JSONL | `{seq,schemaVersion,normalized,ts}`，成功变更命令的规范化文本 | 非事务即时写；事务内暂存、COMMIT 时批量写 |
| `snapshot.zsnap` | JSON | `{logSeq,catalog,objects}` 全量快照 | 显式 `CHECKPOINT` |
| `meta.properties` | Properties | `format=zrun/2`、`lastSeq`、`createdAt` | `persist()` |

**值编码（`Values.java:13-71`）**：八种基础类型用带标签对象保留精确宽度，如 `{"$t":"int","v":10}`、`{"$t":"byte","v":1}`、`{"$t":"char","v":"a"}`；对象引用编码为 `{"$ref":7}`；`ZString` 以 `className="String"` + `value` 落盘。

**两阶段反序列化（`ObjectStore.fromJson`, `ObjectStore.java:112-145`）**：① 先按 `oid` 建所有对象壳（含 `ZString`）；② 再按 `Catalog` 的字段类型填字段，`Values.vdecode(value, store::get)` 把 `$ref` 解析成真实对象引用；缺失的非引用字段回落为字段默认值；最后 `nextOid = maxOid + 1`。

**恢复（`SqlEngine.open`, `SqlEngine.java:50-64`）**：`RuntimeDirectory.open()` 读 `snapshot.zsnap` 得到 `catalog/store/baseSeq`，再取 `commands.log` 中 `seq > baseSeq` 的 `normalized`，逐条 `exec(normalized, false)` 重放（跳过 `BEGIN/COMMIT/ROLLBACK/CHECKPOINT` 控制命令），不重复写日志。

> `schemaVersion` 是写日志时的 `maxVersion()`（当前所有类的最大 version），是**全局命令序号配套的 schema 标记**，不是某个类自己的 version。

---

## 3. 元数据如何获取、存哪里

| 入口 | 命令 / 接口 | 数据来源 | 返回内容 |
|---|---|---|---|
| SQL 控制台 | `SHOW CLASSES` | `Catalog` | 每个类的 `class / version / fields数 / methods数`（`SqlEngine.java:383-397`） |
| SQL 控制台 | `DESCRIBE CLASS <名>` | `Catalog` + `ObjectStore` | `class / version / fields(含 slot,default) / methods(含 descriptor) / objects实例数`（`SqlEngine.java:365-381`） |
| SQL 控制台 | `SHOW COMMANDS` | `commands.log` | `seq / schemaVersion / normalized`（`SqlEngine.java:399-409`） |
| SQL 控制台 | `SHOW STATUS` | `RuntimeDirectory` + 事务态 | `dir / classes / objects / logSeq / transaction`（`SqlEngine.java:411-419`） |
| 宿主 API | `ZHost.runtimeSnapshot().sqlEngine` | `Catalog` + `ObjectStore` | `classDetail()`：`name/version/ddl/source/fields/methods/instances/objects/references` + `logSeq` + `history`（`ZHost.java:820-919`） |
| 关系图 | `ZHost.graphSnapshot()` | `Catalog` + `ObjectStore` | 类节点 + 对象节点 + 类型引用边 + 实例归属边 + 对象引用边，不截断（`ZHost.java:652-704`） |
| Web HTTP | `/api/status?sessionId=`、`/api/graph` | `ZHost` 快照 | 前端类面板、全局环境、关系图的唯一状态源 |
| 磁盘直读 | `catalog/*.zclass`、`commands.log` | `.zrun` | 离线审计与重放依据 |

**DDL 的获取**不是另存一份 SQL，而是由 `SchemaSource.renderClassDdl(def)` 按 `ClassDef` 实时反渲染（`SchemaSource.java:72`）；`renderClass(def)` 则渲染为可编译的 Z 源码（含覆盖全部字段的全参构造器，`SchemaSource.java:36`）。

---

## 4. SQL 执行与落盘主链路

```text
输入 SQL
  → SqlStatements.split（多语句拆分）
  → SqlLexer.scan → SqlParser.parseOne → SqlAst.Command + normalized
  → SqlEngine.exec(command, writeLog)
      ├─ 事务控制：BEGIN / COMMIT / ROLLBACK / CHECKPOINT
      └─ dispatch(cmd, activeCatalog(), activeStore(), normalized)
          ├─ 只读：SELECT / DESCRIBE / SHOW        → 不写 WAL
          ├─ 变更：CREATE / DROP / ALTER / INSERT / UPDATE / DELETE / CALL
          │    ├─ 事务内：txCommands.add(normalized)，COMMIT 再落盘
          │    └─ 非事务：appendLog(normalized) → commands.log + persist()
          └─ RUN SOURCE / RUN CLASS：执行入口，不进 WAL（isMutating 不含 RUN）
```

- `isMutating` 明确列出 7 类变更命令（`SqlEngine.java:125-130`）；`CALL` 因会改对象字段也算变更。
- 事务内任意命令抛错，`exec()` 的 catch 会 `discardTransaction()`，整事务丢弃（`SqlEngine.java:104-110`）。
- `COMMIT` 顺序：**全量 `validateAll(txCatalog, null)` → 写 WAL → 安装 `catalog/store` → `dir.persist()` 落盘**（`SqlEngine.java:690-708`）。WAL 写失败则不安装。

---

## 5. SQL 增删改查逐一对照

| 命令 | 改哪里 | 影响 | 写 WAL |
|---|---|---|---|
| `CREATE CLASS C (...)` | `Catalog.put(ClassDef(version=1))` | 新类对源码可见；无对象 | 是 |
| `CREATE OR REPLACE CLASS C FROM SOURCE $$...$$` | `Parser` 解析 Z 源码 → `buildFromSource` 提取字段/方法 → `version+1` → `cat.put` | 整类替换（**不做字段迁移**）；`validateAll` 带 `toReplace` 避免同名重复定义 | 是 |
| `ALTER CLASS C ADD FIELD f T DEFAULT v` | `next.fields.add(slot=size)`；`version+1` | 该类所有已有对象 `obj.fields.put(f, dv)` | 是 |
| `ALTER CLASS C DROP FIELD f` | `next.fields.remove` + `reindexSlots()`；`version+1` | 该类所有对象删除该字段 | 是 |
| `ALTER CLASS C MODIFY FIELD f FROM T1 TO T2` | 替换 `FieldDef` 类型与默认值；`version+1` | 该类所有对象 `SchemaSource.coerce` checked 转换，溢出则整事务失败 | 是 |
| `ALTER CLASS C ADD METHOD m AS $$...$$` | 探针类（已有字段+已有方法+新方法）经 `Parser+SemaCheck` → `next.methods.add`；`version+1` | 老对象立刻可调用新方法；重名同签名拒绝 | 是 |
| `ALTER CLASS C DROP METHOD m` | 按方法名移除；`version+1` | 所有引用该方法的类经 `validateAll` 校验，不兼容则失败 | 是 |
| `ALTER CLASS C REPLACE METHOD m AS $$...$$` | 探针校验 → 要求 `descriptor` 与原方法一致 → `next.methods.set`；`version+1` | 方法体改变、签名不变；老对象下次 `CALL/RUN` 执行新体 | 是 |
| `DROP CLASS C` | `cat.remove(C)` | 先扫描对象引用：若有其他对象引用 `C` 则**拒绝删除**；否则删该类全部对象 | 是 |
| `INSERT INTO C (...) VALUES (...) [RETURN OID]` | `ObjectStore.allocateOid()` + `new ZObject` + 填默认值/列值 | 新对象放入统一对象表 | 是 |
| `SELECT ... FROM C [WHERE ...]` | 只读 `ObjectStore.ofClass(C)` | 按当前 `ClassDef` 校验列名，`WHERE` 支持 `AND/OR/IS NULL/比较` | 否 |
| `UPDATE C SET ... WHERE ...` | 就地改匹配对象的 `fields` | `SchemaSource.coerce` 保证类型 | 是 |
| `DELETE FROM C WHERE ...` | `store.remove(oid)` | 仅删对象，不检查被引用 | 是 |
| `CALL @<oid>.m(args)` | 用当前 `Catalog` 渲染全程序 → `Parser + Sema` → `Interpreter.callMethod(obj, ...)` | 直接改该对象字段；`CALL` 算变更 | 是 |
| `RUN CLASS C [CALL m(args)]` | 同上，一次渲染、一次校验、一个解释器，遍历 `st.ofClass(C)` | 批量执行并逐实例返回 `OID/status/result` | 否 |
| `RUN SOURCE $$...$$` | 直接解析 + `Sema` + `runMain()`，共享 `activeStore` | 执行一段 Z 程序，可与 SQL 对象互操作 | 否 |

> `ADD/DROP/REPLACE METHOD` 会先构造「探针类」：把当前类的全部字段 + 全部已有方法（REPLACE 时排除同名方法）+ 候选方法拼成 `public class C {...}`，先 `Parser.parse` + `SemaCheck.check`，再 `buildFromSource` 抽取方法 descriptors；之后还要走一次针对全 Catalog 的 `validateAll`。

---

## 6. 改类：改了哪里、影响是什么、引用如何保持一致

### 6.1 版本号规则

- `CREATE CLASS` → `version = 1`；
- `CREATE OR REPLACE` 与所有 `ALTER` → `version = 旧 version + 1`（`SqlEngine.java:168,175,250`）；
- `DESCRIBE CLASS` / `SHOW CLASSES` / `graphSnapshot` 显示当前版本；
- `SHOW COMMANDS` 的 `schemaVersion` 记录写日志时全 Catalog 最大版本，配合 `seq` 形成可追溯变更序列。

### 6.2 引用的两种形态与处理

1. **对象引用**：`ZObject.fields` 里直接存被引用对象的 `ZObject` 实例；磁盘上以 `{"$ref":oid}` 编码。改类时按 `st.ofClass(类名)` 就地迁移字段；`ObjectStore.copy()` 事务深拷贝会按 OID 把引用重新指向副本（`ObjectStore.java:86-109`）。
2. **类型引用**：`FieldDef.type` 是 `ZType` 引用类型（记录 `className`），或方法体源码中出现的类/方法/字段符号。**引用方代码不会被自动改写**；`validateAll(cat, next, old)` 把当前所有类一起渲染成一份 Z 源码调用 `SchemaSource.validate()` → `Parser + Sema.check()`，任何引用不兼容都会直接失败并回滚（`SqlEngine.java:347,739-746`）。

因此「旧类被引用时如何修改」的答案是：**在事务里改 `next`，就地迁移该类已有对象，再让全 Catalog 与引用方一起通过同一套静态类型检查；通过则整体提交，不通过则整体回滚。** 引用方始终解析到唯一的当前版本，不存在「一部分对象用旧版、一部分用新版」。

### 6.3 多版本现状与「指定版本」能力

- **当前没有多版本共存**：`Catalog` 每类名只存一个 `ClassDef`，`DESCRIBE CLASS` / `SHOW CLASSES` / `SELECT` 语法均无版本参数（`SqlAst.DescribeClass(String name)`、`SqlParser.parseShow()`）。
- **可回退到历史状态的方式**：
  1. `ROLLBACK` 回到本事务 `BEGIN` 之前；
  2. `CHECKPOINT` 恢复检查点快照；
  3. 按 `SHOW COMMANDS` 的 `seq / normalized`，用 `--fresh` 清空后重放前 N 条命令，复现指定 `seq`（或指定类 version）时的世界状态。
- **若要支持「指定版本引用」**，需改：`Catalog` 改为 `(类名, version)` 多版本；`ZType`/`ZObject`/`SchemaSource` 渲染带版本名避免冲突；`SqlParser` 增加 `VERSION n` 语法与执行分支；存储文件名与 WAL/快照带版本上下文，并明确跨版本对象互操作语义。

---

## 7. 关键文件索引

| 文件 | 职责 |
|---|---|
| `z/db/data/store/Catalog.java` | 类目录（按类名单版本）、深拷贝、JSON 序列化 |
| `z/db/data/store/ClassDef.java` | 类定义结构：`version / source / fields(slot,default) / methods(descriptor,source)` |
| `z/db/data/store/ObjectStore.java` | OID 分配、对象索引、字符串驻留、事务深拷贝、两阶段 JSON 还原 |
| `z/runtime/ZObject.java` | 对象结构：`oid / className / interfaces / fields / monitor / marked` |
| `z/db/data/store/Values.java` | 八类型带标签编解码与 `$ref` 引用编码 |
| `z/db/data/store/RuntimeDirectory.java` | `.zrun` 编排：`persist / checkpoint / open / clear` |
| `z/db/data/store/CommandLog.java` | WAL JSONL：`seq / schemaVersion / normalized / ts` |
| `z/db/data/store/Snapshot.java` | 全量快照 `snapshot.zsnap` |
| `z/db/data/sql/SqlLexer.java` / `SqlParser.java` / `SqlAst.java` / `SqlStatements.java` | SQL 词法、语法、AST、多语句拆分 |
| `z/db/data/engine/SqlEngine.java` | 命令调度、DDL/DML/CALL/RUN、事务、全量校验、WAL |
| `z/db/data/engine/SchemaSource.java` | `ClassDef` → Z 源码 / DDL 渲染 + `Parser + Sema` 校验 |
| `z/host/ZHost.java` | 源码与 SQL 共享对象表、元数据快照、关系图、源码对象发布 |
