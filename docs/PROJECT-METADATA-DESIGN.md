# Z 语言项目元数据与工程化：完整设计方案与架构评估

> **状态：设计建议，尚未实现。** 本文基于 `v0.9.0-beta` 源码逐项核对，回应「类所有权元数据 / 标准库只读 / 启动全量预加载 / 导出项目源码 / 项目级打包」五项缺口，并给出对当前目录结构、架构与是否需要拆分的独立评估。当前已实现能力仍以 [DB-ENGINE.md](DB-ENGINE.md)、[Z-STORAGE-ARCHITECTURE.md](Z-STORAGE-ARCHITECTURE.md)、[PROJECT-STRUCTURE.md](PROJECT-STRUCTURE.md) 为准。

---

## 0. 结论摘要

1. **五项缺口的真实程度并不相同**：「所有权/来源元数据」「全量预加载」「导出源码」是真缺口；「标准库不可修改」已由内核类表隐式实现；「项目级打包」已有 `.zpak` + `ZbcRepo` 基础，缺的是与项目生命周期的整合。
2. **目录结构不需要再拆出新的 Maven 模块或顶层包**；真正需要治理的是**两套 SQL 栈并存**（`z.db.data.*` 与旧 `z.db.*`）以及少数巨型类的职责拆分，且应与新功能解耦、独立推进。
3. **落地顺序**：元数据 → 写入权限 → 导出 → 预加载 → 打包整合。每一步都保持 `Catalog = Map<String, ClassDef>` 单版本、单向真相源、失败不半写、默认只读。

---

## 1. 事实核对：对输入设计的 4 处纠偏

设计讨论中有 4 个前提与当前实现不符，若不先校准会导致方案走偏。

### 1.1 标准库已经是只读的，且根本不在 SQL `Catalog` 中

标准类库由 `ZbcLibrary.standard()` 从 classpath 加载 `/z/stdlib/stdlib.zbc`，经 `ZEngine.loadStandardLibrary()` → `EngineKernel.installLocked()` 安装进**内核锁定的类表**（`EngineKernel.java:90,95`、`ZEngine.java:138`）；`String` 等内置类更在内核 Builtin 层。`Catalog` 只存 SQL 建类与 `publishSourceObjects()` 注册的类。

实测（`z.jar --sql --fresh`）：

```text
ALTER CLASS String ADD FIELD x int DEFAULT 1;  → ERROR: 类不存在: String
CREATE CLASS String (x int DEFAULT 1);         → ERROR: TYPE 内置类 String 不可重定义
DROP CLASS String;                             → ERROR: 类不存在: String
```

因此「`ALTER/DROP/CREATE OR REPLACE` 一视同仁、标准库可被改掉」**不成立**。真正需要 `checkWritable` 保护的是**已经进入 `Catalog` 的非用户类**（例如从依赖 `.zbc` / 源码导入并注册的类，以及自迭代程序中标记为受控的类）。标准库保护应继续由「内核锁 + `Sema` 内置类检查」承担，SQL 层补一个友好报错与保留前缀即可。

### 1.2 打包分发不是从零开始

已有 `z.compiler.ZbcPackMain`（`pack / unpack / inspect`，ZIP 容器含 `.zbc` + `zlib.json`，解包校验 `..` 与绝对路径）与 `z.compiler.ZbcRepo`（`install / resolve` 本地版本仓库），并有 `ReflectionAndToolingTest.zpakAndRepoRoundTrip` 往返测试。缺口是**项目级 manifest + 哈希/签名校验 + 与所有权/预加载/导出打通**，而不是重新发明 `.zpkg` 格式。

### 1.3 `checkWritable` 的插入位置写反了

输入设计写「在 `SqlEngine.exec → dispatch` 之后、建事务副本之前」：实际建事务副本发生在 `BEGIN` 命令（`SqlEngine.java:676`），单条命令不建副本；而放到 `dispatch` 之后，DDL 已经改了 `Catalog`。正确位置是 **`SqlEngine.exec()` 解析出 `SqlAst.Command` 之后、`dispatch()` 之前**（`SqlEngine.java:99-110`），此时尚未执行任何变更，可直接返回 `SqlResult.error`，不写 WAL、不污染活动事务。

### 1.4 导出目标应是 Z 源码树，而非 SQL DDL 脚本

`SchemaSource.renderClassDdl(def)` 产出的是 `CREATE OR REPLACE CLASS ...` + `ALTER ... ADD METHOD` 脚本，会丢失 `def.source` 原文；`ZHost.catalogSourcePrefix()` 只是把 `renderClass(def)` 拼到用户程序前的临时前缀。若以 DDL 作为导出格式，「导出再导入等价」做不到。统一导出格式应为 **`SchemaSource.renderClass(def)` 生成的可编译 `.z` 源码**（有 `def.source` 时优先保留原文），`renderClassDdl` 仅作为可选 SQL 脚本导出。

---

## 2. 当前目录结构与架构评估

### 2.1 代码规模实测

| 模块 / 包 | 文件数 | 行数 | 定位 |
|---|---:|---:|---|
| `zlang-core` 合计 | 146 | 27,097 | 内核 + 数据引擎 + 历史层 |
| `zlang-web` 合计 | 4 | 1,385 | HTTP 边界（`ZDemoService` 912 行） |
| `z.lang` + `z.lang.ast` | 9 | 5,959 | 语言前端（`Sema` 2283、`Parser` 1406） |
| `z.runtime` | 24 | 4,674 | 解释器 / GC / 原生注册表（`Interpreter` 1298、`NativeRegistry` 981） |
| `z.compiler` | 11 | 2,912 | 编译器 / ZBC3 / `.zpak` / `ZbcRepo` |
| `z.vm` | 2 | 981 | 字节码 VM（`Vm` 889） |
| `z.engine` + `z.engine.api` | 7 | 1,050 | 引擎整合与 `ReplSession` |
| `z.host` | 2 | 1,133 | 宿主编排（`ZHost` 1053） |
| `z.shell` | 4 | 446 | 交互 shell 编排 |
| **`z.db.data.*`（当前数据引擎）** | **18** | **2,922** | `engine` 1040 + `sql` 955 + `store` 927 |
| `z.db.*`（旧关系表栈，非 `data`） | 约 45 | 约 4,800 | `sql.*`、`index`、`txn`、`lock`、`jdbc`、`api`、`common`、`engine`、`cli` |
| `z.legacy.*` | 18 | 1,502 | 归档 v1 前端，仅历史单测 |

### 2.2 依赖边界实测

`z.db.data.*` 的全部外部 import 仅 `z.lang.Parser / Sema / ZType / Ast`、`z.runtime.Interpreter / ObjectTable / Values / ZObject / ZString` 与自身三层，**完全不依赖旧 `z.db.*`、`z.engine`、`z.host`、`z.web`**。两套 SQL 栈由 `z.db.ZdbDataEngine` 门面组合：`dataSql()` 走对象数据面板 `.zrun`，`tableSql()` 走纯内存关系表，状态各自独立（`ZdbDataEngine.java:16-45`）。

### 2.3 架构判断

- **优点**：分层边界清晰且由 AGENTS.md 固化；核心单 jar（759 KB，内嵌 stdlib）开箱即用；`z.db.data.*` 与语言内核只通过 `Parser + Sema + ObjectTable` 耦合，未出现循环依赖。
- **主要结构负债**：
  1. **两套 SQL 栈 + 两套 AST** 并存（Z SQL 的 `SqlAst` 与 zdb 关系表的 `z.db.sql.ast.*`），新功能开发者容易误入旧栈；
  2. `z.legacy.*` 与 `z.db.*` 旧关系表代码合计约 6,300 行，占 core 的 23%，却不在主运行链路上；
  3. 少数巨型类职责过重：`Sema.java` 2283 行、`Parser.java` 1406、`Interpreter.java` 1298、`Compiler.java` 1165、`ZHost.java` 1053、`Vm.java` 889、`SqlEngine.java` 769。

---

## 3. 代码是否需要拆分：明确结论与取舍

### 3.1 不建议做的事

| 方案 | 判断 | 理由 |
|---|---|---|
| 拆成更多 Maven 模块（如 `zlang-project`、`zlang-db`） | **否** | 单 jar `z.jar` 与内嵌 stdlib 是发行优势；拆模块会引入跨 jar 依赖管理、发布顺序与 Java 8 兼容成本，而新功能仅约 1,000~1,500 行 |
| 新建顶层包 `z.project` / `z.policy` | **否** | 新能力全部围绕 `Catalog / ClassDef / SqlEngine / ZHost` 展开，放顶层包会制造跨目录依赖打破 AGENTS.md 的「跨目录只走 `api/`」约束 |
| 现在就重构语言内核巨型类（`Sema/Parser/Interpreter/Compiler`） | **否** | 属于稳定内核，受 golden 与双模式一致性强约束；与本次五项能力无直接关系，收益低、风险高 |

### 3.2 建议做的拆分（按优先级）

1. **功能边界内的协作者拆分，而非包拆分**：
   - `SqlEngine.java`（769 行，接下来要加权限、导出、预加载的主战场）按职责拆出 `SqlTransaction`（BEGIN/COMMIT/ROLLBACK/CHECKPOINT）、`SqlDdl`（DDL + 探针校验 + `validateAll`）、`SqlDml`（INSERT/SELECT/UPDATE/DELETE/CALL/RUN），仍留在 `z.db.data.engine`，对外门面 `SqlEngine` 不变；
   - `ZHost.java`（1053 行）拆出 `ProjectManifestLoader`（清单读取、依赖与项目类预加载）与 `ProjectExporter`（导出编排），`ZHost` 保留门面与 `lock`。
2. **独立任务：收敛历史栈**（与五项能力完全解耦）：
   - 将 `z.db.*` 旧关系表栈与 `z.legacy.*` 明确标注为 deprecated/归档，禁止新代码 import；
   - 视发布需要再决定是否移到独立 Maven 模块或独立 jar；**不在本次五项能力中顺带做**。
3. **保留 `z.db.data` 三层不动**：`sql`（解析）→ `engine`（编排）→ `store`（结构与持久化）的分层已经匹配新能力，元数据进 `store`、权限/导出/预加载进 `engine`、新命令进 `sql`。

---

## 4. 完整设计方案

### 4.1 基础层：`ClassDef` 所有权与来源元数据

在 `ClassDef`（`ClassDef.java`）追加 5 个字段：

| 字段 | 类型 | 默认 | 含义 |
|---|---|---|---|
| `owner` | `String` | `""` | 程序/模块标识，如 `"myapp"` / `"session-123"` |
| `module` | `String` | `""` | 模块路径，如 `"myapp.user"` |
| `origin` | `enum Origin { USER, STDLIB, DEPENDENCY }` | `USER` | 来源分类 |
| `readonly` | `boolean` | `false` | 类定义是否禁止 SQL 修改 |
| `sourceHash` | `String` | `null` | 源码/定义哈希，用于导出校验与防篡改 |

**兼容规则**：`ClassDef.fromJson()` 读取旧 `.zclass` 时缺字段一律补上述默认值；`toJson()` 始终写出新字段。旧 `.zrun` 目录可直接打开，无需迁移脚本。

**真相源与策略**：`Catalog` 仍是 `Map<String, ClassDef>` 单版本；不引入独立 `CatalogPolicy` 策略表（避免与 `ClassDef` 状态漂移）。在 `Catalog` 增加语义化写入口 `putUser / putDependency`，避免任意调用方绕过 origin 标记；`STDLIB` 仍留在内核类表，不进入 `Catalog`，仅保留 `Origin.STDLIB` 枚举值供清单与元数据统一表达。

**约束**：`origin` 与 `readonly` 由加载入口决定，SQL `CREATE CLASS` 不能指定；`readonly=true` 的类在 `version+1` 规则上不变，只是禁止普通 SQL 写入。

### 4.2 权限层：`checkWritable` 与只读策略

**插入点**：`SqlEngine.exec()` 中 `SqlParser.parseOne()` 之后、`dispatch()` 之前：

```text
checkWritable(cmd, activeCatalog())
  ├─ 仅针对 DROP CLASS / ALTER CLASS / CREATE OR REPLACE CLASS
  ├─ 目标类不存在 → 交给原语义处理（CREATE 可建，ALTER/DROP 报「类不存在」）
  ├─ 目标类 readonly == true → 拒绝："类 X 为只读（origin=DEPENDENCY）"
  ├─ 类名命中保留前缀 z.std.* → 拒绝："保留命名空间 z.std.* 不可用于用户类"
  └─ 否则放行
```

**关键性质**：
- 只读检查失败直接返回 `SqlResult.error`，**不写 WAL、不改变活动事务、不调用 `persist()`**；
- `CREATE OR REPLACE` 不能借「替换」绕过只读；
- 不限制读取、继承、调用只读类（内核/全量 `validateAll` 仍保证引用一致）；
- **对象数据与类定义权限分离**：第一阶段 `readonly` 只限制类定义修改，DML 行为不变；标准库对象由内核管理，不在此策略范围。是否需要 `readonlyObjects` 开关列为开放问题。

**标准库受控升级**：普通 SQL 不动标准库；升级走显式 CLI/宿主流程（校验 `.zpak` 哈希/签名 → 临时安装 → `validateAll` → 原子替换内核类表），与 `ZbcPackMain` / `ZbcRepo` 对齐，不新增 `UPGRADE DEPENDENCY` SQL 语法（避免 SQL 层出现与内核类表交互的特殊通道）。

### 4.3 导出层：`EXPORT PROJECT`

**命令与 API**：`EXPORT PROJECT TO <dir> [INCLUDE DATA] [OVERWRITE]`；宿主调用 `ZHost.exportProject(Path dest, ExportOptions)`。

**流程**：

```text
[EXPORT PROJECT]
  ├─ 遍历 activeCatalog()
  │   ├─ 默认过滤 origin == USER（STDLIB/DEPENDENCY 不导，可由选项显式包含）
  │   ├─ 类定义渲染：优先保留 def.source，否则 SchemaSource.renderClass(def)
  │   └─ 可选导出对象数据：data/objects.zdata（$ref 保留 OID）
  ├─ 生成 project.manifest：name/owner/classes/version/sourceHash/exportedAt
  ├─ 写临时目录（classes/<类名>.z、project.manifest、可选 data/）
  ├─ 对导出源码跑 Parser + Sema 全量校验
  │   └─ 失败 → 删除临时目录，不触碰目标
  └─ 成功 → 目标目录不存在则 rename；存在且无 OVERWRITE 则报错，有则备份后原子替换
```

**设计要点**：
- **单向产物**：Catalog 是真相源；SQL 改类只改 `.zrun`，不自动回写 `.z`；导出是显式动作；
- **往返一致**：导出 → 新目录导入 → 比对类数、字段、方法 descriptor 与 version；
- **版本处理**：导出文件带 version 注释/manifest 元数据，导入时检测到 Catalog 已有更高 version 只做冲突提示，不强制版本号；
- **自迭代闭环**：程序改类 → 显式 `EXPORT PROJECT` → 下次启动从导出源码加载，真相源始终唯一。

### 4.4 预加载层：`project.manifest` + 启动全量校验

`project.manifest`（JSON）：

```json
{
  "name": "myapp",
  "owner": "myapp",
  "classes": ["myapp.user.User", "myapp.user.Order"],
  "dependencies": [
    {"name": "z.std", "origin": "STDLIB", "version": "3.5.0", "hash": "..."},
    {"name": "acme.util", "origin": "DEPENDENCY", "version": "2.1", "hash": "..."}
  ]
}
```

启动流程（`ZHost.startProject(Path manifestPath)`）：

```text
读 project.manifest
  → 标准库已由 EngineKernel.installLocked 锁定（校验版本/hash）
  → 按 dependencies 加载 .zpak/.zbc → 校验 hash → origin=DEPENDENCY, readonly=true
  → 扫描 classes 对应项目 .z → 复用 publishSourceObjects() 注册入 Catalog（origin=USER）
  → 全量 validateAll（全 Catalog 渲染 → Parser + Sema）
      失败 → 拒绝启动，不进入服务状态、不改 .zrun
  → 启动完成
```

**保证边界变化**：项目自有类与依赖类从「按需加载才校验」变为「启动时全部校验」；manifest 未列的源码文件不覆盖；`ZHost` 现有 `loadSourceDirectory` / 编辑器运行模式保持兼容，不强制所有入口走 manifest。

**关键约束**：预加载复用现有 `publishSourceObjects()` 与 `validateAll()`，不新造第二套校验；原子性用「临时目录 + 校验通过后再安装」，失败不留半套状态。

### 4.5 打包层：整合已有 `.zpak`

不新设计 `.zpkg` 格式，复用 `ZbcPackMain` 的 ZIP 容器：

```text
myapp.zpak (zip)
  ├─ manifest.json    // name/version/owner/dependencies/sourceHash（兼容 zlib.json）
  ├─ classes/**/*.zbc // 一类一文件，仍是打包内类单元
  └─ SIGNATURE        // 可选，初期仅哈希校验，签名后置
```

加载时解包到临时目录 → 校验 `..`/绝对路径与 manifest 哈希 → 按 `origin=DEPENDENCY, readonly=true` 注册。依赖解析、版本冲突与签名密钥管理留待分发需求明确后再做。

---

## 5. 落地顺序、最小提交边界与测试矩阵

| 阶段 | 边界 | 主要改动 | 定向测试 |
|---|---|---|---|
| 1 | `z.db.data.store` | `ClassDef` 5 字段 + JSON 兼容 + `Catalog.putUser/putDependency` | 旧 `.zclass` 缺字段补默认、往返序列化 |
| 2a | `z.db.data.engine` | `SqlEngine` 协作者拆分（纯机械，行为不变） | 现有 `SqlEngineTest` / `ReplaceMethodTest` 全绿 |
| 2b | `z.db.data.engine` | `checkWritable` + 保留前缀 + 只读拒绝 | ALTER/DROP/CREATE OR REPLACE 拒绝、不写 WAL、不污染事务、内置类报错文案 |
| 3 | `z.db.data.sql` + `engine` + `host` | `EXPORT PROJECT` 解析与导出编排 | 往返一致、`Parser+Sema` 失败不覆盖、覆盖策略、原子替换 |
| 4 | `z.host` + `store` | manifest 读取、`ZHost.startProject`、origin 写入 | manifest 缺失/哈希不符/校验失败拒绝启动、成功时全量覆盖 |
| 5 | `z.compiler` + `z.host` | `.zpak` 与项目 manifest 对齐、依赖只读注册 | 扩展 `ReflectionAndToolingTest.zpakAndRepoRoundTrip` |

每阶段一次最小提交，必跑 `./mvnw clean verify`；涉及语言/字节码补双模式一致性测试，golden 期望值不可为过关而改。

---

## 6. 风险、明确不做的事与开放问题

| 项 | 处理 |
|---|---|
| `VERSION n` / 多版本 Catalog | **不做**：所有权与来源是附加元数据，不改变单版本原地升级 |
| 源码 ↔ Catalog 双向隐式同步 | **不做**：运行时以 Catalog 为准，源码是导入来源或导出产物 |
| 跨进程 `.zrun` 无文件锁 | 本文不解决；预加载与导出不提供跨进程互斥，仍需目录锁或单实例约定 |
| 预加载内存膨胀 | 无类卸载机制；大项目需模块级懒加载或 `classLimit` 上限，列为阶段 4 的开放问题 |
| 导出 `version` 冲突 | 导出带 version 元数据仅作提示，导入按覆盖/报错策略处理 |
| 只读类对象数据能否改 | 第一阶段只限制类定义；对象数据策略单独讨论 |
| 权限绕过 | 不只拦 SQL：`publishSourceObjects()`、`.zbc` 加载、`.zpak` 解包必须走同一 `origin/readonly` 判定 |
| 历史栈治理 | 独立任务，不与五项能力混做 |

---

## 7. 关键文件索引

| 文件 | 与本方案的关系 |
|---|---|
| `z/db/data/store/ClassDef.java` / `Catalog.java` | 元数据字段与语义化写入口 |
| `z/db/data/engine/SqlEngine.java` | `exec` 权限插入点、DDL/DML/事务协作者拆分 |
| `z/db/data/engine/SchemaSource.java` | 导出渲染与全量 `Parser + Sema` 校验 |
| `z/db/data/sql/SqlParser.java` / `SqlAst.java` | `EXPORT PROJECT` 命令解析 |
| `z/host/ZHost.java` | `publishSourceObjects`、预加载编排、`exportProject` 门面 |
| `z/engine/EngineKernel.java` / `ZEngine.java` | 标准库锁定类表，只读现状的事实来源 |
| `z/compiler/ZbcPackMain.java` / `ZbcRepo.java` | 已有 `.zpak` 与本地版本仓库，打包整合基础 |
| `z/db/ZdbDataEngine.java` | 两套 SQL 栈并存的门面，结构评估依据 |
