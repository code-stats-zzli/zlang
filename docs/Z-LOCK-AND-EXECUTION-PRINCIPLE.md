# Z 语言（事务型静态语言，TSL）· 锁示例与完整类执行流程原理

> 本文把「一段 Z 程序 / 一条 SQL 改类」从入口、加载、AST、执行、线程与锁到事务回流的完整链路，与**可实测运行的锁示例**放在同一份文档里。所有类名、字段名、方法名均对照 `zlang-core/src/main/java/z/` 真实源码核对；示例输出由 `v0.9.1-beta` 实测得到。

---

## 一、一句话本质与三个不变量

Z 语言（事务型静态语言，TSL，Transactional Static Language）让**代码**与**对象**共用同一套类型系统与同一张对象表，把「改代码」变成一条可静态校验、可事务回滚、可重放日志的 SQL 命令。整条链路只有两个汇聚点：

1. **`Parser + Sema`**：源码直跑、编译执行、SQL 改类校验都走同一条前端；
2. **`ObjectTable` / `ObjectStore`**：`new` 出来的对象与 SQL `INSERT` 的对象共享同一张表、同一 OID 空间、同一份快照事务。

三个不变量：**一条前端、一张对象表、一份快照事务**（`Catalog.copy()` + `ObjectStore.copy()` + WAL）。

---

## 二、锁示例：可重入、双线程竞争、跨线程 tryLock

源文件：[`examples/cookbook/06-locks-and-threads.z`](../examples/cookbook/06-locks-and-threads.z)

```z
// 06 · 线程与锁：synchronized 可重入、双线程竞争同一对象锁、跨线程 tryLock
import std.concurrent.AtomicInt;
import std.concurrent.Mutex;
import std.concurrent.Thread;

public class SharedCounter {
    public static AtomicInt total = new AtomicInt(0);

    public static void inc100() {
        for (int i = 0; i < 100; i++) {
            // 两个线程争的是同一个 SharedCounter.total 对象的 monitor
            synchronized (SharedCounter.total) {
                SharedCounter.total.incrementAndGet();
            }
        }
    }
}

public class BusyHolder {
    public static Mutex lock = Mutex.of();
    public static AtomicInt acquired = new AtomicInt(0);

    public static void hold() {
        synchronized (BusyHolder.lock) {
            BusyHolder.acquired.set(1);
            Thread.sleep(200);
        }
    }
}

public static void main() {
    // 1) 可重入：synchronized (mu) 与 mu.lock() 用的是同一个 ZObject.monitor
    Mutex mu = Mutex.of();
    synchronized (mu) {
        mu.lock();
        print("reentrant_tryLock=" + mu.tryLock());
        mu.unlock();
        mu.unlock();
    }

    // 2) 两个线程竞争同一把锁：A 持有、B 在 AQS 队列等待，join 后总数应为 200
    SharedCounter.total.set(0);
    Thread a = new Thread("SharedCounter.inc100");
    Thread b = new Thread("SharedCounter.inc100");
    a.start();
    b.start();
    a.join();
    b.join();
    print("two_threads=" + SharedCounter.total.get());

    // 3) 跨线程 tryLock：子线程持有 BusyHolder.lock 期间，主线程非阻塞获取失败
    Thread holder = new Thread("BusyHolder.hold");
    holder.start();
    while (BusyHolder.acquired.get() == 0) {
        Thread.yield();
    }
    print("busy_tryLock=" + BusyHolder.lock.tryLock());
    holder.join();
    print("after_join_tryLock=" + BusyHolder.lock.tryLock());
    BusyHolder.lock.unlock();
}
```

### 实测输出

```text
$ java -cp zlang-core/target/z.jar z.SourceMain examples/cookbook/06-locks-and-threads.z --stdlib
[加载] LoadResult{mode='source', files=1, classes=2, functions=1, reload=0}，内嵌标准类=215
reentrant_tryLock=true
two_threads=200
busy_tryLock=false
after_join_tryLock=true
```

### 逐段原理对照

| 示例片段 | 底层执行 |
|---|---|
| `synchronized (mu)` + `mu.lock()` | `Ast.Synchronized` → `Monitors.enter(mu)` → `mu.monitor.lock()`；`Mutex.lock()` 内 `concurrent.mutexLock(this)` 取的是**同一个 `ZObject.monitor`**，同线程重入计数 +1，所以 `tryLock()` 返回 `true` |
| `Thread("SharedCounter.inc100").start()` | `Thread.start()` → `extern concurrent.threadStart` → `ZThreads.start` → `gate.read` 内新建独立 `Interpreter`，`child.callTarget("SharedCounter.inc100")`；两线程各持独立 `activeEnvs`，共享 `ObjectTable` 与 `StaticStore` |
| `synchronized (SharedCounter.total)` | 两线程 `Monitors.lockOf(total)` 指向**同一个 `ZObject.monitor`（公平 `ReentrantLock(true)`）**；A 持有期间 B 进入 AQS 队列 `park` 阻塞；A 在 `finally` 中 `exit` 后 FIFO 唤醒 B；200 次自增无丢失 |
| `busy_tryLock=false` | 子线程在 `synchronized` 块内先置 `acquired=1` 再 `sleep(200)`，主线程检测到标志后调用 `tryLock()`，锁被另一线程持有，立即返回 `false`（非阻塞）；`join` 后锁释放，`tryLock()` 返回 `true` |

> **双模式边界**：`z.SourceMain` 通过 `EngineKernel` 装配 `ZThreads`，可直接跑本示例；独立 `z.vm.Main` CLI 的 `NativeRegistry` 默认 `NO_THREADS`，执行 `threadStart` 会抛「当前宿主未装配 Z 线程启动器；请通过 ZEngine 运行」。线程能力需通过 `ZEngine` / `ZEmbed` 宿主装配（`NativeRegistry.withThreads(ZThreads)`）。锁本身（`Monitors` / `MONITOR_ENTER`）在解释器与 VM 两条路径共用同一把对象锁，无此限制。

---

## 三、完整类执行流程原理（竖向总链）

```text
ZEmbed（入口门面：inMemory / persistent）
├─持有─ ZEngine → EngineKernel（组合根）
│        ├─ ExecutionGate（读写门）/ ObjectHeap / StaticStore
│        ├─ ZThreads（线程启动器，装配到 NativeRegistry）
│        └─ Interpreter（classes / directParents / activeEnvs / natives / bridge）
└─持有─ SqlEngine（SQL 数据平面）
         ├─ SqlParser / Catalog(ClassDef) / ObjectStore(implements ObjectTable)
         ├─ SchemaSource（ClassDef ⇄ Z 源码）/ CommandLog(WAL) / RuntimeDirectory
         ↓
[1] 加载：Parser.parse → Ast.Program → Sema.check → canonicalizeParents
         → Interpreter.classes + directParents / Compiler → Bytecode.ClassCode → Vm.resolvedParents
         ↓
[2] 方法体：MethodDecl.body = Block（Stmt 的子类）→ Stmt 树 → Expr 树
         ↓
[3] new：ensureInitialized(先父后子) → TypeHierarchy.collect → ObjectTable 分配 ZObject(oid)
         → runConstructor(父构造器 → 本类字段 → 本类构造器体)
         ↓
[4] 调用：callMethod(oid, name, args) → ObjectTable.get(oid) → classes.get(obj.className)
         → selectMethod 沿 parentOf 链找父类函数 → exec/eval 分派 + Monitors 加锁
         ↓
[5] 并发：ZThreads.start → 独立 Interpreter + gate.read；锁挂在 ZObject.monitor
         ↓
[6] SQL 改类回流：ALTER CLASS → 探针校验 + validateAll → COMMIT(WAL + 原子换引用)
         → syncCatalogClasses → Sema.Session.replaceClasses + Interpreter.installDeclarations
         → 老对象 oid / fields 不动，下次调用立即执行新 MethodDecl
```

### 1）加载期：父类关系何时、在哪里确定

父类**不是 `new` 时才解析**：

```text
Parser.parse(source) → Ast.Program（ClassDecl.superClass / interfaces）
  ↓ Sema.check
  ├─ Sema.Session.classes / parentMap：类声明表 + 直接父类型名
  ├─ canonicalizeParents()：把 superClass / interfaces 回写为全限定名
  └─ checkClass()：父类未定义 / 继承接口 / 继承 final / 循环继承 均在此报错
  ↓
解释路径：Interpreter.classes + Interpreter.directParents（含 bridge.libraryParents()）
编译路径：Bytecode.ClassCode.superClass / interfaces → Vm.resolvedParents
```

**父类存哪里**：

| 层 | 字段 | 内容 |
|---|---|---|
| AST | `Ast.ClassDecl.superClass` / `interfaces` | 直接父类名与接口名 |
| 语义 | `Sema.Session.parentMap` | 直接父类型名（传递闭包输入） |
| 解释执行 | `Interpreter.directParents` / `parentOf(cls)` | 解析后的全限定父类型名；`parentOf` 用 `resolveClassName(cls.superClass)` 查 `classes` |
| 编译/VM | `Vm.resolvedParents` | 同上，字节码形式 |
| 对象 | `ZObject.interfaces` | 父类型传递闭包（`TypeHierarchy.collect`），供 `isInstanceOf` / `catch` / 多态 |
| SQL 数据平面 | `Catalog → ClassDef` | **无 `extends` 字段**，`SchemaSource.renderClass` 渲染为无继承平铺类；继承来自源码类 / stdlib / 类库 |

### 2）`new` 的精确顺序与父类函数查找

```text
eval(Ast.New) → 求实参 → Interpreter.newObject(name, args)
① classDecl(name)（未命中 → resolveLibraryClass → bridge.newObject）；abstract 检查
② ensureInitialized(full)：先递归父类静态初始化 → 本类 static 零值 → 本类 <clinit>
③ TypeHierarchy.collect(directParents, full) → 父类型传递闭包
④ heap.alloc(full, parents) 或 table().allocateOid() → 唯一 ZObject(oid, className, interfaces) 入 ObjectTable
⑤ runConstructor：this(...) 委托 → 隐式/显式 super(...) 递归父构造器
   → 父构造器内 initFields(parent) 写父类字段 → 本类 initFields(cls) → 本类构造器体
⑥ 返回同一个 ZObject：父类字段扁平在同一 fields Map，全程只分配一次 oid
```

**父类函数查找**：静态期 `Sema.findMethodInClass` 沿 `superClass` 链收集候选并校验；运行期 `Interpreter.selectMethod(cls, name, args, false)` 沿 `for (p = cls; p != null; p = parentOf(p))` 收集 `p.methods` 与接口 default 方法，按参数运行时类型与 rank 选最优 `MethodDecl`；`super.f()` 按词法 `$class` 的 `parentOf` 起查，避免重写链递归。VM 期对应 `Vm.findMethod` 与 `INVOKE_SUPER`。

### 3）方法体 AST：Block / Stmt / Expr 与节点全集

`Ast.java` 只有两个抽象基类 `Ast.Stmt`、`Ast.Expr`；**`Block` 是 `Stmt` 的子类**（`List<Stmt> statements`），执行时建子 `Env(env)`。共 44 个具体节点：

- **顶层结构 8**：`Program`、`Annotation`、`ExternDecl`、`ClassDecl`、`FieldDecl`、`Param`、`MethodDecl`、`ConstructorDecl`
- **Stmt 18**：`Block`、`VarDecl`、`ExprStmt`、`If`、`While`、`For`、`DoWhile`、`ForEach`、`Break`、`Continue`、`Return`、`Throw`、`Try`、`Catch`、`Assert`、`Synchronized`、`SuperCall`、`ThisCall`
- **Expr 18**：`Literal`、`Var`、`This`、`Super`、`Binary`、`Unary`、`Assign`、`Call`、`FieldAccess`、`New`、`Cast`、`Ternary`、`Postfix`、`ArrayNew`、`ArrayInit`、`Index`、`ArrayLength`、`Lambda`

执行分派（`Interpreter.exec` / `eval`）：

```text
├─ Ast.Call      → evalCall：先查 NativeRegistry 白名单 → Entry.fn.invoke(args, Context)
│                  否则 print / 顶层函数 / 静态导入 / callMethod / super.f() / 接口默认 / lambda
│                  ※ ExternDecl 是程序顶层声明，编译期 Sema.checkExtern 校验，不是方法体节点
├─ Ast.New       → 求实参 → newObject → alloc / allocateOid → table().put → runConstructor
├─ Ast.FieldAccess → 静态字段 staticStore；实例字段 object.fields.get/put（按名 Map）
├─ Ast.Return / Throw → ReturnSignal / ZThrowSignal；Try 按 isInstanceOf 匹配 Catch，finally 总执行
└─ Ast.Synchronized → Monitors.enter/exit；对应 VM 字节码 MONITOR_ENTER / MONITOR_EXIT
```

### 4）线程与锁：两个线程争一把锁的原理

```text
std.concurrent.Thread.start()
  ↓ extern concurrent.threadStart(String target) → NativeRegistry.withThreads → ZThreads.start
  ├─ id = nextId.getAndIncrement()，new Thread("z-thread-" + id)
  ├─ 包在 gate.read(() -> { Interpreter child = new Interpreter(...); child.callTarget(target); })
  │    ├─ 独立：activeEnvs 调用帧、call 栈（VM 对应 ThreadLocal<Deque<Frame>> activeFrames）
  │    ├─ 共享：program、ObjectHeap/ObjectTable、StaticStore、Monitors、NativeRegistry、ExecutionGate
  │    └─ 异常子线程内捕获输出到 out，finally 移除 GC 根
  └─ threadJoin → thread.join()；threadAlive/activeCount 查 ConcurrentHashMap<Long, Thread>
```

**两线程竞争同一把锁**：

1. `ZObject.monitor = new ReentrantLock(true)`（`ZArray` 同样），**锁本体就是对象上的字段**，`Monitors.lockOf(lock)` 按对象身份取锁，没有全局锁表。
2. 线程 A 先 `Monitors.enter(obj)` → `lock()` 成功、持有计数 +1；线程 B 调 `lock()` 进入 AQS 队列 `park` 阻塞。
3. 同线程再次 `enter` 是重入（计数 +1），不会自锁；非持有线程调 `exit` 抛 `IllegalMonitorStateException`。
4. A 在 `finally` 中 `Monitors.exit(obj)` → `unlock()` 计数归零 → 公平 FIFO 唤醒等待最久的 B。
5. VM 路径由 `MONITOR_ENTER/EXIT` 与 `Vm.Frame.monitors: List<MonitorScope{lock,startPc,endPc}>` 管理，`break/continue/return/异常` 跳出时 `releaseMonitors` / `releaseAllMonitors` 按栈释放；与解释器共用同一把 `ZObject.monitor`。

**锁对象信息存哪里**：

| 信息 | 存放位置 |
|---|---|
| 锁本体 | `ZObject.monitor` / `ZArray.monitor`（`final ReentrantLock(true)`），随对象存在 `ObjectHeap` / `ObjectStore` |
| 持有线程、重入计数、等待队列 | JDK `ReentrantLock`（AQS）内部；`Monitors` 不另建映射 |
| VM 锁作用域 | `Vm.Frame.monitors`（`MonitorScope`），帧在 `ThreadLocal<Deque<Frame>> activeFrames` |
| 宿主执行门 | `ExecutionGate.lock`（公平 `ReentrantReadWriteLock`），`EngineKernel.gate` 持有 |
| 类初始化锁 | `StaticStore.initLocks: ConcurrentHashMap<String, Object>`，按类名惰性创建 |
| 持久化 | `ObjectStore.toJson()` 只写 `oid / className / fields`（`ZString` 另写 `value`），**不序列化 `monitor`**；重启后重建对象并重新 `new` 锁 |

### 5）SQL 改类回流与在线演化

```text
ZEmbed.sql("ALTER CLASS ...") → SqlEngine.sql → SqlParser.parseOne → SqlAst.AlterClass
  ├─ cloneDef(def) → version + 1
  ├─ SchemaSource.renderClass(def) → Parser + Sema 探针校验
  ├─ BEGIN → txCatalog / txStore 深拷贝；ROLLBACK → 丢弃副本
  └─ COMMIT → validateAll → appendLog(WAL) → Catalog.put(next) 原子换引用
  ↓ ZEmbed.syncCatalogClasses() → EngineKernel.replSyncClasses(defs)
     ├─ Sema.Session.replaceClasses(defs)      ← 类型表 / parentMap 替换（失败回滚）
     └─ Interpreter.installDeclarations(defs)  ← classes / directParents 替换
  ↓ 下一次 callMethod：按 ZObject.className 查最新 ClassDecl，老对象 oid / fields 原样不动
```

---

## 四、关键类字段速查

| 类 | 关键字段 | 职责 |
|---|---|---|
| `ZEmbed` | `sql`, `engine`, `runtimeDir`, `sources` | 嵌入式门面，持有 SQL 与引擎两侧 |
| `ZEngine` | `kernel`, `library`, `dependencies` | 对外引擎门面 + `ReplSession` |
| `EngineKernel` | `gate`, `program`, `interpreter`, `heap`, `library`, `dependencies`, `replSession` | 组合根，装配 `ZThreads` |
| `Interpreter` | `classes`, `directParents`, `functions`, `storeSupplier`, `heap`, `staticStore`, `natives`, `bridge`, `activeEnvs`, `globalEnv` | AST 解释、类表与分派 |
| `ObjectHeap` | `objects`, `rootSource` | `synchronized alloc/collect`，标记-清除 GC |
| `ZObject` | `oid`, `className`, `interfaces`, `fields`, `marked`, `monitor` | 统一对象身份与锁 |
| `Monitors` | 无状态，`lockOf` 取 `ZObject/ZArray.monitor` | `synchronized` 监视器入口 |
| `ExecutionGate` | `lock: ReentrantReadWriteLock(true)` | 多读单写、GC 安全点 |
| `ZThreads` | `nextId`, `threads`, `program`, `staticStore`, `gate`, `natives` | Z 线程启动与 join |
| `SqlEngine` | `dir`, `catalog`, `store`, `txCatalog`, `txStore`, `logSeq`, `inTransaction` | SQL 数据平面与快照事务 |
| `Catalog` / `ClassDef` | `classes: Map<String, ClassDef>` / `name`, `version`, `source`, `fields`, `methods` | 结构化类目录（无 `extends`） |
| `Sema.Session` | `classes`, `parentMap`, `shortNames`, `functions` | 静态类型表与增量替换 |

---

## 五、边界与验证

- **线程装配**：`z.vm.Main` 裸 CLI 无 `ZThreads`，线程示例请用 `z.SourceMain` 或 `ZEngine` / `ZEmbed`。
- **死锁**：Z 不做循环等待检测，两线程以相反顺序锁两个对象仍可能死锁；非阻塞尝试用 `std.concurrent.Mutex.tryLock()`。
- **并发事务**：同一引擎同一时刻只允许一个活动事务；同一持久化目录不可并发打开两套引擎或多进程。
- **验证命令**：
  ```bash
  java -cp zlang-core/target/z.jar z.SourceMain examples/cookbook/06-locks-and-threads.z --stdlib
  ```
  预期输出：`reentrant_tryLock=true`、`two_threads=200`、`busy_tryLock=false`、`after_join_tryLock=true`。

**延伸阅读**：[完整类持有树结构图](Z-CLASS-HOLDING-TREE.md) · [原理与完整类结构架构](PRINCIPLE-AND-CLASS-ARCHITECTURE.md) · [Z 语法与 SQL 完整手册](Z-SYNTAX-SQL-COOKBOOK.md) · [嵌入式 API](EMBEDDED-API.md)
