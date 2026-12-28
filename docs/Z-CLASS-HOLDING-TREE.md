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

---

## 5）`new` 的加载顺序、父类存哪里、如何找到父类函数

### 5.1 先分清「类加载」与「`new` 实例化」

父类信息**不是 `new` 时才解析的**，而是在程序加载阶段就固化进各类表：

```text
EngineKernel.loadSources(units, names) / ZEmbed.installEngine()
  ↓ Parser.parse(source)
Ast.Program ├─ Ast.ClassDecl{ superClass, interfaces, fields, methods, constructors }
  ↓ Sema.check(program, ...)                         ← 静态继承校验
  ├─ Sema.Session.classes: Map<String, ClassDecl>
  ├─ Sema.Session.parentMap: Map<String, List<String>>（直接父类型名）
  ├─ canonicalizeParents() 回写 AST 的 superClass / interfaces 为全限定名
  └─ checkClass()：父类未定义 / 继承接口 / 继承 final / 循环继承 均在此报错
  ↓ 分支 A（解释执行）：Interpreter 构造
  ├─ 先装 Sema.builtinClasses()（不覆盖 library 同名类）
  ├─ 再装 program.classes → Interpreter.classes
  ├─ directParents.putAll(bridge.libraryParents())   ← 类库继承链
  └─ 对每个类：resolveClassName(raw) → Interpreter.directParents
  ↓ 分支 B（编译执行）：Compiler.compile
  └─ Bytecode.ClassCode{ superClass, interfaces } → Vm.resolvedClasses / Vm.resolvedParents
```

### 5.2 父类到底存哪里（逐层落点）

| 层 | 持有者 / 字段 | 存的内容 | 来源 |
| --- | --- | --- | --- |
| 源码 AST | `Ast.ClassDecl.superClass`（`String`）、`Ast.ClassDecl.interfaces`（`List<String>`） | **直接父类名与接口名**；`Sema.canonicalizeParents()` 之后是全限定名 | Z 源码、`stdlib`、依赖类库 |
| 语义检查 | `Sema.Session.classes`、`Sema.Session.parentMap` | 类声明表 + 直接父类型名；用于继承校验、方法解析、传递闭包 | 同上 |
| 解释执行 | `Interpreter.classes`、`Interpreter.directParents` | `className → ClassDecl`；`className → 直接父类型全名列表`；`parentOf(cls)` 通过 `resolveClassName(cls.superClass)` → `classes.get(full)` 找父类声明 | 同上 + `bridge.libraryParents()` |
| 编译 / VM | `Bytecode.ClassCode.superClass` / `interfaces`；`Vm.resolvedClasses`、`Vm.resolvedParents` | 字节码形式的继承链 | 同上 |
| 对象实例 | `ZObject.className`、`ZObject.interfaces` | **不是父类对象**：只存类型身份与父类型传递闭包（`TypeHierarchy.collect` 结果），供 `isInstanceOf` / `catch` / 多态判定 | `new` 或 `SQL INSERT` |
| SQL 数据平面 | `Catalog.classes: Map<String, ClassDef>` | **关键边界：`ClassDef` 没有 `extends` 字段**，`SchemaSource.renderClass(def)` 固定渲染 `public class <name> { ... }`，因此 SQL 类本身不承载继承关系 | `CREATE/ALTER CLASS` |

> 也就是说：继承属于**源码类 / 标准库 / 依赖类库**；SQL 事务化改类改的是 `ClassDef` 的字段与方法体，不改继承链。`ZEmbed.syncCatalogClasses()` 通过 `SchemaSource.renderClass` 同步到 `Sema.Session.replaceClasses` 与 `Interpreter.installDeclarations`，同步的仍是 `directParents = []` 的平铺类。

### 5.3 `new Foo(args)` 的精确执行顺序（解释路径）

```text
eval(Ast.New) → 先逐个 eval(args)
  ↓ Interpreter.newObject(name, args)
① classDecl(name)：先查 Interpreter.classes；未命中则 resolveLibraryClass → bridge.newObject
② 抽象类检查：cls.isAbstract → 抛异常
③ ensureInitialized(full)：静态初始化，且【先父后子】
     ├─ 若 cls.superClass != null → ensureInitialized(parent)（递归）
     ├─ staticStore.define：本类 static 字段零值
     └─ 执行本类 <clinit>（若有）
④ TypeHierarchy.collect(directParents, full) → 父类型传递闭包
⑤ 分配对象：heap.alloc(full, parents) 或 table().allocateOid()
     └─ 生成唯一 ZObject(oid, className, interfaces=parents)，登记到 ObjectTable
⑥ runConstructor(cls, object, args)：【父构造器 → 本类字段 → 本类构造器体】
     ├─ this(...) 委托：先在同类中重定向到目标构造器
     ├─ 无显式 super(...) → runConstructor(parent, object, [])（隐式无参）
     ├─ 有显式 super(...) → eval 参数后 runConstructor(parent, object, superArgs)
     ├─ 父构造器递归执行时 initFields(parent, object, ...) → 写父类实例字段
     ├─ initFields(cls, object, ...) → 写本类实例字段（含 initializer 求值）
     └─ execCtorBody(cls, ctor, ...) → 执行本类构造器体
⑦ 返回同一个 ZObject（全程只分配一次 oid，不生成父对象）
```

- **父类字段放哪**：扁平化放在**同一个 `ZObject.fields`**（`Map<String, Object>`）里，键是字段名，没有嵌套父对象；读取时 `Ast.FieldAccess` 直接 `object.fields.get(f.name)`。
- **编译/VM 路径**：`NEW` → `Vm.newObject` → `ensureInitialized` → `TypeHierarchy.collect(resolvedParents, cls.name)` → 建 `ZObject` → 按 `lineage`（父→子顺序）把**所有祖先字段**先填零值 → `invoke(ctor)`；`CALL_SUPER` 执行父构造器，`INVOKE_SUPER` 执行父方法。

### 5.4 如何找到父类函数

**静态期**：`Sema.findMethodInClass(cls, ...)` 沿 `superClass` 链收集候选方法（含接口 default 方法），再按名字、参数个数、类型与重载 rank 选最佳；`super.f()` 从 `owner.superClass` 起查；继承错误与未定义方法在 `COMMIT` 前就被拦下。

**运行期（解释器）**：

```text
ZEmbed.call / evalCall / Interpreter.callMethod(object, name, args)
  ├─ cls = classDecl(object.className)          ← 按运行时对象的 className 查最新类表
  ├─ ensureInitialized(cls.name)
  └─ selectMethod(cls, name, args, false)
       ├─ for (p = cls; p != null; p = parentOf(p))   ← 沿继承链向上收集
       │    ├─ candidates.addAll(p.methods)            ← 子类方法先入列
       │    └─ 收集 p.interfaces 的 default 方法
       ├─ 按 name + 参数运行时类型 + 变参 + rank 选最优 MethodDecl
       ├─ 选中 m.body == null（类库签名）→ bridge.callMethod 交给 VM 执行
       └─ call(m, object, args)                        ← self 始终是同一个 ZObject
```

**`super.f(args)` 的特殊规则**（`Interpreter.evalCall`）：

```text
f.object instanceof Ast.Super
  ├─ lexicalClass = env.get("$class")          ← 词法所属类，不是运行时对象类
  ├─ parent = parentOf(classDecl(lexicalClass))
  ├─ m = selectMethod(parent, f.name, args, false)
  └─ call(m, self, parent.qualifiedName(), ...) ← 避免重写链递归
```

**运行期（VM）**：`INVOKE_VIRTUAL` → `Vm.findMethod(cls, name, args, false)` 沿 `p.superClass` 收集候选（含接口 default 方法）后按参数类型与 rank 选最优；`INVOKE_SUPER` 从 `frame.locals.get("$class")` 的 `lexical.superClass` 起沿链查找，与解释器语义一致。

### 5.5 与在线改类的关系

`ZObject` 只保存 `oid / className / fields / interfaces / monitor`，**不保存 `MethodDecl` 引用**。因此 `new` 出来的对象与 SQL `INSERT` 的对象共享同一 `ObjectTable` 与 OID 空间；改类后 `syncCatalogClasses()` 只替换 `Sema.Session` 与 `Interpreter.classes / directParents`，下次 `callMethod` 按同一个 `className` 查到新 `ClassDecl`，`selectMethod` 沿新类链找到新方法体，老对象 `oid` 与 `fields` 原样不动。

---

## 6）Block / Stmt / Expr 树、方法体 AST 节点全集与线程/锁执行

### 6.1 三个概念分别是什么

`Ast.java` 只有两个抽象基类：`Ast.Stmt`（`token`）与 `Ast.Expr`（`token`）。**`Block` 不是第三类 AST，而是 `Stmt` 的子类**（`List<Stmt> statements`），代表 `{ ... }` 词法作用域。

```text
MethodDecl.body : Ast.Block                    ← 方法体入口
  └─ statements : List<Ast.Stmt>               ← Stmt 树（语句：改变状态/流程，不返回值）
       ├─ VarDecl.initializer : Ast.Expr       ← Expr 树（表达式：求值并返回 Object）
       ├─ ExprStmt.expr       : Ast.Expr
       ├─ If.condition / While.condition / ... : Ast.Expr
       └─ Block（嵌套作用域，建子 Env）
```

- **Stmt 树**：由 `Interpreter.exec(Ast.Stmt, Env)` 分派（`Ast.java` 中 18 个 Stmt 子类）；用于声明、分支、循环、异常、同步、返回，控制流通过 `ReturnSignal` / `BreakSignal` / `ContinueSignal` / `ZThrowSignal` 抛出。
- **Expr 树**：由 `Interpreter.eval(Ast.Expr, Env)` 分派（18 个 Expr 子类），返回 `Object`；通过 `Stmt` 挂到方法体上，可任意嵌套。
- **Block**：`exec` 时 `Env blockEnv = new Env(env)`，逐条 `exec(s, blockEnv)`，退出即丢弃局部作用域。

### 6.2 方法体与顶层 AST 节点全集（`Ast.java` 共 44 个具体节点）

| 分类 | 节点（真实类名） | 关键字段 / 作用 |
| --- | --- | --- |
| 顶层结构（8，非方法体） | `Program` | `packageName`, `imports`, `classes`, `functions`, `externs` |
| | `Annotation` | `name`, `args`, `values` |
| | `ExternDecl` | `name`, `paramTypes`, `returnType` —— **程序顶层声明**，编译期由 `Sema.checkExtern` 对 `NativeRegistry` 校验签名，**不是方法体语句** |
| | `ClassDecl` | `qualifiedName`, `superClass`, `interfaces`, `fields`, `methods`, `constructors`, `isAbstract/isFinal/isInterface` |
| | `FieldDecl` | `name`, `type`, `initializer`, `isStatic`, `isFinal` |
| | `Param` | `name`, `type`, `isVarargs` |
| | `MethodDecl` | `name`, `params`, `returnType`, `body: Block`, `isStatic`, `isAbstract`, `annotations` |
| | `ConstructorDecl` | `params`, `body: Block` |
| Stmt（18） | `Block` | `List<Stmt> statements` |
| | `VarDecl` | `name`, `type`, `initializer`, `isFinal` |
| | `ExprStmt` | `expr` |
| | `If` | `condition`, `thenBranch`, `elseBranch` |
| | `While` | `condition`, `body` |
| | `For` | `init`, `condition`, `update`, `body` |
| | `DoWhile` | `body`, `condition` |
| | `ForEach` | `name`, `elemType`, `source`, `body`, `arraySource`（Sema 标注数组或 Iterable） |
| | `Break` / `Continue` | 抛 `BreakSignal` / `ContinueSignal` |
| | `Return` | `value`，抛 `ReturnSignal` |
| | `Throw` | `value`，抛 `ZThrowSignal(eval(value))` |
| | `Try` | `body`, `catches: List<Catch>`, `finallyBlock` |
| | `Catch` | `types`, `resolvedNames`, `name`, `body`（`Try` 的子节点） |
| | `Assert` | `condition`, `message`（`Assertions.enabled()` 时实例化 `std.lang.AssertionError`） |
| | `Synchronized` | `lock`, `body` |
| | `SuperCall` / `ThisCall` | `args`，构造器首句的父/本类构造委托 |
| Expr（18） | `Literal` | `value`, `type` |
| | `Var` | `name`, `staticImportOwner` |
| | `This` / `Super` | `this` / `super.method(...)` 的目标 |
| | `Binary` / `Unary` | `left`, `op`, `right` / `op`, `operand` |
| | `Assign` | `target`, `op`, `value` |
| | `Call` | `callee`, `args`, `typeArgs`, `varargsPack/varargsElemType/varargsFixed`, `staticImportOwner` |
| | `FieldAccess` | `object`, `name`, `arrayLength` |
| | `New` | `className`, `args`, `typeArgs`, `diamond`, `enclosingInstance`, `anonymousBody` |
| | `Cast` | `type`, `value` |
| | `Ternary` | `condition`, `thenExpr`, `elseExpr` |
| | `Postfix` | `target`, `op`（`++`/`--`） |
| | `ArrayNew` | `elementType`, `size` |
| | `ArrayInit` | `elementType`, `elements` |
| | `Index` | `target`, `index` |
| | `ArrayLength` | `target` |
| | `Lambda` | `params`, `body`, `block`, `interfaceName`, `samName`, `captured`, `samParamTypes`, `functionName` |

### 6.3 五条执行分派与真实节点名对照

```text
exec(Stmt) / eval(Expr) 递归驱动整棵树
├─ Ast.Call（不是 CallExpr）
│   ├─ evalCall 首查 NativeRegistry.contains(nativeName)
│   │    └─ Entry.fn.invoke(args, new Context(out, table(), annotations, natives))
│   │       ※ ExternDecl 只负责在加载期声明签名并通过 Sema.checkExtern 校验
│   └─ 否则分层分派：print / 顶层函数 / 静态导入 / callMethod / super.f() / 接口默认 / lambda
├─ Ast.New（不是 NewExpr）
│   └─ eval(args) → Interpreter.newObject → heap.alloc 或 table().allocateOid()
│      → table().put(ZObject) → runConstructor（父→字段→体）
├─ Ast.FieldAccess（不是 FieldExpr）
│   ├─ 静态字段：staticFieldOwner → ensureInitialized → staticStore.get/set
│   └─ 实例字段：object.fields.get(name) / put(name, value)（按名 Map）
├─ Ast.Return / Ast.Throw
│   └─ ReturnSignal / ZThrowSignal；Try 按 thrown.isInstanceOf(target) 匹配 Catch，finally 总执行
│      ※ 底层 RuntimeException 经 wrapRuntimeFailure 包装成 Z 异常对象，catch(Exception) 可捕获
└─ Ast.Assert / Ast.Synchronized / Ast.ForEach …
    └─ 均在同一 exec 的分派链中；ByteCode 编译器逐个对应生成指令
```

### 6.4 新线程与锁怎么执行

**新线程**（`stdlib/std/concurrent/Thread.z` → `NativeRegistry` → `ZThreads`）：

```text
Z 代码：new std.concurrent.Thread("ClassName.staticMethod").start()
  ↓ Thread.start() → extern concurrent.threadStart(String target)
  ↓ NativeRegistry.Entry.fn → ThreadLauncher.start(target)
  ↓ ZThreads.start(target)
      ├─ id = nextId.getAndIncrement()（AtomicLong）
      ├─ new Thread(() -> gate.read(() -> {
      │      Interpreter child = new Interpreter(program, out, heap, instanceCount,
      │              storeSupplier, natives, bridgeSupplier.get(), staticStore);
      │      child.callTarget(target);          ← 无参顶层函数或 ClassName.staticMethod
      │      catch ZThrowSignal/RuntimeException → 输出到 out，不传播主线程
      │      finally heap.removeRootSource(child.rootSource());
      │  }), "z-thread-" + id)
      ├─ threads.put(id, thread); thread.start(); return id;
```

- **独立的是调用帧**：每个 Z 线程新建 `Interpreter`，因此 `activeEnvs`（`ArrayDeque<Env>`）、`call` 栈互不干扰；`Vm` 路径对应 `ThreadLocal<Deque<Frame>> activeFrames`。
- **共享的是状态**：`program`、`ObjectHeap / ObjectTable`、`StaticStore`、`Monitors`、`NativeRegistry`、`ExecutionGate`。`ZThreads` 构造时通过 `NativeRegistry.withThreads(this, base)` 注入 `threadStart / threadJoin / threadAlive / threadActiveCount / sleep / yield / mutex*`。
- **join / alive**：`concurrent.threadJoin(id)` → `thread.join()`；`threadAlive` / `threadActiveCount` 查 `ConcurrentHashMap<Long, Thread>`。

**锁（三层）**：

| 层 | 持有者 / 实现 | 语义 |
| --- | --- | --- |
| 语言级 `synchronized` | `Ast.Synchronized` → `Monitors.enter/exit(lock)`；`Monitors.lockOf` 取 `ZObject.monitor` 或 `ZArray.monitor`（都是公平 `ReentrantLock(true)`） | 按对象身份绑定、同线程可重入；`finally` 保证退出释放；非当前线程解锁抛 `IllegalMonitorStateException` |
| 编译/VM 级 | `Compiler` 生成 `MONITOR_ENTER` / `MONITOR_EXIT`；`Vm.Frame.monitors: List<MonitorScope>` | 记录锁作用域，`break/continue/return/异常` 跳出时 `releaseMonitors` / `releaseAllMonitors` 按栈释放，避免异常路径死锁 |
| 标准库互斥 | `std.concurrent.Mutex` → `concurrent.mutexLock/mutexUnlock/mutexTryLock` | 直接复用 `ZObject.monitor.tryLock()`，与 `synchronized` 同一把锁 |
| 宿主执行门 | `ExecutionGate`（`ReentrantReadWriteLock(true)`）：`read / write / atSafepoint` | 多读者并发、单写者独占；`EngineKernel` 执行与 Z 线程入口都在 `gate.read`，加载/改类/GC 在 `gate.write`（GC 安全点） |
| 类初始化锁 | `StaticStore.initLock(className)` + `synchronized` | 首次访问类时先父后子初始化，`<clinit>` 只执行一次 |

**一句话**：新线程 = 独立 `Interpreter` 调用帧 + 共享对象表/静态存储/监视器 + `gate.read` 并发读；锁 = 对象身份绑定的可重入 `ReentrantLock`，源码直跑靠 `Monitors.enter/exit` 的 `try/finally`，VM 靠 `MONITOR_ENTER/EXIT` 与 `Frame.monitors` 栈清理，宿主级再叠一层 `ExecutionGate` 读写门。

## 7）依据 AST 获取指定类完整持有结构树（`/embed/tree`）

前面几节是「人读源码梳理出的类持有树」；这一节是**运行时依据 AST 自动推导同一棵树**的实现，使内嵌 Web 示例能展示多类结构并随 SQL 改类同步变化。

### 7.1 分层落点（严格按模块边界）

```text
z.lang.AstHoldingTree                 ─ 纯 AST 遍历器（只依赖 z.lang / z.lang.ast）
  ├─ Options{maxDepth, includeMethods, includeInherited}
  ├─ build(rootClass, Collection<Ast.ClassDecl>, Options) → Map<String,Object>
  ├─ referenceTypes(ZType)            ─ 提取 REF/ARRAY/WILDCARD/泛型实参中的引用类名
  └─ Scanner                          ─ 遍历全部 18 Stmt + 18 Expr 收集 new/local/call 附加边
        ▲
z.engine.ZEngine.loadedClassDeclarations()  ─ 暴露内核已装入 Ast.Program.classes + 类库签名
        ▲
z.embed.ZEmbed.holdingTree(class, depth, methods) ─ 嵌入门面，默认 depth=6
        ▲
z.web.ZEmbedService.holdingTree(...)  ─ 宿主编排
        ▲
GET /embed/tree?class=...&depth=...&methods=...  ─ HTTP 边界，只做参数转换
```

### 7.2 口径：字段持有为主，方法实现可展开

| 边 `via` | 来源 | 是否默认 |
| --- | --- | --- |
| `field` | `Ast.ClassDecl.fields` → `FieldDecl.type` 的引用类型（含数组元素、泛型实参、通配符上界） | **默认开启，优先展开** |
| `new` | 方法体 / 构造器里的 `Ast.New.className` | `methods=true` |
| `local` | `Ast.VarDecl.type`、`ForEach.elemType`、`Catch.types`、`Cast`、`ArrayNew/ArrayInit` | `methods=true` |
| `call` | `Ast.Call` 的 `FieldAccess` 链解析到当前类字段或局部变量类型（如 `this.repository.save()` → `OrderRepository`） | `methods=true` |
| `extends` / `implements` | `ClassDecl.superClass` / `interfaces` | `includeInherited=true` |

每个节点返回 `class / depth / superClass / interfaces / fields / children`（`methods=true` 时追加 `methods` 摘要）；每条边返回 `via / label / type / method / cycle / truncated / resolved / builtin / node`。同一递归路径再次遇到目标类标 `cycle=true` 停止展开，深度达到 `maxDepth` 标 `truncated=true`，`String` 标 `builtin=true` 作为叶子。

### 7.3 内嵌 Web 多类示例

`zlang-web/src/main/resources/embed-init.sql` 在固定 `Greeter`（`@1`）之外初始化 6 个类：

```text
OrderService
├─ [field] repository → OrderRepository
│  └─ [field] store → OrderStore
│     └─ [call] save:store() (method: save) → OrderStore
├─ [field] pricing → PricingEngine
├─ [new] submit:new OrderItem (method: submit) → OrderItem
│  └─ [field] price → Money
└─ [call] submit:repository() (method: submit) → OrderRepository
```

Web「内嵌」页签「⑥ 多类持有结构树（AST）」卡片与一键演示第 11 步直接请求 `/embed/tree?class=OrderService&methods=true` 并渲染竖向树图；SQL 改类后经 `ZEmbed.sql → syncCatalogClasses → replSyncClasses` 更新 `Ast.Program`，下一次查询自动反映新字段与新方法体。

### 7.4 配套 SQL 探针修复

`ALTER CLASS ... ADD/REPLACE METHOD` 原探针只含当前类，导致方法体无法引用其他 SQL 类。`SqlEngine.probeExternalClasses(exclude)` 现把当前 Catalog 其余类与 `externalSignatures` 作为 `externalClasses` 传给 `Sema.check(probe, external, NativeRegistry.standard())`，与 `validateAll` 的全量校验口径一致；因此 `OrderRepository.save` 调用 `OrderStore.put` 可通过静态校验。另 `embed-init.sql` 对多类使用 `CREATE OR REPLACE CLASS ... FROM SOURCE` 一次性定义字段与方法，保证持久化重开重复执行初始化脚本幂等。
