# Z 语言原理与完整类结构架构（人能看懂版）

> 本文回答一个问题：**从输入一段程序或一条 SQL，到最终执行、改类、事务提交与持久化，中间到底经过哪些类、每层由谁承载、每个类有哪些关键属性？**
> 所有类名与字段名均取自 `zlang-core/src/main/java/z/` 的真实源码，不是设计推演。

---

## 0. 一句话本质

**Z 语言（事务型静态语言，TSL）的本质是：让「代码」和「对象」共用同一套类型系统与同一张对象表，并把「改代码」变成一条可静态校验、可事务回滚、可重放日志的 SQL 命令。**

支撑这一点的只有三个不变量：

| 不变量 | 落点 | 凭什么成立 |
|---|---|---|
| **一条前端**：SQL 改的类必须过 Z 的类型检查器 | `SchemaSource.renderClass` → `Parser.parse` → `Sema.check` | Catalog 中的 `ClassDef` 先渲染回 Z 源码，再交给同一 `Parser + Sema`，不是另写一套 SQL 语义 |
| **一张对象表**：SQL 的 `INSERT` 与 Z 的 `new` 创建的是同一种对象 | `ObjectStore implements ObjectTable`，`ZEngine.withStore(out, sql::store)` | 解释器与 SQL 引擎共享同一 `ObjectTable` 提供者；`ZObject.oid` 是全局唯一身份 |
| **一份快照事务**：代码与对象一起提交或一起退回 | `SqlEngine.begin/commit/rollback` + `Catalog.copy()` + `ObjectStore.copy()` | `BEGIN` 深拷贝 `txCatalog / txStore`；`COMMIT` 全量校验后写 WAL 再原子换引用；`ROLLBACK` 直接丢弃副本 |

---

## 1. 总分层架构图（从输入到落地）

```mermaid
flowchart TD
    subgraph L0["L0 入口与宿主层"]
        A1["Launcher / SourceMain / z.sql.Main"]
        A2["zlang-web · ZEmbedService + ZEmbedController"]
        A3["ZEmbed · inMemory / persistent"]
    end
    subgraph L1["L1 语言前端层 · 程序 → Ast.Program"]
        B1["Lexer → Token"]
        B2["Parser → Ast.Program"]
        B3["Sema + ZType（静态校验）"]
        B4["Desugar / AstRewriter"]
    end
    subgraph L2["L2 编译与字节码层 · 可选路径"]
        C1["Compiler → Bytecode.ProgramCode"]
        C2["Zbc3（ZBC3 v9 读写）"]
        C3["ZbcLibrary / Classpath / ZClassLoader"]
    end
    subgraph L3["L3 执行层 · 双引擎共享对象堆"]
        D1["Interpreter（AST 解释）"]
        D2["Vm（栈式字节码）"]
        D3["ObjectHeap / StaticStore / ZObject"]
        D4["NativeRegistry（173 extern 白名单）"]
    end
    subgraph L4["L4 SQL 数据平面层 · 命令 → 状态变更"]
        E1["SqlLexer → SqlToken → SqlParser → SqlAst.Command"]
        E2["SqlEngine（dispatch / validateAll / tx）"]
        E3["SchemaSource（ClassDef ⇄ Z 源码）"]
    end
    subgraph L5["L5 存储与事务层 · 唯一事实源"]
        F1["Catalog（Map&lt;String, ClassDef&gt;）"]
        F2["ObjectStore（Map&lt;Long, ZObject&gt;）"]
        F3["CommandLog（WAL） / Snapshot（.zsnap）"]
        F4["RuntimeDirectory（.zrun/2 编排）"]
    end

    A1 --> B1; A2 --> A3; A3 --> E2; A3 --> B1
    B1 --> B2 --> B3 --> B4
    B3 --> D1
    B3 --> C1 --> C2 --> D2
    C3 --> D2
    E1 --> E2
    E2 --> E3
    E3 --> B2
    E2 --> F1; E2 --> F2
    E2 --> F3; F4 --> F3
    F1 --> E3
    F2 --> D1; F2 --> D2
    D1 --> D3; D2 --> D3
    D1 --> D4; D2 --> D4
    E3 -. "syncCatalogClasses → 替换解释器类表" .-> D1
```

**读图顺序**：源码从上往下走「Lexer → Parser → Sema → Interpreter / Compiler → Vm」；SQL 从左下进入 `SqlEngine`，改动 `Catalog / ObjectStore`；一旦 DDL 改了类，`SchemaSource` 把新 `ClassDef` 渲染成 Z 源码，回流到 `Parser + Sema` 校验，再经 `ZEmbed.syncCatalogClasses()` 通知解释器替换类表。**两条路在 `Parser + Sema` 和 `ObjectTable` 两处汇合**，这就是「代码即数据」的工程实现。

---

## 2. 三条端到端链路

### 2.1 源码直跑（`java -jar z.jar` / `SourceMain`）

```text
.z 文件 / 源码字符串
  → Lexer(src, pos, line, col).tokens() → List<Token>
  → Parser.parse(String) → Ast.Program(packageName, imports, classes, functions, externs)
  → Desugar.desugar(program)（匿名类、Lambda、字符串 switch 等降级）
  → Sema.check(program, externalSignatures, NativeRegistry.standard())
  → EngineKernel.installLocked() 原子构建 ObjectHeap / StaticStore / Interpreter / Vm
  → Interpreter.runMain(args) → call(main) → Env 求值与 callMethod 分派
```

### 2.2 编译执行（`.z` → `.zbc` → VM）

```text
Ast.Program
  → Compiler.compile(program, natives) → Bytecode.ProgramCode(classes, functions)
  → Zbc3.write(...) → ZBC3 v9 字节码（MAGIC = "ZBC3", VERSION = 9）
  → ZbcLibrary / Classpath / ZClassLoader 装载签名与字节码
  → Vm.runMain / callMethod → 每帧 Frame(locals, stack, monitors, method, self) 逐条执行 Bytecode.Instr
```

### 2.3 SQL 实时改类 + 内嵌调用（核心链路）

```text
POST /embed/sql  "ALTER CLASS Greeter ADD METHOD hello AS $$...$$;"
  → ZEmbed.sql(command)
  → SqlStatements.split() → 逐条 SqlEngine.sql(statement)
  → SqlLexer → SqlParser.parseOne() → SqlAst.AlterClass
  → SqlEngine.exec() → checkWritable() → dispatch() → alterClass()
      ├─ cloneDef(def) → version + 1
      ├─ 构造探针源码（已有字段 + 已有方法 + 新方法体）→ Parser.parse → Sema.check
      ├─ validateAll(txCatalog 或 catalog, next, def) → SchemaSource.renderProgram → Parser + Sema 全量校验
      └─ cat.put(next) → appendLog(normalized)
  → ZEmbed 检测到 DDL 变更 → syncCatalogClasses()
      ├─ SchemaSource.renderClass(def) → Parser.parse → List<Ast.ClassDecl>
      └─ ZEngine.repl().syncClasses(defs) → EngineKernel.replSyncClasses()
          ├─ Sema.Session.replaceClasses(defs)（类型表替换，保留全局变量）
          └─ Interpreter.installDeclarations(decl)（classes / directParents / functions 替换）
  → 下一次 POST /embed/object/call  {"oid":1,"method":"hello"}
  → ZEmbed.call(ZObject @1, "hello") → EngineKernel.callMethod → Interpreter.callMethod(@1, "hello")
      ├─ 按 @1.className 查最新 classes map（已换成 v2 的 ClassDecl）
      ├─ selectMethod(cls, "hello", args) 分派到新 MethodDecl
      └─ @1 的 oid 与 fields 原样未动 → 立即执行新逻辑
```

**为什么不重建对象**：`ZObject` 只是 `oid + className + fields(Map)`；改类替换的是 `Catalog.ClassDef` 和解释器 `classes` 映射，而不是 `ObjectStore` 里的对象本身。方法按 `object.className` 动态查表分派，所以旧句柄 `@1` 自动指向新代码。

---

## 3. 逐层类结构树与关键属性

### L0 入口与宿主层

| 类 | 职责 | 关键属性 / 入口 |
|---|---|---|
| `z.Launcher` | CLI 模式路由（`--demo` / `--dir` / `--project` / `--sql` / `--shell` / `--zdb` 等） | `main(String[])`、`newEngine(sink)` |
| `z.SourceMain` | 源码直跑薄入口 | `main(String[])` |
| `z.db.data.sql.ZsqlMain` | `z.sql.Main` 转发的 SQL 终端入口 | `main(String[])` |
| `z.embed.ZEmbed` | **嵌入式统一门面**，把 SQL 数据平面与 Z 引擎绑成一体 | `DEFINITION_CHANGE`（正则识别 CREATE/ALTER/DROP CLASS）、`SqlEngine sql`、`ZEngine engine`、`Path runtimeDir`、`List<String> sources`；`inMemory()` / `persistent(Path)` / `sql()` / `load()` / `newObject()` / `call()` / `redefine()` / `get(oid)` |
| `z.web.ZEmbedService` | Spring 启动 SQL 初始化、持有固定 `@1`、暴露源码/对象/SQL 操作 | `ZEmbed embed`、`String initSqlLocation`、`String fixedClass`、`ZObject fixedObject`；`@PostConstruct init()` |
| `z.web.ZEmbedController` | HTTP 边界封装：`/embed/info|source|object|object/call|sql` | 仅参数封装与响应归一化，不含语言/SQL 规则 |

### L1 语言前端层（`z.lang` + `z.lang.ast`）

| 类 | 职责 | 关键属性 |
|---|---|---|
| `Token` | 词法单元值对象 | `TokenType type`、`String text`、`Object literal`、`int line`、`int column` |
| `TokenType` | 关键字 / 运算符 / 字面量 / 标识符枚举 | 关键字、双字符运算符、单字符运算符分组 |
| `Lexer` | 字符流 → Token 流 | `KEYWORDS`、`TWO_OPS`、`SINGLE_OPS`、`String src`、`int pos`、`int line`、`int col` |
| `Parser` | Token 流 → AST | `List<Token> tokens`、`int pos`、`List<ZType> pendingCallTypeArgs`、`String activePackage`、`List<String> activeImports`、`SWITCH_SEQ`；静态入口 `Parser.parse(String)` |
| `Ast.Program` | 编译单元根节点 | `String packageName`、`List<String> imports`、`List<ClassDecl> classes`、`List<MethodDecl> functions`、`List<ExternDecl> externs` |
| `Ast.ClassDecl` | 类的声明节点 | `name`、`qualifiedName`、`fields`、`methods`、`constructor`、`constructors`、`isInterface`、`isFinal`、`isAbstract`、`superClass`、`interfaces`、`typeParams`、`typeBounds`、`annotations`、`nested` |
| `Ast.FieldDecl` | 字段声明 | `name`、`ZType type`、`Expr initializer`、`isPrivate`、`isStatic`、`isFinal`、`isVolatile`、`isTransient`、`annotations` |
| `Ast.MethodDecl` | 方法 / 顶层函数声明 | `name`、`ZType returnType`、`List<Param> params`、`Block body`、`isStatic`、`isPrivate`、`isExtern`、`nativeName`、`throwsTypes`、`annotations`、`typeParams`、`typeBounds` |
| `Ast.Stmt` / `Ast.Expr` | 语句与表达式节点族 | `Block(statements)`、`If(condition,thenBranch,elseBranch)`、`VarDecl(name,type,initializer)`、`Try(body,catches,finallyBlock)`、`Binary(left,op,right)`、`Call(target,args)`、`Lambda(params,body,interfaceName,samName,captured)` 等 |
| `ZType` | 类型系统核心值对象 | `Kind kind`（8 基础类型 + VOID/REF/ARRAY/WILDCARD）、`String className`、`ZType elementType`、`List<ZType> typeArgs`、`wildUpper`、`wildLower`；常量 `INT/LONG/STRING/OBJECT` |
| `Sema` | 静态类型检查器 | `Ast.Program program`、`Map<String,ClassDecl> classes`、`parentMap`、`shortNames`、`functions`、`NativeRegistry natives`、`currentOwner`、`currentStatic`、`currentEnv`、`thrownFrames`；`TypeEnv(types, finals, parent)`、`Session(sema, globalEnv)` |
| `Desugar` / `AstRewriter` | AST 降级重写（匿名类 `this$0`、Lambda 等） | `OUTER_FIELD`、`AnonMeta(target, superArgs, enclosingClass)`、`Rewriter.locals` |

### L2 编译与字节码层（`z.compiler`）

| 类 | 职责 | 关键属性 |
|---|---|---|
| `Compiler` | Ast → 栈式字节码 | `Ast.Program program`、`Bytecode.ProgramCode out`、`functionNames`、`classNames`、`superNames`、`staticFieldNames`、`NativeRegistry natives`、`sourceRetained`、`lambdas`；内部类 `Emitter(code, locals, loops, pendingHandlers, localTypes, scopes)` |
| `Bytecode.ProgramCode` | 字节码程序容器 | `Map<String,ClassCode> classes`、`Map<String,MethodCode> functions` |
| `Bytecode.ClassCode` | 类字节码 | `name`、`fields`、`staticFields`、`Map<String,MethodCode> methods`、`constructors`、`interfaces`、`typeParams`、`typeBounds`、`annotations` |
| `Bytecode.MethodCode` | 方法字节码 | `name`、`params`、`paramTypes`、`List<Instr> code`、`handlers`、`localTypes`、`typeParams`、`throwsTypes` |
| `Bytecode.Instr` | 单条指令 | `Op op`、`List<Object> operands`、`int line` |
| `Zbc3` | `.zbc` 二进制格式读写 | `MAGIC = "ZBC3"`、`VERSION = 9`、常量标签 `TAG_NULL..TAG_LIST` |
| `ZbcLibrary` / `Classpath` / `ZClassLoader` | 类库装载、签名提取、按包路径与 `STDLIB > EXTENSION > APP` 优先级加载 | `Classpath.entries`、`failOnDuplicate` |

### L3 执行层（`z.runtime` + `z.vm`）

| 类 | 职责 | 关键属性 |
|---|---|---|
| `Interpreter` | AST 解释执行；SQL 平面与 REPL 的执行核心 | `Ast.Program program`、`Map<String,ClassDecl> classes`、`directParents`、`functions`、`Consumer<String> out`、`ObjectHeap heap`、`Supplier<ObjectTable> storeSupplier`、`NativeRegistry natives`、`LibraryBridge bridge`、`StaticStore staticStore`、`Deque<Env> activeEnvs`、`Env globalEnv`；`Env(values, types, parent)` |
| `Vm` | ZBC3 v9 栈式虚拟机 | `Bytecode.ProgramCode program`、`storeSupplier`、`NativeRegistry natives`、`Map<String,ClassCode> library`、`resolvedClasses`、`StaticStore staticStore`、`MethodCallback callback`、`allocationSink`、`ThreadLocal<Deque<Frame>> activeFrames`；`Frame(locals, stack, monitors, method, self)` |
| `ZObject` | 唯一的运行时对象表示 | `long oid`、`String className`、`List<String> interfaces`、`Map<String,Object> fields`、`boolean marked`、`ReentrantLock monitor` |
| `ObjectHeap` | 分配与标记-清除 GC | `GC_INTERVAL = 128`、`Supplier<ObjectTable> tableSupplier`、`List<ZObject> objects`、`freeList`、`AtomicLong fallbackOid`、`sinceGC`、`gcCount`、`List<Iterable<Object>> rootSources` |
| `ObjectTable` | 对象表接口（SQL 与运行时的契约） | `get(oid)`、`allocateOid()`、`put(ZObject)`、`remove(oid)`、`intern(String)`、`all()` |
| `StaticStore` | 静态字段与类初始化锁 | `Map<String,Map<String,Object>> fields`、`Set<String> initialized`、`Map<String,Object> initLocks` |
| `NativeRegistry` | `extern` 白名单与受控能力 | `Map<String,Entry> entries`、`AnnotationStore annotations`、`FsService fs`、`CodecService codec`、`NetService net`、`ProcessService process`、`Reflector reflector`；`Entry(fullName, paramTypes, returnType, NativeFn fn)`、`Context(out, table, annotations, registry)` |
| `TypeHierarchy` / `Values` / `Monitors` | 继承链收集、值打印与转换、监视器语义 | 静态工具，无实例状态 |

### L4 SQL 数据平面层（`z.db.data.sql` + `z.db.data.engine`）

| 类 | 职责 | 关键属性 |
|---|---|---|
| `SqlLexer` / `SqlToken` | SQL 词法分析 | `KEYWORDS`、`String src`、`int pos`、`int line`、`int col` |
| `SqlParser` | SQL 语法分析 → 命令 AST | `List<SqlToken> tokens`、`int pos`；`parseOne(String)` |
| `SqlAst.Command` | 命令节点族 | `CreateClass(name, replace, source, fields)`、`AlterClass(className, Action, name, newType, defaultValue, methodSource)`、`Insert`、`Select`、`Update`、`Delete`、`Call(oid, method, args)`、`Run(Kind, className, method, args, source)`、`Begin`、`Commit`、`Rollback`、`Checkpoint`、`DescribeClass`、`ShowCommands`、`ExportProject`；基类字段 `String normalized` |
| `SqlEngine` | **SQL 执行与事务编排中枢** | `RESERVED_PREFIX = "z.std."`、`RuntimeDirectory dir`、`Catalog catalog`、`ObjectStore store`、`long logSeq`、`boolean inTransaction`、`Catalog txCatalog`、`ObjectStore txStore`、`List<String> txCommands`、`Consumer<String> out`、`List<Ast.ClassDecl> externalSignatures` |
| `SchemaSource` | `ClassDef ⇄ Z 源码` 的桥梁与全量校验入口 | `renderProgram(defs)`、`renderClass(def)`、`renderClassDdl(def)`、`validate(defs, external)` |
| `SqlResult` | 结构化执行结果 | `Status status`（OK/ERROR）、`String command`、`List<Map<String,Object>> rows`、`String message`、`String error` |
| `SqlStatements` | 多语句拆分 | `split(String)` |

### L5 存储与事务层（`z.db.data.store`）

| 类 | 职责 | 关键属性 |
|---|---|---|
| `Catalog` | 类定义目录，支持事务深拷贝 | `Map<String,ClassDef> classes = LinkedHashMap`；`get/put/putUser/putDependency/remove/all/copy/toJson/fromJson` |
| `ClassDef` | 一个类的完整结构化定义 | `FORMAT = "zclass/2"`、`String name`、`int version`、`String source`、`List<FieldDef> fields`、`List<MethodDef> methods`、`String owner`、`String module`、`Origin origin`（USER/DEPENDENCY/STDLIB）、`boolean readonly`、`String sourceHash`；`FieldDef(name, type, defaultValue, slot)`、`MethodDef(name, descriptor, source)` |
| `ObjectStore` | 对象表实现（`implements ObjectTable`） | `Map<Long,ZObject> objects = ConcurrentSkipListMap`、`Map<String,ZString> interned`、`AtomicLong nextOid`；`copy()` 深拷贝对象及其字段 |
| `CommandLog` | WAL 命令日志 | `FILE = "commands.log"`、`Path file`、`boolean persist`、`List<Entry> memory`；`Entry(seq, schemaVersion, normalized, ts)` |
| `Snapshot` | 全量状态快照 | `FILE = "snapshot.zsnap"`、`Path file`、`boolean persist`；`Data(Catalog catalog, ObjectStore store, long logSeq)` |
| `RuntimeDirectory` | `.zrun/2` 运行目录编排 | `FORMAT_VERSION = "zrun/2"`、`Path root`、`catalogDir`、`dataDir`、`CommandLog log`、`Snapshot snapshot`、`boolean persist`；`open()` 返回 `Restored(catalog, store, replay, lastSeq)`、`persist(...)`、`checkpoint(...)` |

### L6 引擎编排层（`z.engine`）

| 类 | 职责 | 关键属性 |
|---|---|---|
| `ZEngine` | 对外引擎门面与 REPL 会话 | `EngineKernel kernel`、`int reloadCount/lastClasses/lastFunctions/lastSources`、`List<String> loadedSourceNames/installedSources`、`ZbcLibrary library`、`DependencyCache dependencies`；`withStore(sink, storeSupplier)`；`ReplSession.syncClasses(...)` |
| `EngineKernel` | **前端、执行、类库与能力授权的组合根** | `Consumer<String> output`、`ToIntFunction<String> instanceCount`、`Supplier<ObjectTable> storeSupplier`、`Path fsRoot`、`boolean allowNetwork/allowProcess`、`ExecutionGate gate`、`Ast.Program program`、`Interpreter interpreter`、`ObjectHeap heap`、`ZbcLibrary library`、`DependencyCache dependencies`、`Sema.Session replSession` |
| `ExecutionGate` | 读写锁与执行门禁 | 保证 `installLocked()` 全成功后才原子替换 `program / heap / interpreter` |
| `DependencyCache` / `ZThreads` | 类库签名缓存与线程装配 | 支持 `STDLIB > EXTENSION > APP` 优先级与按需解析 |

---

## 4. 类关系与依赖方向（为什么这样分层）

```mermaid
flowchart LR
    ZEmbed --> SqlEngine
    ZEmbed --> ZEngine
    ZEngine --> EngineKernel
    EngineKernel --> Parser
    EngineKernel --> Sema
    EngineKernel --> Interpreter
    EngineKernel --> Vm
    EngineKernel --> NativeRegistry
    SqlEngine --> SqlParser
    SqlEngine --> SchemaSource
    SqlEngine --> Catalog
    SqlEngine --> ObjectStore
    SqlEngine --> RuntimeDirectory
    SchemaSource --> Parser
    SchemaSource --> Sema
    Catalog --> ClassDef
    ObjectStore --> ZObject
    Interpreter --> ObjectHeap
    Interpreter --> NativeRegistry
    Vm --> ObjectHeap
    ObjectHeap --> ObjectTable
    ZObject --> ObjectTable
```

依赖是**单向收敛**的：上层编排（`ZEmbed` / `EngineKernel` / `SqlEngine`）调用下层前端、执行与存储；`z.db.data.sql` 不依赖 `compiler / db.engine / host / web`；`z.lang` 不依赖运行时或存储；跨目录只走接口（`ObjectTable`、`LibraryBridge`、`NativeRegistry.Reflector`）。

**核心汇聚点只有两个**：
1. `Parser + Sema`：源码与 SQL DDL 共用，保证「SQL 改的类同样是静态类型正确的类」；
2. `ObjectTable` / `ObjectStore`：SQL 对象与 Z `new` 的对象共用，保证「代码与对象在同一张表里，事务可以一起提交回滚」。

---

## 5. 事务模型：代码与对象如何一起回滚

```text
BEGIN
  txCatalog = catalog.copy()      // 深拷贝每个 ClassDef（含 version / source / fields / methods）
  txStore   = store.copy()        // 深拷贝每个 ZObject 及其 fields；保持 oid 与 nextOid
  txCommands.clear()
  inTransaction = true

事务内执行 DDL / DML / CALL / RUN
  → 所有命令作用于 activeCatalog()/activeStore()（即 tx 副本）
  → 变更命令暂存到 txCommands，不直接写 WAL
  → 任何异常 → discardTransaction()，丢弃副本，活动状态零污染

COMMIT
  → validateAll(txCatalog)：渲染全部 ClassDef 成 Z 源码 → Parser + Sema 全量校验
  → 顺序 appendLog(txCommands) 写 WAL（失败则不安装新状态）
  → catalog = txCatalog; store = txStore（原子换引用）
  → RuntimeDirectory.persist(...)：写 catalog/*.zclass、data/objects.zdata、meta.properties

ROLLBACK
  → discardTransaction()：txCatalog / txStore / txCommands 一并清空
  → 类 version、方法体、对象字段与 WAL 全部留在 BEGIN 之前
```

**重启恢复**：`RuntimeDirectory.open()` 读 `snapshot.zsnap` 得到基准 `Catalog + ObjectStore + baseSeq`，返回 `log.since(baseSeq)` 的待重放命令；`SqlEngine` 顺序重放即可回到崩溃前状态。`CHECKPOINT` 写入新快照并推进基准。

---

## 6. 凭什么「能完成执行」：五个关键机制

1. **类型正确先于执行**：`Sema` 在 `Interpreter.runMain` 或 `COMMIT` 前完成检查，检查范围覆盖继承链、泛型、`throws` 帧与 `extern` 签名；SQL 侧通过 `SchemaSource.renderProgram` 把全部 `ClassDef` 渲染回 Z 源码再校验，无法绕过。
2. **AST 解释与字节码 VM 共享对象模型**：两者都通过 `storeSupplier` 取同一 `ObjectTable`，`ZObject.oid` 统一分配；`Interpreter.callMethod` 遇到类库签名方法时经 `LibraryBridge` 交给 `Vm`，`NativeRegistry.Reflector` 把 `newInstance / invoke / invokeStatic` 回调到解释器——双执行路径互补而非割裂。
3. **改类只换定义不换对象**：`ZEmbed.syncCatalogClasses()` → `Sema.Session.replaceClasses()` + `Interpreter.installDeclarations()` 替换 `classes / directParents` 映射；`ZObject.fields` 是按名 Map，字段增删由 `SqlEngine.alterClass` 同步迁移，因此老句柄 `@1` 的 OID 与字段值连续。
4. **受控原生能力**：`NativeRegistry.entries` 是白名单，`--fs-root / --net / --process` 显式授权，Java 资源只以 `long` 句柄暴露，避免任意反射/JNI。
5. **原子安装与门禁**：`EngineKernel.install()` 在 `ExecutionGate.write()` 内构造新的 `ObjectHeap / StaticStore / Interpreter / Vm`，全部成功后才替换字段；`replSyncClasses()` 在 `gate.read()` 内先类型替换再解释器替换，保证运行期不出现半新半旧的类表。

---

## 7. 快速对照：把「类结构树」读成一句话

```text
宿主（ZEmbed / Spring）
  ├─ SQL 通道：SqlLexer → SqlParser → SqlAst → SqlEngine ─┬─ Catalog(ClassDef) ─┐
  │                                                       ├─ ObjectStore(ZObject) ─┤
  │                                                       └─ CommandLog / Snapshot ┤
  └─ 源码通道：Lexer → Token → Parser → Ast.Program → Desugar → Sema ─┐           │
                                        ├─ Interpreter ───────────────┼── ObjectTable ◀┘
                                        └─ Compiler → Zbc3 → Vm ──────┘
                                                ▲
                            SchemaSource 把 Catalog 渲染回 Z 源码回流到 Parser + Sema
                            ZEmbed 把 ObjectStore 注入 ZEngine，把最新 ClassDef 同步到解释器
```

**看不懂细节时，只需记住两句话**：
- **代码进入内存前，必须经过 `Parser + Sema`；**
- **对象和代码同在 `ObjectStore / Catalog` 的事务副本里，提交才生效，回滚就一起退回。**
