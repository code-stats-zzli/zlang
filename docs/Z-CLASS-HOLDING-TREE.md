# Z 语言（事务型静态语言，TSL）· 完整类持有树结构图

> 按竖向树结构展开：从入口门面到语言前端、执行引擎、SQL 数据平面与存储事务，逐层列出**真实字段持有关系**与**三条完整链路**。
> 类名与字段名均取自 `zlang-core/src/main/java/z/` 源码，不是设计推演。

**图例**

```text
├─ / └─   字段持有（真实 Java 字段）或结构包含
│           向下延续
↓           调用 / 数据流
◇           按需构造或调用期使用（非长驻字段）
※           关键不变量
```

---

## 0）入口类持有关系（完整展开）

```text
ZEmbed（嵌入式统一门面：inMemory() / persistent(Path)）
│   字段：SqlEngine sql · ZEngine engine · Path runtimeDir · List<String> sources
│   方法：load / call / callStatic / redefine / sql / sqlEngine / close
│
├─持有─ ZEngine（对外引擎门面与 REPL 会话）
│        │   字段：EngineKernel kernel · ZbcLibrary library · DependencyCache dependencies
│        │         int reloadCount / lastClasses / lastFunctions / lastSources
│        │         List<String> loadedSourceNames / installedSources
│        │
│        └─持有─ EngineKernel（组合根，ExecutionGate 门禁下原子安装）
│                 │   字段：Supplier<ObjectTable> storeSupplier · Consumer<String> output
│                 │         ToIntFunction<String> instanceCount · Path fsRoot · String[] cliArgs
│                 │         boolean allowNetwork / allowProcess · ExecutionGate gate
│                 │         Ast.Program program · Interpreter interpreter · ObjectHeap heap
│                 │         ZbcLibrary library · DependencyCache dependencies
│                 │         Sema.Session replSession
│                 │
│                 ├─持有─ ExecutionGate（读写锁，installLocked 全成功后才原子替换）
│                 ├─持有─ Interpreter（AST 解释执行核心）
│                 │        ├─持有─ Ast.Program program
│                 │        ├─持有─ Map<String, ClassDecl> classes ← 运行期类表（改类替换目标）
│                 │        ├─持有─ Map<String, List<String>> directParents
│                 │        ├─持有─ Map<String, MethodDecl> functions
│                 │        ├─持有─ Supplier<ObjectTable> storeSupplier ──▶ 共享对象表
│                 │        ├─持有─ ObjectHeap heap（分配 / 标记-清除 GC）
│                 │        ├─持有─ StaticStore staticStore（静态字段与类初始化锁）
│                 │        ├─持有─ NativeRegistry natives（extern 白名单与能力服务）
│                 │        ├─持有─ LibraryBridge bridge（回调字节码 VM 与反射桥）
│                 │        ├─持有─ Deque<Env> activeEnvs · Env globalEnv
│                 │        └─持有─ Env（values / types / parent）· 调用帧链
│                 │
│                 ├─持有─ ObjectHeap
│                 │        ├─持有─ Supplier<ObjectTable> tableSupplier
│                 │        ├─持有─ List<ZObject> objects · freeList
│                 │        ├─持有─ AtomicLong fallbackOid · int sinceGC / gcCount
│                 │        └─持有─ List<Iterable<Object>> rootSources（GC 根集）
│                 │
│                 ├─持有─ ZbcLibrary（ZBC3 v9 类库）· DependencyCache（签名缓存）
│                 └─持有─ Sema.Session replSession（会话类型表 / 类表同步入口）
│                          └─持有─ Sema sema · TypeEnv globalEnv
│                                   └─持有─ Map<String, ZType> types · Set<String> finals
│
│        ◇调用─ ZEngine.ReplSession（repl() 返回的内部门面）
│                 方法：declare / eval / bind / syncClasses(classes) → kernel.replSyncClasses
│
└─持有─ SqlEngine（SQL 数据平面门面与事务编排中枢）
         │   字段：RuntimeDirectory dir · Catalog catalog · ObjectStore store
         │         long logSeq · boolean inTransaction
         │         Catalog txCatalog · ObjectStore txStore · List<String> txCommands
         │         Consumer<String> out · List<Ast.ClassDecl> externalSignatures
         │
         ├─持有─ Catalog（类定义目录）
         │        └─持有─ Map<String, ClassDef> classes (LinkedHashMap)
         │                 └─持有─ ClassDef (FORMAT = "zclass/2")
         │                          ├─持有─ String name · String source · String sourceHash
         │                          ├─持有─ int version
         │                          ├─持有─ List<FieldDef> fields (name / type / defaultValue / slot)
         │                          ├─持有─ List<MethodDef> methods (name / descriptor / source)
         │                          └─持有─ String owner / module · Origin origin · boolean readonly
         │
         ├─持有─ ObjectStore（implements ObjectTable，对象表唯一实现）
         │        ├─持有─ Map<Long, ZObject> objects (ConcurrentSkipListMap)
         │        │         └─持有─ ZObject
         │        │                  ├─持有─ long oid · String className · List<String> interfaces
         │        │                  ├─持有─ Map<String, Object> fields（按名存值）
         │        │                  └─持有─ boolean marked · ReentrantLock monitor
         │        ├─持有─ Map<String, ZString> interned
         │        └─持有─ AtomicLong nextOid
         │
         ├─持有─ RuntimeDirectory（.zrun/2 运行目录编排）
         │        ├─持有─ Path root / catalogDir / dataDir / meta · boolean persist
         │        ├─持有─ CommandLog log（commands.log：seq / schemaVersion / normalized / ts）
         │        ├─持有─ Snapshot snapshot（snapshot.zsnap：Catalog + ObjectStore + logSeq）
         │        └─◇产出─ Restored(catalog / store / replay / lastSeq)
         │
         ◇调用─ SqlParser（parseOne → SqlAst.Command）
         ◇调用─ SchemaSource（renderClass / renderProgram / validate）
         ◇调用─ ObjectTable（契约：get / allocateOid / put / remove / intern / all）

※ ObjectHeap 与 ObjectStore 都面向 ObjectTable 契约，SQL INSERT 与 Z new 共享同一 OID 序列
※ ReplSession 与 Sema.Session 的实际归属是 EngineKernel.replSession，不是 ZEmbed 的直接字段
```

---

## 1）加载类：Catalog → 源码 → AST → 类型表 → 执行类表

```text
Catalog.classes.get(name)
  ↓
ClassDef（name / version / source / fields / methods / origin）
  ↓ SchemaSource.renderClass(def)
Z 源码（字段声明 + 方法体源码）
  ↓ Parser.parse(source)                         ◇ 按需构造 Lexer + Parser
Lexer → List<Token>（type / text / literal / line / column）
  ↓
Parser → Ast.Program
  │   字段：String packageName · List<String> imports
  │         List<ClassDecl> classes · List<MethodDecl> functions · List<ExternDecl> externs
  │
  └─持有─ Ast.ClassDecl
           ├─持有─ name / qualifiedName / superClass / interfaces / typeParams / typeBounds
           ├─持有─ boolean isInterface / isFinal / isAbstract · annotations · nested
           ├─持有─ List<FieldDecl> fields
           │        └─（name / ZType type / Expr initializer / isPrivate / isStatic / isFinal）
           ├─持有─ Constructor / List<Constructor> constructors
           └─持有─ List<MethodDecl> methods
                    └─（name / ZType returnType / List<Param> params / Block body
                        / isStatic / isExtern / nativeName / throwsTypes / annotations）
                       └─持有─ Stmt 树（Block / If / VarDecl / Try / Return / While ...）
                                └─持有─ Expr 树（Binary / Call / New / Lambda / Ident ...）
  ↓ Desugar.desugar(program)（匿名类 / Lambda / 字符串 switch 降级）
  ↓ Sema.check(program, externalSignatures, NativeRegistry.standard())
Sema（classes / parentMap / shortNames / functions / natives / thrownFrames / TypeEnv）
  ↓ 产出 Sema.Session（类型表 / 符号表，长驻于 EngineKernel.replSession）
  ↓ Interpreter.installDeclarations(Ast.Program)
Interpreter.classes（Map<String, ClassDecl>）
  ├─同步─ Interpreter.directParents（继承链）
  └─同步─ Interpreter.functions（顶层函数）

  ※ 同一前端：SQL 改类后的校验也走 Parser + Sema，无法绕过静态类型检查
  ※ 可选编译路径：
      Ast.Program
        ↓ Compiler.compile(program, natives)
      Bytecode.ProgramCode（Map<String, ClassCode> classes · Map<String, MethodCode> functions）
        ├─ ClassCode（name / fields / staticFields / methods / constructors / interfaces）
        ├─ MethodCode（name / params / paramTypes / List<Instr> code / handlers / localTypes）
        └─ Instr（Op op / List<Object> operands / int line）
        ↓ Zbc3.write（MAGIC = "ZBC3", VERSION = 9）
      ZBC3 v9 字节码 → ZbcLibrary / Classpath / ZClassLoader → Vm（栈式执行）
```

---

## 2）执行类功能：按 oid 取老对象，按 className 查新类

```text
ZEmbed.call(ZObject object, "method", args)
  ↓ ZEngine.callMethod(object, method, args)
  ↓ EngineKernel.callMethod → Interpreter.callMethod(object, name, List<Object> args)
      │
      ├─ ObjectTable.get(object.oid)（来自 storeSupplier → ObjectStore）
      │     ↓
      │   ZObject（oid / className / fields / monitor）※ 老对象，不重建
      │
      ├─ Interpreter.classes.get(object.className)
      │     ↓
      │   最新 ClassDecl（改类后已是新 version 的类定义）
      │
      ├─ selectMethod(cls, "method", args) → MethodDecl（新 MethodDecl）
      │
      ├─ 建 Env（values / types / parent，self = object，locals = 参数）
      │     ↓
      │   Interpreter.call(MethodDecl, ZObject self, List<Object> args)
      │
      └─ 执行 Block / Stmt / Expr 树
           ├─ CallExpr   → 递归 callMethod（分层分派）
           ├─ NewExpr    → ObjectHeap.alloc → ObjectTable.put → ZObject（新 OID）
           ├─ FieldExpr  → 读写 ZObject.fields（按名 Map）
           ├─ ExternDecl → NativeRegistry.entries.get(fullName).fn(Context)
           │                └─ Context（out / table / annotations / registry）
           └─ Return / throw → 返回 / 受检异常传播

  可选字节码路径：
      Vm.callMethod
        ├─ ThreadLocal<Deque<Frame>> activeFrames
        │    └─ Frame（locals / stack / monitors / method / self）
        ├─ storeSupplier.get().get(oid) → ZObject
        ├─ resolvedClasses / resolvedParents → Bytecode.ClassCode → MethodCode
        └─ 逐条执行 List<Instr> code，extern 走同一 NativeRegistry

  ※ new 出来的 ZObject 与 SQL INSERT 的对象共享同一 ObjectTable / OID
  ※ 改类后老对象不重建；下次调用按 className 查最新 classes，分派到新 MethodDecl
```

---

## 3）SQL 改类回流：事务校验 → WAL → 原子换引用 → 同步类表

```text
ZEmbed.sql("ALTER CLASS ...")
  ↓ SqlStatements.split() → 逐条 SqlEngine.sql(statement)
  ↓ SqlLexer → List<SqlToken> → SqlParser.parseOne()
SqlAst.Command（CreateClass / AlterClass / Insert / Update / Delete / Call / Run
               / Begin / Commit / Rollback / Checkpoint / DescribeClass ...）
  ↓ SqlEngine.dispatch()
  │
  ├─ DDL 改类（如 AlterClass）
  │    ├─ cloneDef(def) → version + 1
  │    ├─ 构造探针源码（已有字段 + 已有方法 + 新方法体）
  │    │    → Parser.parse → Sema.check
  │    ├─ validateAll(activeCatalog)：SchemaSource.renderProgram(defs)
  │    │    → Parser + Sema 全量校验
  │    └─ cat.put(next) → appendLog(normalized)
  │
  └─ 事务处理
       BEGIN    → txCatalog = catalog.copy() · txStore = store.copy() · txCommands.clear()
                   inTransaction = true；后续命令作用于 tx 副本
       ROLLBACK → discardTransaction()：丢弃副本，类 version / 方法体 / 对象字段一起回退
       COMMIT   → validateAll(txCatalog) → appendLog(txCommands) 写 WAL
                  → catalog = txCatalog; store = txStore（原子换引用）
                  → RuntimeDirectory.persist（catalog/*.zclass / data/objects.zdata）
  ↓ ZEmbed 通过 DEFINITION_CHANGE 识别 DDL 变更
  ↓ ZEmbed.syncCatalogClasses()
      ├─ SchemaSource.renderClass(def) → Parser.parse → List<Ast.ClassDecl>
      └─ ZEngine.repl().syncClasses(defs)
           ↓ EngineKernel.replSyncClasses(defs)（在 ExecutionGate.read() 内）
           ├─ Sema.Session.replaceClasses(defs)      ← 类型表替换，保留全局变量
           └─ Interpreter.installDeclarations(defs)  ← 解释器 classes / directParents 替换
  ↓ 下一次 ZEmbed.call(@1, "method")
      ├─ ObjectStore.get(1) → ZObject @1（oid / fields 原样未动）
      ├─ Interpreter.classes.get(@1.className) → 最新 ClassDecl（v2）
      └─ selectMethod → 新 MethodDecl → 立即执行新逻辑
```

---

## 4）一句话总链

```text
ZEmbed（持有 SqlEngine + ZEngine）
  → ZEngine → EngineKernel（持有 Interpreter / ObjectHeap / Sema.Session / ExecutionGate）
  → Catalog.ClassDef 经 SchemaSource 渲染回 Z 源码
  → Parser 产出 Ast.Program → Sema 校验 → Interpreter.installDeclarations 装入 classes
  → 调用时 ObjectTable.get(oid) 取老 ZObject、classes.get(className) 查新类、执行 AST / 字节码
  → SQL 改类走同一 Parser + Sema 校验，COMMIT 写 WAL 并原子换引用
  → syncCatalogClasses 替换 Sema.Session 与 Interpreter.classes
  → 老对象不重建，下次调用立即执行新方法体
```

※ 全图只有两个汇聚点：**`Parser + Sema`**（源码与 SQL DDL 共用一条前端）与 **`ObjectTable` / `ObjectStore`**（SQL 对象与 `new` 对象共用一张表、一份快照事务）。
