# Z 语言类加载、运行逻辑与修改类：完整图解与原理

> 本文基于已实现代码（提交 `ade67b6`、`f231422` 及后续执行视图同步）逐条核对，描述**当前真实运行链路**，不是规划稿。配套文档：[DB-ENGINE.md](DB-ENGINE.md)（SQL 事务与持久化）、[Z-STORAGE-ARCHITECTURE.md](Z-STORAGE-ARCHITECTURE.md)（类/对象存储与多版本）、[PROJECT-METADATA-DESIGN.md](PROJECT-METADATA-DESIGN.md)（设计与拆分评估）。

---

## 0. 一句话总览

**以「包路径.类名」为全类空间唯一键，按 `标准类 > 扩展类 > app` 优先级占位；显式指定的项目源码一次性全量加载、常驻不卸载、可修改，未指定为项目源码的一切都是依赖，按索引在运行时按需解析、无引用即卸载；项目类与依赖类创建的对象都由同一 `ObjectHeap` 标记-清除回收。**

```text
来源（目录 / .zpak / 内嵌 stdlib）
   │  ZClassLoader.index(Classpath)  ← 包路径唯一 + STDLIB>EXTENSION>APP 优先级占位
   ├──▶ loadProject(app, index) → LoadUnit（仅 app 胜出类，一次性全量、常驻、可改）
   │        ├──▶ EngineKernel 常驻 base（STDLIB + APP）
   │        └──▶ SqlEngine.installProjectClasses → SQL Catalog（只注册 USER 类）
   └──▶ ClassIndex（仅定位元数据：fullName → entry/file/hash）
            └──▶ DependencyCache（运行时按需 resolve 单个类）
                     ├──▶ 签名：ensureSignatures → Sema / SchemaSource.validate
                     └──▶ 字节码：Vm 可变类表 + SoftReference，无存活对象即卸载
                                  │
                       ┌──────────┴──────────┐
                       ▼                     ▼
         ZEngine（Interpreter / Vm）   SqlEngine（DDL / DML / CALL / RUN）
                       └────── 共享 ObjectStore + ObjectHeap GC ──────┘
                                              │
                                       .zrun 持久化
                         catalog/*.zclass + data/objects.zdata
                         + commands.log(WAL) + snapshot.zsnap + meta.properties
```

---

## 1. 类加载：包路径唯一、三级优先级与双生命周期

### 1.1 完整流程图

```mermaid
flowchart TD
    A["ZHost.startProject(ClasspathSpec)<br/>或 CLI: --project &lt;dir|.zpak&gt; [--lib ...]"] --> B["构建 Classpath<br/>按 origin.priority() 稳定排序"]
    B --> C1["1. STDLIB（最高）<br/>EMBEDDED: /z/stdlib/stdlib.zbc<br/>origin=STDLIB, readonly=true"]
    B --> C2["2. EXTENSION<br/>--lib 指定或其余全部类路径<br/>origin=EXTENSION, readonly=true, hash 校验"]
    B --> C3["3. APP（最低）<br/>--project 显式指定的源码目录/.zpak<br/>origin=APP, readonly=false"]

    C1 --> D["ZClassLoader.index(Classpath)<br/>按包路径.类名唯一占位"]
    C2 --> D
    C3 --> D
    D --> E{"同优先级重复包路径？"}
    E -->|"是，failOnDuplicate=true"| F["IOException 报出两来源<br/>拒绝启动，不半写"]
    E -->|"低优先级被高优先级遮蔽"| G["ClassIndex.shadowed 记录<br/>app 源码剥离被遮蔽类声明"]
    E -->|"否"| H["ClassIndex.Ref<br/>fullName → entry/file/hash（不保留 AST/字节码）"]

    G --> I["ZClassLoader.loadProject(app, index)<br/>一次性全量加载 app 胜出类 → LoadUnit"]
    H --> I
    I --> J["ZEngine.withDependencyIndex(index)<br/>loadLibrary(app 字节码) + loadSources(app 源码)"]
    J --> K["EngineKernel.installLocked()<br/>常驻 base = STDLIB + APP<br/>ensureSignatures 只解析被引用的依赖签名"]
    K --> L["SqlEngine.installProjectClasses(userDefs, owner, external)<br/>副本装配 → validateAll(含依赖签名) → 原子安装 + 落盘"]
    L --> M["启动完成：app 常驻可改；依赖仅建索引<br/>运行时由 DependencyCache 按需装载，无引用即卸载"]
```

### 1.2 优先级、冲突与生命周期规则

| 优先级 | 条目类型 | 载体 | `ClasspathEntry.Origin` | readonly | 生命周期 |
|---:|---|---|---|---|---|
| 1 最高 | STDLIB 标准类 | `EMBEDDED` | `STDLIB` | `true` | 内核锁定常驻，212 类 |
| 2 | EXTENSION 扩展类 | 目录 / `.zpak` / `.zip` | `EXTENSION` | `true` | 运行时按 `ClassIndex` 解析，无引用卸载 |
| 3 最低 | APP 项目源码 | 目录 / `.zpak` / `.zip` | `APP` | `false` | 启动一次性全量加载，常驻不卸载，SQL 可改 |

- **口径**：只有 `--project` 显式指定的源码是 app；**其余未指定为项目源码的类全部是依赖**，只读且按需加载。
- **按包路径唯一、高优先级先占位**：`Classpath.byPriority()` 稳定排序；同优先级重复报冲突（默认 `failOnDuplicate=true`），低优先级被遮蔽时记入 `ClassIndex.shadowed()`，并从 app 源码中剥离被遮蔽类声明（保留 `package`/`import`/`main`）。
- **统一载体**：`DIRECTORY` 递归扫描 `.z`/`.zbc`/`zlib.json`/`project.manifest`；`ARCHIVE` 用 `ZipInputStream` 流式读取并校验路径穿越，不解包；`EMBEDDED` 读取内嵌标准库。
- **无 main 也能加载**：纯类库或导出源码树没有 `main()` 时 `startProject` 自动补空 `main`。

### 1.3 依赖按需解析与卸载（`DependencyCache`）

```text
ClassIndex（仅定位元数据）
   │  resolve(index, fullName)  ← 运行时按单个类名解析
   ▼
DependencyCache
   ├── base（STDLIB + APP 常驻）──▶ vmClasses 初值
   ├── ensureSignatures(app 源码) ──▶ 只为被引用的依赖解析签名 → Sema / SchemaSource.validate
   ├── load(fullName) ──▶ 字节码装入 Vm 可变类表 + SoftReference 缓存
   └── unloadUnused(liveClassNames) ──▶ 无存活对象引用时从 Vm 类表与缓存移除
```

- `ZHost.unloadUnusedDependencies()` 先触发一次 `ObjectHeap.collect()`（对象标记-清除），再以 `ObjectStore` 存活对象的 `className` 为依据卸载无引用的动态依赖类；app 类始终常驻。
- `ObjectHeap.adopt()` 与 `Vm.rootSource()` 让字节码执行路径创建的对象也纳入统一 GC，当前线程活跃 `Frame` 的栈与局部变量作为 GC 根，避免误回收。
- **类常驻 ≠ 对象常驻**：app 类不卸载，但 app 创建的实例对象同样可被 GC 回收。

### 1.4 来源元数据的正确归属

```text
ClasspathEntry（真实来源：location / kind / origin / readonly / version / hash）
        │  ZClassLoader 扫描派生
        ▼
ClassSource（每类一份：fullName / origin / readonly / sourceHash / source / code / from）
        ├──▶ 内核常驻基类：STDLIB + APP（签名参与 Sema、字节码参与 Vm）
        └──▶ SQL Catalog.ClassDef（投影 5 字段，仅 APP/USER 类）
```

`ClassDef` 新增 5 个字段，旧 `.zclass` 缺字段时按默认值兼容加载：

| 字段 | 类型 | 默认 | 含义 |
|---|---|---|---|
| `owner` | `String` | `""` | 程序/模块标识，如 `"demo-app"` |
| `module` | `String` | `""` | 模块路径 |
| `origin` | `enum Origin` | `USER` | `USER / DEPENDENCY / STDLIB`（SQL Catalog 投影） |
| `readonly` | `boolean` | `false` | `origin != USER` 强制 `true` |
| `sourceHash` | `String` | `null` | 源码/字节码 SHA-256 |

`Catalog` 提供 `putUser` / `putDependency` 语义化写入口，并在 `put` 中兜底拒绝覆盖已存在的只读类。

---

## 2. 运行逻辑：单一内核、两层类表、一个共享对象堆

### 2.1 运行链路图

```mermaid
flowchart LR
    subgraph 入口层
        CLI["CLI<br/>--project / SourceMain / Launcher"]
        WEB["Web 演示台<br/>一次性 / 常驻服务 / 纯交互"]
    end

    subgraph 宿主编排 z.host
        ZHOST["ZHost<br/>startProject / load / run / sql / shell<br/>catalogSourcePrefix 注入"]
    end

    subgraph 语言内核
        ZENGINE["ZEngine → EngineKernel<br/>installLocked(sources, library)"]
        PARSER["Parser → Sema"]
        EXEC["AST Interpreter / ZBC3 Vm"]
        STDLIB["内嵌标准库 212 类<br/>Kernel Locked"]
    end

    subgraph 数据平面 z.db.data
        SQL["SqlEngine<br/>exec → checkWritable → dispatch"]
        CAT["Catalog<br/>ClassDef 单版本原地升级"]
        STORE["ObjectStore<br/>ZObject(oid, className, fields)"]
        DISK[".zrun<br/>zclass / zdata / WAL / snapshot"]
    end

    CLI --> ZHOST
    WEB --> ZHOST
    ZHOST --> ZENGINE
    ZHOST --> SQL
    ZENGINE --> PARSER --> EXEC
    ZENGINE --> STDLIB
    SQL --> CAT
    SQL --> STORE
    SQL --> DISK
    EXEC <-->|"同一 ObjectTable / OID 序列"| STORE
    CAT -->|"渲染成 Z 源码前缀"| ZHOST
```

### 2.2 关键机制

1. **源码可见 Catalog**：`ZHost.catalogSourcePrefix()` 把 `Catalog` 中所有类用 `SchemaSource.renderClass(def)` 渲染成 Z 源码，拼到用户程序前面；因此 SQL 建的类、项目加载的类都能在 `.z` 源码里直接 `new`。
2. **统一对象堆**：`ZEngine` 与 `SqlEngine` 通过 `ZEngine.withStore(..., () -> sqlEngine.store())` 共享同一 `ObjectStore`；`main()` 中 `new` 出的对象与 `INSERT` 的对象拥有同一个 OID，可直接 `SELECT` / `@OID` 引用 / 关系图展示。
3. **常驻基类 + 按需依赖 + 可写 Catalog**：
   - `EngineKernel` 常驻 `base`：标准库 212 类 + app 项目源码，供 `Parser + Sema + Interpreter/Vm` 使用；
   - `DependencyCache`：其余依赖按 `ClassIndex` 运行时解析，无存活对象引用时从 `Vm` 可变类表卸载，只读不可改；
   - SQL `Catalog`：仅 `USER` 自有类（app 与 SQL 新增类），供 SQL DDL/DML、元数据查询与自迭代使用，单版本原地升级。
4. **SQL 改类后执行视图同步**：`ZHost.sql()` 在 DDL 成功后调用 `syncEngineView()`，用 `Catalog` 中最新 `USER` 类替换项目源码视图并重建 `ZEngine`（共享同一 `ObjectStore` 与依赖索引），因此 `runMain()` 立即看到改后定义；`ZShell.ensureRepl()` 通过 `repl.syncClasses()` 同步交互会话。
5. **入口模式**：
   - `java -cp z.jar z.Launcher --project <dir|.zpak> [--lib ...] [--no-run]`：一次性全量加载项目源码，依赖按需，运行 `main`；
   - `ZHost.startProject(ClasspathSpec)`：宿主 API，等价流程；
   - Web 演示台三模式：独立 JVM 进程实现一次性自然退出、常驻服务带 PID 交互、纯交互 REPL。

### 2.3 运行态快照入口

| 入口 | 内容 |
|---|---|
| `ZHost.runtimeSnapshot()` | `sourceEngine` / `sqlEngine`（含每类 `owner/module/origin/readonly/sourceHash`）/ `directories` / `executions` / `sqlLogs` / `logs` |
| `ZHost.dependencyCache()` / `unloadUnusedDependencies()` | 依赖索引与按需装载缓存摘要 / 触发对象 GC 后卸载无引用依赖类 |
| `ZHost.graphSnapshot()` | 类节点 + 全部对象节点 + 类型引用边 + 实例归属边 + 对象引用边 |
| `DESCRIBE CLASS X` | `class / version / fields(slot,default) / methods / objects` |
| `SHOW CLASSES` / `SHOW COMMANDS` / `SHOW STATUS` | 类清单 / `seq+schemaVersion+normalized` WAL / 运行目录状态 |

---

## 3. 修改类：权限、校验、事务与对象迁移

### 3.1 完整流程图

```mermaid
flowchart TD
    A["SqlEngine.sql(command)"] --> B["SqlParser.parseOne → SqlAst.Command"]
    B --> C["checkWritable(cmd, activeCatalog())<br/>解析后、dispatch 前"]
    C -->|"命中 z.std.* 保留前缀<br/>或目标类 readonly=true"| X["直接返回 SqlResult.error<br/>不建事务副本、不写 WAL、不 persist"]
    C -->|"放行"| D{"事务控制？"}
    D -->|"BEGIN"| E["深拷贝 Catalog + ObjectStore<br/>txCatalog / txStore<br/>第二个 BEGIN 报「事务已开启」"]
    D -->|"COMMIT"| F["validateAll(txCatalog)：全量渲染 → Parser + Sema"]
    F -->|"校验失败"| G["丢弃事务，不写 WAL"]
    F -->|"通过"| H["先写 WAL → 原子换引用 catalog/store<br/>→ dir.persist() 落盘"]
    D -->|"ROLLBACK"| I["丢弃事务副本，类版本与对象一起回退"]
    D -->|"DDL / DML / CALL / RUN"| J["dispatch(cmd, activeCatalog(), activeStore())"]

    J --> K["ALTER CLASS：version+1<br/>ADD/DROP/MODIFY FIELD · ADD/DROP/REPLACE METHOD"]
    J --> L["INSERT / UPDATE / DELETE / CALL / RUN<br/>直接改 ObjectStore 中 ZObject.fields"]

    K --> M["对象就地迁移：<br/>ADD FIELD → 全部已有对象写入默认值<br/>DROP FIELD → 全部对象移除该字段<br/>MODIFY FIELD → 逐对象 checked 转换<br/>REPLACE METHOD → 下次 CALL 执行新逻辑"]
    M --> N["探针类校验（带已有字段与方法）<br/>+ validateAll 全 Catalog Parser + Sema"]
    N -->|"失败"| O["抛异常 → 事务内 discardTransaction<br/>失败命令不进 WAL"]
    N -->|"通过"| P["cat.put(next) + 写 WAL（或暂存至 COMMIT）"]
    L --> P
    P --> Q["ZHost.sql(): DDL 成功后 syncEngineView()<br/>重建 app 执行视图，runMain 立即看到新定义"]
```

### 3.2 权限检查插入点（关键）

`checkWritable` 位于 `SqlEngine.exec()` **解析出 AST 之后、`dispatch()` 之前**：

```text
checkWritable(cmd, activeCatalog())
  ├─ 仅针对 CREATE / ALTER / DROP CLASS
  ├─ 类名命中保留前缀 z.std.*       → 拒绝（命名空间兜底）
  ├─ 目标类 readonly == true        → "类 X 为只读（origin=DEPENDENCY/STDLIB）"
  └─ 否则放行
```

- 失败直接返回 `SqlResult.error`，**不建事务副本、不写 WAL、不污染活动事务、不调用 `persist()`**；
- `CREATE OR REPLACE` 不能借「替换」绕过只读；`Catalog.put` 再做一次兜底；
- 读取、继承、调用只读类不受限制；改自有类破坏引用一致性时由全量 `validateAll` 拦下回滚。

### 3.3 改类与改数据是同一事务平面

| 动作 | 类定义 | 对象数据 | 是否进 WAL |
|---|---|---|---|
| `ADD FIELD f T DEFAULT v` | `version+1` | 该类全部已有对象写入 `f=v` | 是 |
| `DROP FIELD f` | `version+1`、重排 slot | 该类全部对象删除 `f` | 是 |
| `MODIFY FIELD f T1→T2` | `version+1` | 逐对象 checked 转换，溢出则整事务失败 | 是 |
| `ADD / DROP / REPLACE METHOD` | `version+1` | 下次 `CALL`/`RUN` 立即执行新方法体 | 是 |
| `INSERT / UPDATE / DELETE` | 不变 | 直接改 `ObjectStore` | 是 |
| `CALL @oid.m()` / `RUN CLASS` | 不变 | 执行 Z 方法体改字段 | `CALL` 是，`RUN` 否 |

实测（同一事务内混合改类与改数据）：

```sql
BEGIN;
ALTER CLASS C ADD FIELD bonus int DEFAULT 5;   -- version 1 → 2，老对象自动获得 bonus=5
UPDATE C SET v = 20 WHERE v = 10;               -- 老对象 @1 的 v 从 10 变 20
INSERT INTO C (v, bonus) VALUES (30, 7);        -- 新对象 @2
COMMIT;                                         -- 全量 Parser+Sema → WAL → 原子安装 → 落盘
```

### 3.4 并发与隔离级别

```text
ZHost：synchronized(lock) 覆盖 sql() / runMain() / snapshot
SqlEngine：public synchronized sql(...)；CommandLog.append/readAll 也 synchronized
              ↓
单活动事务（第二个 BEGIN 直接报错）+ 实例级严格串行
              ↓
效果等价于 Serializable：无脏读、不可重复读、幻读、写冲突
```

- **没有** MVCC、行级锁、多版本共存或可配置隔离级别；
- `Catalog = Map<String, ClassDef>` 单版本原地升级，引用方不改写，靠 `validateAll`（全 Catalog 渲染 → `Parser + Sema`）保证一致；
- 跨进程共享同一 `.zrun` 目录**无文件锁**，需单实例约定或另加目录锁。

---

## 4. 导出与往返：Catalog 是唯一真相源

```mermaid
flowchart LR
    A["EXPORT PROJECT TO &lt;dir&gt;<br/>[INCLUDE DATA] [OVERWRITE]"] --> B["遍历 Catalog<br/>过滤 origin=USER && !readonly"]
    B --> C["类渲染：优先 def.source<br/>否则 SchemaSource.renderClass(def)"]
    C --> D["生成 project.manifest<br/>owner / classes / version / sourceHash"]
    D --> E["写临时目录 .zexport-*<br/>classes/*.z + manifest + 可选 data/objects.zdata"]
    E --> F["Parser + Sema 全量校验"]
    F -->|"失败"| G["删除临时目录，不触碰目标"]
    F -->|"通过"| H["目标不存在 → rename<br/>存在且 OVERWRITE → 备份后替换"]
    H --> I["新目录可直接 startProject 导入"]
```

**单向不变量**：运行时以 `Catalog` 为准；SQL 改类只改 `.zrun`，**不自动回写项目 `.z` 源码**；导出是显式动作，避免「源码和 Catalog 谁是真相源」双向隐式同步。

---

## 5. 持久化布局与兼容性

```text
.zrun/
  catalog/<类名>.zclass   # ClassDef JSON：format/name/version/source/owner/module/origin/readonly/sourceHash/fields/methods
  data/objects.zdata      # ObjectStore JSON：Values 带标签编码，$ref 表示引用
  commands.log            # WAL JSONL：seq / schemaVersion / normalized；失败命令不入日志
  snapshot.zsnap          # CHECKPOINT / COMMIT 后的整状态快照
  meta.properties         # format=zrun/2 / lastSeq / createdAt
```

- 旧 `.zclass` 无 `owner/module/origin/readonly/sourceHash` 时 `ClassDef.fromJson()` 补默认值；`toJson()` 始终写出新字段；
- 重启恢复：`snapshot.zsnap` + 其后 `commands.log` 重放；事务控制命令不参与重放，逐条 apply 变更命令；删掉快照仍可纯 WAL 重放。

---

## 6. 明确不做的事

| 项 | 状态 |
|---|---|
| `VERSION n` 多版本 Catalog / 指定版本查询 | 不做，保持单版本原地升级 |
| 源码 ↔ Catalog 双向隐式同步 | 不做，导出/预加载单向 |
| 跨进程 `.zrun` 文件锁 | 未解决，需单实例约定 |
| 只读类对象数据策略 | 第一阶段只保护类定义，DML 行为不变 |
| `.zpak` 签名与密钥管理 | 目前支持 SHA-256 哈希校验，签名后置 |

代码入口索引见 [PROJECT-METADATA-DESIGN.md](PROJECT-METADATA-DESIGN.md) 第 7 节；SQL 命令全集见 [DB-ENGINE.md](DB-ENGINE.md)。
