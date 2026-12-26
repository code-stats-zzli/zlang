# Z 语言类加载器、类路径与项目工程化：完整设计方案与架构评估

> **状态：阶段 1–6 已按最小提交落地，并经 `ade67b6` / `f231422` 修正为「包路径唯一 + 三级优先级 + 双生命周期」模型**；`.zpak` 签名、历史栈治理仍属演进。已实现链路的图解与原理以 [CLASS-LOADING-AND-MUTATION.md](CLASS-LOADING-AND-MUTATION.md) 为准，事务与持久化见 [DB-ENGINE.md](DB-ENGINE.md)。本文保留原设计推演与目录结构/拆分评估；其中「项目覆盖依赖、全类路径一次性加载」等早期推演已被后续分层生命周期模型取代。

---

## 0. 结论摘要

**类加载器与类路径是第一基础，不能排在第二位。** 没有它，来源、只读、全量加载目录/压缩包、导出与打包都只能各写一套临时规则。

1. **真实缺口共 6 项，按依赖分层**：

| 层 | 缺口 | 现状 |
|---|---|---|
| 地基 | ① 类加载器与有序类路径 | 无 `ZClassLoader`；`ZbcLibrary` 是扁平 `Map`，`merge()` 直接 `putAll` 覆盖，`ZEngine.loadLibrary()` 替换式挂载 |
| 地基 | ② 指定全量加载项目（目录 / 压缩包） | `ZEngine.loadDirectory()` 只读 `.z`；`ZbcLibrary.loadDirectory()` 只读 `.zbc`；`.zpak` 只能解包，不能作为类路径条目直接加载 |
| 派生 | ③ 类所有权 / 来源元数据 | `ClassDef` 只有 `name/version/source/fields/methods` |
| 派生 | ④ 依赖不可修改 + 写入权限 | 标准库由内核锁保护；但依赖类无 `readonly` 标记，`loadLibrary()` 可整体替换，进入 `Catalog` 后无保护 |
| 派生 | ⑤ 启动全量加载与校验 | 按需 `publishSourceObjects()`，未加载类不在 `validateAll` 覆盖内 |
| 派生 | ⑥ 导出最新项目源码 / 项目打包分发 | 无 `EXPORT PROJECT`；已有 `.zpak` + `ZbcRepo`，但未与项目清单/元数据打通 |

2. **核心原则**：`ZClassLoader` 的 `ClasspathEntry` 是「来源与只读」的**真实来源**，`ClassDef` 的 `owner/origin/readonly` 是它在 SQL `Catalog` 中的**投影**；运行时 `Catalog` 是唯一真相源，源码是导入来源或导出产物；加载与校验全量、原子、失败不半写。

3. **目录结构不需要拆 Maven 模块或新建顶层包**；真正需要治理的是两套 SQL 栈并存与少数巨型类的职责拆分，且独立于本方案推进。

---

## 1. 事实核对：对输入设计的 5 处纠偏

### 1.1 标准库本来就是只读的，且不在 SQL `Catalog` 中

标准类库由 `ZbcLibrary.standard()` 从 classpath 加载 `/z/stdlib/stdlib.zbc`，经 `ZEngine.loadStandardLibrary()` → `EngineKernel.installLocked()` 安装进**内核锁定的类表**（`EngineKernel.java:90,95`、`ZEngine.java:138`）；`String` 等内置类更在内核 Builtin 层。`Catalog` 只存 SQL 建类与 `publishSourceObjects()` 注册的类。

实测（`z.jar --sql --fresh`）：

```text
ALTER CLASS String ADD FIELD x int DEFAULT 1;  → ERROR: 类不存在: String
CREATE CLASS String (x int DEFAULT 1);         → ERROR: TYPE 内置类 String 不可重定义
DROP CLASS String;                             → ERROR: 类不存在: String
```

因此「`ALTER/DROP/CREATE OR REPLACE` 一视同仁、标准库可被改掉」不成立。真正缺的是**依赖类的只读标记与保护**，以及**内核类表与 SQL Catalog 之间统一的来源/权限判定**。

### 1.2 打包不是从零开始

已有 `z.compiler.ZbcPackMain`（`pack / unpack / inspect`，ZIP 容器含 `.zbc` + `zlib.json`，解包校验 `..` 与绝对路径）与 `z.compiler.ZbcRepo`（`install / resolve` 本地版本仓库），并有 `ReflectionAndToolingTest.zpakAndRepoRoundTrip` 往返测试。缺口是**项目级 manifest、哈希/签名校验、`.zpak` 可直接作为类路径条目加载**。

### 1.3 `checkWritable` 的插入位置写反了

输入设计写「在 `SqlEngine.exec → dispatch` 之后、建事务副本之前」：实际建事务副本发生在 `BEGIN` 命令（`SqlEngine.java:676`），单条命令不建副本；放到 `dispatch` 之后 DDL 已经改了 `Catalog`。正确位置是 **`SqlEngine.exec()` 解析出 `SqlAst.Command` 之后、`dispatch()` 之前**（`SqlEngine.java:99-110`），此时尚未执行任何变更，可直接返回 `SqlResult.error`，不写 WAL、不污染活动事务。

### 1.4 导出目标应是 Z 源码树，而非 SQL DDL 脚本

`SchemaSource.renderClassDdl(def)` 产出 `CREATE OR REPLACE CLASS ...` + `ALTER ... ADD METHOD`，会丢失 `def.source` 原文；`ZHost.catalogSourcePrefix()` 只是把 `renderClass(def)` 拼到用户程序前的临时前缀。若以 DDL 作为导出格式，「导出再导入等价」做不到。统一导出格式应为 **`SchemaSource.renderClass(def)` 生成的可编译 `.z` 源码**（有 `def.source` 时优先保留原文），`renderClassDdl` 仅作为可选 SQL 脚本导出。

### 1.5 当前加载链路的真实形态（类路径缺口）

| 环节 | 现有实现 | 缺口 |
|---|---|---|
| 类库容器 | `ZbcLibrary`：`Map<String, Bytecode.ClassCode>` + `signatures()` + `ZbcManifest` | 扁平映射，**无来源归属、无优先级、无冲突检测** |
| 合并 | `ZbcLibrary.merge()` 逐个 `all.putAll()` | 后写静默覆盖先写，重复类名无告警 |
| 挂载 | `ZEngine.loadLibrary()` 单字段 `library = ...` | **替换式**，不能追加多个类路径条目，也不能只替换受控依赖 |
| 源码目录 | `ZEngine.loadDirectory(dir)` 递归 `.z` 合并为单个程序 | 与 `.zbc` 依赖是两条独立路径，无统一项目概念 |
| 库目录 | `ZbcLibrary.loadDirectory(dir)` 递归 `.zbc` + `zlib.json` 的 `deps` 相对路径 | 只支持相对路径依赖，无版本/哈希校验，无优先级 |
| 压缩包 | `ZbcPackMain.unpack()` 解到磁盘 | `.zpak` **不能直接作为类路径条目加载**，不支持项目 `.z` 源码压缩包 |

---

## 2. 当前目录结构与架构评估

### 2.1 代码规模实测

| 模块 / 包 | 文件数 | 行数 | 定位 |
|---|---:|---:|---|
| `zlang-core` 合计 | 146 | 27,097 | 内核 + 数据引擎 + 历史层 |
| `zlang-web` 合计 | 4 | 1,385 | HTTP 边界（`ZDemoService` 912 行） |
| `z.lang` + `z.lang.ast` | 9 | 5,959 | 语言前端（`Sema` 2283、`Parser` 1406） |
| `z.runtime` | 24 | 4,674 | 解释器 / GC / 原生注册表（`Interpreter` 1298、`NativeRegistry` 981） |
| `z.compiler` | 11 | 2,912 | 编译器 / ZBC3 / `ZbcLibrary` / `.zpak` / `ZbcRepo` |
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

- **优点**：分层边界清晰且由 AGENTS.md 固化；核心单 jar（759 KB，内嵌 stdlib）开箱即用；`z.db.data.*` 与语言内核只通过 `Parser + Sema + ObjectTable` 耦合。
- **主要结构负债**：① **两套 SQL 栈 + 两套 AST** 并存；② `z.db.*` 旧关系表与 `z.legacy.*` 合计约 6,300 行（占 core 23%）却不在主运行链路上；③ 巨型类职责过重（`Sema` 2283、`Parser` 1406、`Interpreter` 1298、`Compiler` 1165、`ZHost` 1053、`Vm` 889、`SqlEngine` 769）；④ **缺类加载器这一层**，导致源码目录、`.zbc` 库目录、`.zpak` 压缩包、内嵌标准库四种加载方式各自为政。

---

## 3. 代码是否需要拆分：明确结论与取舍

### 3.1 不建议做的事

| 方案 | 判断 | 理由 |
|---|---|---|
| 拆成更多 Maven 模块（如 `zlang-loader`、`zlang-project`） | **否** | 单 jar `z.jar` + 内嵌 stdlib 是发行优势；拆模块引入跨 jar 依赖与发布顺序成本，而本方案新增代码约 1,500~2,000 行 |
| 新建顶层包 `z.loader` / `z.project` / `z.policy` | **否** | 新能力全部围绕 `ZbcLibrary / EngineKernel / Catalog / SqlEngine / ZHost` 展开，顶层包会制造跨目录耦合，打破 AGENTS.md「跨目录只走 `api/`」约束 |
| 重构语言内核巨型类（`Sema/Parser/Interpreter/Compiler`） | **否** | 稳定内核，受 golden 与双模式一致性强约束；与本方案无直接关系 |

### 3.2 建议做的拆分（按优先级）

1. **新增类放既有包**：`ZClassLoader` / `Classpath` / `ClasspathEntry` / `ClassSource` 放 `z.compiler`（与 `ZbcLibrary`、`ZbcManifest`、`ZbcPackMain` 同包）；元数据放 `z.db.data.store`；权限、导出、预加载编排放 `z.db.data.engine` 与 `z.host`；新 SQL 命令放 `z.db.data.sql`。
2. **功能边界内的协作者拆分**：
   - `SqlEngine.java`（769 行，新功能主战场）拆出 `SqlTransaction / SqlDdl / SqlDml`，对外门面不变；
   - `ZHost.java`（1053 行）拆出 `ProjectLoader`（类路径 + 清单 + 全量预加载）与 `ProjectExporter`（导出编排）。
3. **独立任务：收敛历史栈**（与本方案解耦）：将 `z.db.*` 旧关系表栈与 `z.legacy.*` 标注归档、禁止新代码 import，视发布需要再决定是否移入独立 jar。

---

## 4. 完整设计方案

### 4.1 第一基础：`ZClassLoader` 与有序类路径

在 `z.compiler` 新增下列类型（不新建顶层包）：

```java
enum EntryKind { DIRECTORY, ARCHIVE, EMBEDDED }          // 目录 / ZIP 压缩包 / classpath 内嵌资源
enum Origin     { STDLIB, DEPENDENCY, USER }            // 来源分类

final class ClasspathEntry {
    String location;        // 路径或 "classpath:/z/stdlib/stdlib.zbc"
    EntryKind kind;
    Origin origin;
    boolean readonly;       // origin != USER 时强制 true
    String version;
    String hash;            // 内容哈希或清单哈希
}

final class ClassSource {
    String fullName;        // 全限定类名
    Origin origin;
    boolean readonly;
    String sourceHash;
    String source;          // .z 源码（若有）
    Bytecode.ClassCode code;// .zbc 字节码（若有）
    ClasspathEntry from;    // 来源条目，可追溯到目录/压缩包
}

final class Classpath {
    List<ClasspathEntry> entries;   // 有序，first-wins
    boolean failOnDuplicate;        // 默认 true：重复类名报冲突而非静默覆盖
}

final class ZClassLoader {
    LoadUnit loadAll(Classpath cp);         // 全量扫描、解析、冲突检测
    ClassSource resolve(String fullName);   // 按类路径顺序解析单个类
}
```

**类路径顺序与冲突规则**：

```text
1. PROJECT     (DIRECTORY | ARCHIVE, origin=USER,       readonly=false)
2. DEPENDENCY  (DIRECTORY | ARCHIVE, origin=DEPENDENCY, readonly=true, hash 校验)
3. STDLIB      (EMBEDDED,            origin=STDLIB,     readonly=true, 内核锁定)
```

解析按序 **first-wins**；`failOnDuplicate=true` 时同一全限定名出现在多个条目直接报冲突（携带双方 `location`），不再像 `ZbcLibrary.merge()` 那样静默 `putAll` 覆盖。项目源码优先于依赖，保证项目可覆盖依赖的同名类（而非反过来）。

**统一载体支持**：

| 载体 | 扫描内容 |
|---|---|
| `DIRECTORY` | 递归识别 `.z`、`.zbc`、`zlib.json`、`project.manifest`；复用 `ZEngine.loadDirectory` / `ZbcLibrary.loadDirectory` 的递归逻辑 |
| `ARCHIVE`（`.zpak` / `.zip`） | 以 ZIP 流读取，校验条目无 `..` 与绝对路径；可选解包到临时目录以复用目录扫描；含 `.z` / `.zbc` / `manifest.json` / `zlib.json`；复用 `ZbcPackMain` 的安全校验 |
| `EMBEDDED` | 读取 `classpath:/z/stdlib/stdlib.zbc` + `zlib.json`，沿用 `ZbcLibrary.standard()` |

**`LoadUnit` 输出**：一份统一的加载结果——全部源码文本 + 合并后的 `ZbcLibrary`（带来源元数据表）+ 类清单，供 `EngineKernel.installLocked(sources, library)` 与 `ZHost` 共同消费。这样源码目录、`.zbc` 依赖、`.zpak` 压缩包、内嵌标准库**第一次走同一条加载路径**。

**依赖不可修改**：`origin != USER` 的条目在 `ClassLoader` 层即标记 `readonly=true`；内核类表中的依赖类不允许运行时替换（`ZEngine.loadLibrary()` 的替换式语义收敛为受控入口）；标准库继续由 `EngineKernel.installLocked()` 锁定。受控升级走显式流程：校验新包哈希/清单 → 临时构建 `LoadUnit` → 全量 `Parser + Sema` → 原子替换内核类表并更新 `sourceHash`，失败则原包不变。

### 4.2 元数据的正确归属：`ClasspathEntry` 是源，`ClassDef` 是投影

在 `ClassDef`（`ClassDef.java`）追加 5 个字段：

| 字段 | 类型 | 默认 | 含义 |
|---|---|---|---|
| `owner` | `String` | `""` | 程序/模块标识，如 `"myapp"` / `"session-123"` |
| `module` | `String` | `""` | 模块路径，如 `"myapp.user"` |
| `origin` | `enum Origin` | `USER` | 由 `ClassSource.origin` 投影 |
| `readonly` | `boolean` | `false` | 由 `ClassSource.readonly` 投影；`DEPENDENCY/STDLIB` 强制 `true` |
| `sourceHash` | `String` | `null` | 由 `ClassSource.sourceHash` 投影 |

**兼容规则**：`ClassDef.fromJson()` 读取旧 `.zclass` 时缺字段补上述默认值；`toJson()` 始终写出新字段，旧 `.zrun` 可直接打开。

**关键调整**：元数据不是手填在 `ClassDef` 上，而是 `ZClassLoader` 从 `ClasspathEntry` 派生，再投影到内核类表与 SQL `Catalog`。因此不存在「只在 SQL 层拦、内核层可绕过」的问题。不引入独立 `CatalogPolicy` 策略表（避免状态漂移）；`Catalog` 增加 `putUser / putDependency` 语义化写入口，禁止任意调用方绕过 origin 标记。

### 4.3 指定全量加载项目（目录 / 压缩包）

入口：`ZHost.startProject(ClasspathSpec spec)` 与 CLI `--project <dir|archive> [--lib <dir|archive>...]`。

```text
构建有序 Classpath：
  PROJECT     ← spec.project（目录或 .zpak/.zip，origin=USER）
  DEPENDENCY  ← spec.libraries（目录或 .zpak/.zip，origin=DEPENDENCY, readonly=true, hash 校验）
  STDLIB      ← EMBEDDED（origin=STDLIB, readonly=true）
  ↓
ZClassLoader.loadAll(cp)
  ├─ 展开目录 / ZIP（校验路径穿越、清单、minZbcVersion、natives、hash）
  ├─ 重复类名冲突检测（默认 fail-fast，报告两个来源条目）
  └─ 产出 LoadUnit（源码 + .zbc + 元数据）
  ↓
EngineKernel.installLocked(LoadUnit)   // 全量 Parser + Sema，失败拒绝启动
  ↓
ZHost.publishSourceObjects(LoadUnit, owner)  // 注册 USER 类进 Catalog，带 origin/readonly
  ↓
SqlEngine.validateAll(cat)             // 全 Catalog 再校验一次
  ↓
全部成功才提交；任一失败拒绝启动、不改 .zrun、不留半套状态
```

**保证边界**：项目自有类与依赖类从「按需加载才校验」变为「启动时全部校验」；未列在类路径中的源码文件不覆盖；与现有 `ZHost.loadSourceDirectory` / 编辑器运行模式保持兼容，不强制所有入口走 `startProject`。

### 4.4 权限层：双入口 `checkWritable` 与只读兜底

**SQL 入口**：`SqlEngine.exec()` 解析出 `cmd` 后、`dispatch()` 前（`SqlEngine.java:99-110`）：

```text
checkWritable(cmd, activeCatalog())
  ├─ 仅针对 DROP CLASS / ALTER CLASS / CREATE OR REPLACE CLASS
  ├─ 目标类不存在 → 交给原语义处理（CREATE 可建，ALTER/DROP 报「类不存在」）
  ├─ 目标类 readonly == true → 拒绝："类 X 为只读（origin=DEPENDENCY/STDLIB）"
  ├─ 类名命中保留前缀 z.std.* → 拒绝："保留命名空间 z.std.* 不可用于用户类"
  └─ 否则放行
```

失败直接返回 `SqlResult.error`，不写 WAL、不改变活动事务、不调用 `persist()`；`CREATE OR REPLACE` 不能借「替换」绕过只读；不限制读取、继承、调用只读类（全量 `validateAll` 仍保证引用一致）。

**内核入口**：`ZClassLoader` 与 `ZEngine.loadLibrary()` 对 `origin != USER` 的条目拒绝运行时替换；标准库继续由 `EngineKernel.installLocked()` 保护；内置类由 `Sema` 的「内置类不可重定义」兜底。

**对象数据策略**：第一阶段 `readonly` 只限制类定义修改，DML 行为不变；标准库对象由内核管理，不在 `Catalog`。是否需要 `readonlyObjects` 列为开放问题。

### 4.5 导出层：`EXPORT PROJECT`

命令：`EXPORT PROJECT TO <dir> [INCLUDE DATA] [OVERWRITE]`；宿主 API：`ZHost.exportProject(Path dest, ExportOptions)`。

```text
[EXPORT PROJECT]
  ├─ 遍历 activeCatalog()
  │   ├─ 默认过滤 origin == USER（STDLIB/DEPENDENCY 不导，可由选项显式包含）
  │   ├─ 类定义渲染：优先保留 def.source，否则 SchemaSource.renderClass(def)
  │   └─ 可选导出对象数据：data/objects.zdata（$ref 保留 OID）
  ├─ 生成 project.manifest：name/owner/classes/version/sourceHash/dependencies/exportedAt
  ├─ 写临时目录（classes/<类名>.z、project.manifest、可选 data/）
  ├─ 对导出源码跑 Parser + Sema 全量校验
  │   └─ 失败 → 删除临时目录，不触碰目标
  └─ 成功 → 目标不存在则 rename；存在且无 OVERWRITE 则报错，有则备份后原子替换
```

**单向产物**：Catalog 是真相源；SQL 改类只改 `.zrun`，不自动回写 `.z`；导出是显式动作。往返测试：导出 → 新目录用 `startProject` 导入 → 比对类数、字段、方法 descriptor 与 version。

### 4.6 打包层：整合已有 `.zpak`

不新设计 `.zpkg` 格式，扩展 `ZbcPackMain` 的 ZIP 容器：

```text
myapp.zpak (zip)
  ├─ project.manifest // name/version/owner/classes/dependencies/sourceHash
  ├─ zlib.json        // 兼容既有类库清单（minZbcVersion / natives / deps）
  ├─ classes/**/*.z   // 项目源码（可选）
  ├─ classes/**/*.zbc // 一类一文件，仍是打包内类单元
  └─ SIGNATURE        // 可选，初期仅哈希校验，签名后置
```

该压缩包直接作为 `ZClassLoader` 的 `ARCHIVE` 类路径条目加载，无需先解包到项目目录。`ZbcRepo` 负责本地版本仓库解析与哈希锁定；签名算法与密钥管理后置。

---

## 5. 落地顺序、最小提交边界与测试矩阵

| 阶段 | 边界 | 主要改动 | 定向测试 |
|---|---|---|---|
| 1 | `z.compiler` | `Classpath / ClasspathEntry / ClassSource / ZClassLoader / LoadUnit`，支持目录与 ZIP，冲突检测与来源元数据 | 目录/压缩包加载、重复类名冲突、路径穿越拒绝、`.zpak` 直接加载、标准库来源标记 |
| 2 | `z.db.data.store` | `ClassDef` 5 字段 + JSON 兼容 + `Catalog.putUser/putDependency` | 旧 `.zclass` 缺字段补默认、往返序列化 |
| 3 | `z.db.data.engine` | `SqlEngine` 协作者拆分（纯机械，行为不变） | 现有 `SqlEngineTest` / `ReplaceMethodTest` 全绿 |
| 4 | `z.db.data.engine` | `checkWritable` + 保留前缀 + 依赖只读拒绝 | ALTER/DROP/CREATE OR REPLACE 拒绝、不写 WAL、不污染事务、内核 `loadLibrary` 只读拒绝 |
| 5 | `z.host` + `z.compiler` | `startProject(ClasspathSpec)`、全量加载目录/压缩包 + `validateAll` | 清单缺失/哈希不符/校验失败拒绝启动、成功时全量覆盖、目录与压缩包结果等价 |
| 6 | `z.db.data.sql` + `engine` + `host` | `EXPORT PROJECT` 解析与导出编排 | 往返一致、`Parser+Sema` 失败不覆盖、覆盖策略、原子替换 |
| 7 | `z.compiler` + `z.host` | `.zpak` / `ZbcRepo` 与项目 manifest 对齐 | 扩展 `ReflectionAndToolingTest.zpakAndRepoRoundTrip` |

每阶段一次最小提交，必跑 `./mvnw clean verify`；涉及语言/字节码补双模式一致性测试，golden 期望值不可为过关而改。

### 落地状态对照

| 阶段 | 状态 | 实际实现 / 差异 |
|---|---|---|
| 1 `ZClassLoader` | ✅ `abcb7f8` | `Classpath / ClasspathEntry / ClassSource / LoadUnit / ZClassLoader`；目录/ZIP/内嵌统一加载，哈希与冲突检测 |
| 2 `ClassDef` 元数据 | ✅ `87bb3de` | 5 字段 + JSON 兼容 + `Catalog.putUser/putDependency`；`Origin` 定义在 `ClassDef` 内，避免 `store` 依赖 `compiler` |
| 3 `SqlEngine` 协作者拆分 | ⏸ 暂缓 | 改动最小优先，未做机械拆分；`checkWritable` 已落地 |
| 4 `checkWritable` | ✅ `87bb3de` | 插在 `SqlEngine.exec()` 解析后、`dispatch()` 前；保留前缀 + `readonly` 拒绝，不写 WAL |
| 5 `startProject` 全量加载 | ✅ `3732059` | `ZHost.startProject(ClasspathSpec)` + CLI `--project/--lib`；无 main 时补空 main；含依赖哈希校验 |
| 6 `EXPORT PROJECT` | ✅ `3732059` | `ProjectExporter` + SQL 命令；`Parser + Sema` 校验后原子替换，默认只导 USER 类 |
| 7 `.zpak` 与清单整合 | ⏸ 部分 | `.zpak` 已可直接作为类路径条目；`project.manifest` 可解析；签名与仓库联动后置 |
| 8 分层生命周期修正 | ✅ `ade67b6` / `f231422` | `STDLIB > EXTENSION > APP` 按包路径唯一占位；`loadProject` 全量加载 app 常驻可改，`ClassIndex` + `DependencyCache` 运行时按需解析与卸载；`Vm.rootSource` + `ObjectHeap.adopt` 统一对象 GC；SQL 改类后 `syncEngineView` 同步执行视图 |

全量验证：`./mvnw clean verify` → BUILD SUCCESS（core 213 + web 34 = 247 tests，0 failures/errors，1 skipped）。

---

## 6. 风险、明确不做的事与开放问题

| 项 | 处理 |
|---|---|
| `VERSION n` / 多版本 Catalog | **不做**：所有权与来源是附加元数据，不改变 `Catalog = Map<String, ClassDef>` 单版本原地升级 |
| 源码 ↔ Catalog 双向隐式同步 | **不做**：运行时以 Catalog 为准，源码是导入来源或导出产物 |
| 跨进程 `.zrun` 无文件锁 | 本文不解决；加载与导出不提供跨进程互斥，仍需目录锁或单实例约定 |
| 类路径冲突策略 | 默认 fail-fast；是否允许项目显式覆盖依赖同名类由 `failOnDuplicate=false` 控制，并写入加载报告 |
| 预加载内存膨胀 | 无类卸载机制；大项目需模块级懒加载或 `classLimit` 上限，列为阶段 5 的开放问题 |
| 导出 `version` 冲突 | 导出带 version 元数据仅作提示，导入按覆盖/报错策略处理 |
| 只读类对象数据能否改 | 第一阶段只限制类定义；对象数据策略单独讨论 |
| 权限绕过 | 内核类表、SQL `Catalog`、`.zbc` 加载、`.zpak` 解包全部统一走 `ClassSource.origin/readonly` 判定 |
| 历史栈治理 | 独立任务，不与本方案混做 |

---

## 7. 关键文件索引

| 文件 | 与本方案的关系 |
|---|---|
| `z/compiler/ZbcLibrary.java` / `ZbcManifest.java` | 现有扁平类库容器与清单，升级为 `ZClassLoader` 的载体 |
| `z/compiler/ZbcPackMain.java` / `ZbcRepo.java` | 已有 `.zpak` 与本地仓库，扩展为项目级压缩包类路径 |
| `z/compiler/Zbc3.java` | ZBC3 单类/库包读写，由 `ZClassLoader` 复用 |
| `z/engine/EngineKernel.java` / `ZEngine.java` | 内核锁定类表与 `loadLibrary / loadDirectory`，接入 `LoadUnit` |
| `z/db/data/store/ClassDef.java` / `Catalog.java` | 元数据投影字段与语义化写入口 |
| `z/db/data/engine/SqlEngine.java` | `exec` 权限插入点、DDL/DML/事务协作者拆分 |
| `z/db/data/engine/SchemaSource.java` | 导出渲染与全量 `Parser + Sema` 校验 |
| `z/db/data/sql/SqlParser.java` / `SqlAst.java` | `EXPORT PROJECT` 命令解析 |
| `z/host/ZHost.java` | `publishSourceObjects`、`startProject`、`exportProject` 门面 |
| `z/db/ZdbDataEngine.java` | 两套 SQL 栈并存的门面，结构评估依据 |
