# Z 语言：什么是事务型静态语言（TSL，Transactional Static Language）？—— 定义、提出者、完整实现原理与实战

> **Gitee 仓库地址（完整）**：<https://gitee.com/zhouzuoli/zlang>
>
> **标签**：`#Z语言` `#事务型静态语言` `#TSL` `#数据库事务` `#静态类型检查` `#热更新` `#Spring` `#嵌入式` `#Groovy` `#zlib`
>
> **摘要**：运行时改代码并不稀奇，难的是「改完仍通过静态证明、改坏了能一键退回、堆里的老对象不用重建」。本文系统介绍 **Z 语言（事务型静态语言，TSL，Transactional Static Language）**：先给出 TSL 的定义、提出者与首创口径，再讲清它要解决什么问题、为什么要发明它、`v0.9.1-beta` 已经发明了什么；随后用 Spring 内嵌实时改类、AST 多类持有结构树、纯 Z 源码 Web 框架 `zlib` 三个真实 Demo 与完整实现链路拆解原理；最后回答「TSL 可以怎么发明、可以用什么语言写」。Apache-2.0 开源，Java 8 实现内核与运行时，可独立运行也可嵌入 Java / Spring。

---

## 作者介绍

**zhouzuoli（Gitee：zzli）**，Z 语言创始人、「事务型静态语言（TSL，Transactional Static Language）」首创概念提出者，MUCP（Model Unified Connection Protocol，模型统一连接协议）协议与 WWAIC（Whole-Week AI Engineering，全周项目 AI 工程）概念提出者，不依赖 Tomcat / Spring / MyBatis 的 Java Web 开发平台 CodeStats 作者。

---

## 一、先给定义：什么叫事务型静态语言（TSL）

### 1.1 一句话定义

> **事务型静态语言（TSL，Transactional Static Language）**：一门把**类定义、方法体源码与对象状态**统一纳入数据库级严格事务的静态类型语言——运行中可以通过结构化变更操作（如 SQL）在线改写类，**提交前必须经过完整静态类型检查**，**提交 / 回滚以事务边界原子生效**，**已持有对象的身份（OID）与字段值保持连续**，因此无需重启服务、也不必重建堆。

按这个定义，TSL 不是「动态语言 + 一个热更新插件」，也不是「数据库里存几段脚本再 eval」。它的落点是**语言内核的三个语义同时成立**：

| 必要条件 | 含义 | 缺了会怎样 |
|---|---|---|
| **① 静态类型检查** | 变更提交前，对全量类定义与方法体做统一的静态校验（类型、签名、继承、异常、外部签名白名单） | 错误留到运行期才暴露，线上改类等于赌运气 |
| **② 严格语义事务** | `BEGIN / COMMIT / ROLLBACK` 同时覆盖代码与对象；快照、WAL、类 `version` 使变更可提交、可回滚、可追溯 | 改到一半失败，代码已变、对象已变，回不到上一个正确状态 |
| **③ 运行中实时改类且对象连续** | 类与方法作为可查询、可改写的数据平面；改类只替换定义并同步执行表，对象按 OID 继续存活、按新版本分派 | 旧对象与新类不兼容，只能重建实例、迁移状态或重启服务 |

三者合起来才叫 TSL。只有 ① 是传统静态语言（Java / Go / Rust）；只有 ②③ 是动态脚本或存储过程；**三者在同一内核闭合，才是「事务型静态语言」**。

### 1.2 概念提出者与首创口径

**TSL 概念由 zhouzuoli（Gitee：zzli）在 Z 语言项目中提出**，其代表实现即 Z 语言 `v0.9.1-beta`。

口径必须说准，避免夸大：

- **「程序即数据」不是 Z 首创**：Lisp 的同像性、编译器把源码当数据结构、反射、`eval`、字节码热替换、数据库存储过程，早已让「运行中改程序」在技术上可行。
- **Z 首创的是这条收敛路线**：把「静态类型检查 + 数据库级严格事务 + 运行中实时改类」三者收进语言内核，让代码变更与对象变更共享同一套静态校验、同一事务、同一版本日志。也就是提出了**事务型静态语言（TSL）**这一语言分类与语义要求。

| 语言 / 机制 | 静态类型检查 | 运行中改类 / 方法 | 代码与对象同事务 | 改坏一键回滚 |
| --- | --- | --- | --- | --- |
| Java / C# / Go | 是 | 需字节码热替换 Agent，非语言原生 | 否 | 否 |
| Groovy / Python / Lisp | 否（动态 / 元编程） | 是（ClassLoader / `eval` / MOP） | 否，旧对象需迁移或重建 | 否 |
| 数据库存储过程 | 否（弱类型逻辑） | 是（DDL） | 通常 DDL 自动提交，代码与对象堆分离 | 通常不支持 |
| **Z（事务型静态语言，TSL）** | **是** | **是（SQL 实时改类，立即生效）** | **是（严格快照事务 + WAL）** | **是（类版本与对象一起回退）** |

### 1.3 它到底解决什么问题

一句话：**让静态类型语言获得「像改一条数据库记录那样安全地在线改类」的能力**。

- 对业务系统：规则、策略、计费、审批逻辑要频繁调整，但又不能停机、不能把已持有的会话对象重建、更不能把线上改坏；
- 对平台与插件系统：第三方代码要动态加载，又要隔离、可审计、可秒退；
- 对 Agent 自迭代：程序（或驱动它的 Agent）观测自己 → 改写自己 → 事务内验证 → 达标提交、不达标回滚，不重启、不重编译。

---

## 二、为什么要发明 Z 语言

### 2.1 静态与动态之间，那道一直没合上的门

「能在运行中改代码」和「改完还能正确运行」是两回事。工程里大家宁可「改文件 → 重新编译 → 重启部署」，是因为现有方案都缺一半：

| 缺什么 | 后果 |
|---|---|
| **没有严格语义事务** | 改到一半出错，代码已变、对象已变，回不到上一个正确状态 |
| **代码与对象状态分离** | 换了类或方法，堆里的老对象、GC、调用链是否一致，只能靠宿主和开发者赌 |
| **缺少提交前静态校验与版本控制** | 改完能否通过类型检查、改坏了退回哪个版本，没有语言级保证，失败命令还可能留下痕迹 |

于是长期形成两难：**静态语言有静态契约，却要付出重编译、重启部署的代价；动态语言能在线改，却没有静态契约与回滚**。

### 2.2 用数据库事务模型把两半合起来

数据库事务恰好提供了这套模型：精确声明改什么，`BEGIN / COMMIT / ROLLBACK` 保证要么全成、要么全不成，版本与命令日志让每次变更可追溯、可重放。

**Z 语言就是为回答这个提问而发明的**：把类与方法放进 SQL 数据平面，让代码变更与对象变更共享同一套静态校验、同一事务、同一版本日志；不是给语言外挂一个热更新功能，而是语言内核设计上的一次选择。

> **它是干啥的？** Z 语言（事务型静态语言，TSL）是一门可独立运行、也可嵌入 Java / Spring 的事务型静态语言，让运行中的类像改一条数据库记录那样被安全在线改写——提交前静态证明正确，改坏了事务一键回滚，已持有对象不重建，在线服务不重启。

它要回答的也不是「怎么热更新」，而是：**当静态类型语言获得数据库事务级的在线演化能力，语言能长出什么新能力？** 程序自迭代、在线策略、长会话热演化，都是这个提问的延伸。

---

## 三、现在发明了什么：v0.9.1-beta 已交付清单

先说清当前版本边界：**Z 语言（事务型静态语言，TSL，Transactional Static Language）首先是一门事务型静态语言**，以数据库级严格事务组织代码的在线演化，同时具备静态类型检查与类 Java 语法。当前 `v0.9.1-beta` 由 **Java 8 实现内核与运行时**，Apache-2.0 协议，核心 fat jar 不到 1 MB、零第三方依赖。

| 维度 | 已实现并实测 |
|---|---|
| 语言内核 | 8 种基础类型、类 / 接口 / 继承 / 泛型 / 方法重载 / 受检异常 / Lambda / 注解 / `synchronized` / `enum`；`Parser + Sema` 静态类型检查；214 个 Z 源码标准类（`z.stdlib 3.5.0`，ZBC3 v9）内嵌于单个 `z.jar` |
| 双执行路径 | 源码直跑（`Interpreter`）与编译执行（`Compiler → ZBC3 v9 → Vm`）共享同一 `ObjectTable`，一致性由测试保证 |
| TSL 事务内核 | 类定义、方法体源码与对象堆同处 SQL 数据平面；`BEGIN/COMMIT/ROLLBACK` 严格快照事务 + WAL + 快照恢复；`COMMIT` 前全量静态校验，失败一键回滚，老对象 OID 与字段值不变、服务不重启 |
| 嵌入式与 Spring | `ZEmbed` 统一 `inMemory()` / `persistent(Path)`，支持多套独立实例；启动 SQL 初始化类与固定 `@1` 对象，HTTP 接口拿对象后手动调用，SQL 改类后同一对象直接执行新代码 |
| 结构与可观测性 | Z + SQL 一体终端、运行态源码树、堆关系图、基于 AST 的多类持有结构树（`GET /embed/tree`）；`zdb` 内存关系表与 JDBC 桥接；Spring Boot Web 演示台「内嵌」页签 11 步一键演示 |
| 安全与测试 | `NativeRegistry` 173 个 `extern` 白名单，`--fs-root` / `--net` / `--process` 显式授权；JUnit 275 个用例（core 238、web 37，1 skipped）+ 61 个 Z 用例通过 |

发版产物（`dev.zlang` 组织标识，带版本号）：

| Maven 坐标 | 发行 jar | 用途 |
|---|---|---|
| `dev.zlang:zlang-core:0.9.1-beta` | `dev.zlang-zlang-core-0.9.1-beta.jar`（兼容别名 `z.jar`） | 语言内核 + zdb 数据引擎 + `ZEmbed` 嵌入式门面 |
| `dev.zlang:zlang-web-demo:0.9.1-beta` | `dev.zlang-zlang-web-demo-0.9.1-beta.jar` | Spring Boot Web 演示台，含「内嵌」实时改类 tab |

---

## 四、实践与 Demo：三份可运行的证据

### 4.1 Demo 一：Spring 里真实内嵌，同一对象不重启执行新代码

第一个证明来自 `zlang-web` 的真实 Spring Boot 服务：启动时用 SQL 初始化类与 Z 方法体，接口拿到带类信息的固定 `@1` 对象并手动调用；之后通过 SQL 接口改类方法，**同一个对象、同一个运行中的 HTTP 服务无需重启，下一次调用立即执行新代码**。

![内嵌 tab：默认脚本 → SQL 改类 → 同一对象执行新代码](https://gitee.com/zhouzuoli/zlang/raw/master/demos/screenshots/04-embed-live-reclass.png)

**（1）Java 宿主直接调（两行接入）**

```java
import z.embed.ZEmbed;
import z.runtime.ZObject;

try (ZEmbed embed = ZEmbed.inMemory()) {   // 或 ZEmbed.persistent(Paths.get(".zrun-embed"))
    embed.sql("CREATE OR REPLACE CLASS Greeter (version int DEFAULT 1);"
            + "ALTER CLASS Greeter ADD METHOD hello AS $$"
            + "public String hello(String name) { return \"v\" + this.version + \": hello \" + name; }$$;");

    ZObject obj = embed.newObject("Greeter");       // 宿主长期持有真实 ZObject 句柄 @1
    System.out.println(embed.call(obj, "hello", "Z"));      // v1: hello Z

    // 运行中通过 SQL 改类方法：经 Parser + Sema 全量校验后原子安装，对象不重建
    embed.sql("CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2);"
            + "ALTER CLASS Greeter ADD METHOD hello AS $$"
            + "public String hello(String name) { return \"v2: 你好 \" + name; }$$;"
            + "ALTER CLASS Greeter ADD METHOD times AS $$"
            + "public int times(int k) { return k * 2; }$$;");

    System.out.println(embed.call(obj, "hello", "Z"));      // v2: 你好 Z（同一句柄，新逻辑）
    System.out.println(embed.call(obj, "times", 21));       // 42（新增方法立即可用）
}
```

`ZEmbed` 是普通对象而非全局单例：`inMemory()` 纯内存、`persistent(Path)` 指定路径持久化，两套模式 API 完全一致，可并存多套独立实例（独立 Catalog / ObjectStore / ObjectHeap / Interpreter / Sema.Session / NativeRegistry），适配多租户与按 Session 隔离。

**（2）Spring 集成骨架**

```xml
<dependency>
    <groupId>dev.zlang</groupId>
    <artifactId>zlang-core</artifactId>
    <version>0.9.1-beta</version>
</dependency>
```

`ZEmbedService` 在 `@PostConstruct` 执行 `embed-init.sql` 并持有固定对象 `@1`；`ZEmbedController` 只做 HTTP 参数封装，语言、SQL 与存储规则全由 `zlang-core` 承担：

```java
@PostConstruct
public void init() throws IOException {
    for (SqlResult r : embed.sql(readInitSql(initSqlLocation))) {
        if (!r.ok()) throw new IllegalStateException("内嵌 Z 初始化 SQL 失败: " + r.error);
    }
    ZObject existing = embed.get(1);
    this.fixedObject = existing != null && fixedClass.equals(existing.className)
            ? existing : embed.newObject(fixedClass);
}

public synchronized Object callObject(long oid, String method, Object[] args) {
    ZObject target = oid == embed.oid(fixedObject) ? fixedObject : embed.get(oid);
    if (target == null) throw new IllegalArgumentException("对象不存在: @" + oid);
    return normalize(embed.call(target, method, args));
}
```

**（3）真实 HTTP 链路（服务启动后全程未重启）**

```bash
# ① 接口拿到固定对象（带 class、oid、fields）
GET http://127.0.0.1:8080/embed/object
# {"ok":true,"object":{"oid":1,"class":"Greeter","fields":{"version":1}}}

# ② 调用默认 Z 脚本逻辑
POST /embed/object/call  {"oid":1,"method":"hello","args":["Z"]}
# {"ok":true,"result":"v1: hello Z"}

# ③ 不重启服务，用 SQL 实时修改类方法并新增方法
POST /embed/sql  {"sql":"CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2); \
  ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return \"v2: 你好 \" + name; }$$; \
  ALTER CLASS Greeter ADD METHOD times AS $$public int times(int k) { return k * 2; }$$;"}

# ④ 同一 @1 对象立即执行修改后方法
POST /embed/object/call  {"oid":1,"method":"hello","args":["Z"]}   # v2: 你好 Z
POST /embed/object/call  {"oid":1,"method":"times","args":[21]}    # 42
```

启动 `dev.zlang-zlang-web-demo-0.9.1-beta.jar`，浏览器打开 `http://localhost:8080` → 顶层「内嵌」页签 → 点「▶ 一键演示完整流程」，按真实 HTTP 顺序跑完 11 步并逐步查看请求/响应；第 11 步展示多类持有结构树。

### 4.2 Demo 二：AST 多类持有结构树（看清「类持有谁」）

内嵌运行时启动 SQL 中除 `Greeter` 外，还定义了 6 个相互持有的 Z 类：

```text
OrderService
 ├─ repository : OrderRepository ── store : OrderStore ── put(OrderItem)
 ├─ pricing     : PricingEngine
 └─ submit(qty) : new OrderItem(new Money(0), 'A') → repository.save(item)
```

`AstHoldingTree` 只做纯 AST 遍历（不实例化、不执行方法），以**字段持有边为主线**，可选展开方法体里的 `new / local / call` 作为附加边，带路径环检测与最大深度限制：

```bash
GET /embed/tree?class=OrderService&depth=6&methods=true
# 返回 6 条边（2 条字段边 + 4 条方法实现附加边），含 via / label / type / method / cycle / truncated 等字段
```

它的用途是**可查询、可画图的类关系地图**：给内嵌 Web 示例自动成图、改类前后比对影响面、给文档与 AI 工具提供结构化上下文。它是内核之上的只读分析视图，删掉不影响语言执行。

### 4.3 Demo 三：zlib —— 纯 Z 源码实现的 Spring 式 Web 框架

如果只有「Spring 里嵌 Z」，容易被误解成「又一个 Java 规则引擎」。第二个证明 [`zlib`](https://gitee.com/zhouzuoli/zlib) 回答的是：**Z 语言能不能自己写出完整的后端服务，并且让服务本身在线改写运行？**

`zlang` 提供语言内核与嵌入式能力；`zlib` 是运行在 Z 语言之上的**应用与框架工程**——后端框架（Tomcat / Spring / Log / Util）与演示业务**全部由 Z 源码实现**，仅依赖 `lib/z.jar`；前端为原生 HTML / JS / CSS，1:1 迁移自 `zlang-web`。

```text
main.z
 └─ SpringApplication.run("z.demo")
     ├─ AnnotationConfigApplicationContext：注解扫描 → BeanDefinition → 实例化 → @Autowired 注入
     └─ Catalina：Server → Service → Connector(28080) → Engine → Host → Context(web)
         └─ ApplicationFilterChain(AccessLogFilter) → DispatcherServlet(28 个路由)
             └─ @RestController → DemoService → std.host.Host → z.host.DemoHost → 真实 ZHost 会话
```

框架层覆盖 `z/tomcat/`、`z/spring/`、`z/log/`、`z/util/`、`z/zdb/`、`z/demo/`；这里的控制器、Bean、业务逻辑、DAO 乃至框架组件本身**都是 Z 类**，因此都可以通过 SQL 事务实时改类方法、对新请求立即生效，校验失败一键回滚。

一键运行（访问 `http://127.0.0.1:28080`）：Windows 双击 `run.bat`、IDEA 运行配置 `Zlib Web Demo`、或命令行 `bash run.sh`（需 `--net`、`--process`、`--fs-root .` 显式授权）。

---

## 五、完整实现原理：一条链把 AST、类型检查、SQL 与事务接起来

### 5.1 加载类 → AST → 执行 → SQL 改类回流

Z 的实现收敛在两个汇聚点：**`Parser + Sema`**（语言前端与静态校验）与 **`ObjectTable / ObjectStore`**（对象表唯一契约）。

```text
Catalog.classes.get(name)
  ↓ ClassDef（name / version / source / fields / methods / origin）
SchemaSource.renderClass(def)
  ↓
Z 源码（字段声明 + 方法体源码）
  ↓ Lexer → Parser
Ast.Program（44 个具体 AST 节点：8 顶层 + 18 Stmt + 18 Expr）
  ↓ Sema 静态类型检查（类型 / 签名 / 继承 / 受检异常 / extern 白名单）
Interpreter（AST 解释） 或 Compiler → ZBC3 v9 → Vm（栈式字节码）
  ↓
ObjectTable（ObjectHeap 与 ObjectStore 共享 OID 序列）
```

**SQL 改类走的是同一套前端**：`Catalog` 中类定义与方法体源码由 `SchemaSource.renderClass` 渲染回完整 Z 源码，再交给 `Parser + Sema` 全量校验，而不是另写一套 SQL 语义解释。因此编译执行、源码直跑、SQL 实时改类三条路径不会出现规则漂移。

### 5.2 双执行路径共享同一对象堆

```text
                 ┌─ Interpreter（AST 解释执行） ─┐
Z 源码 → Parser + Sema ─┤                              ├─ 共享 ObjectTable / ObjectHeap / StaticStore / NativeRegistry
                 └─ Compiler → ZBC3 v9 栈式 VM ─┘
```

- **源码直跑**：解析 + 类型检查 + AST 解释，改 `.z` 文件即可热重载；
- **编译执行**：`.z` → `.zbc`（ZBC3 v9）→ 栈式 VM；
- **SQL 实时改类**：改 `Catalog` 里的 `ClassDef`，经同一前端校验后安装。

### 5.3 SQL 数据平面与严格快照事务

类定义、方法体源码、对象字段同在 `Catalog / ObjectStore`，由 `CommandLog`（WAL）与 `SnapshotStore` 负责持久化与恢复：

```text
BEGIN      复制 Catalog（含类定义与方法体源码）+ ObjectStore（对象堆）快照
  ↓        事务内 RUN 直接执行候选新代码，走同一套 Parser + Sema 校验
COMMIT     全量静态校验 → 写 WAL → 安装新状态 → 落全量快照
ROLLBACK   代码、对象、类 version 一并回到 BEGIN 之前；失败命令不写 WAL
```

实测一次失败回滚：

```sql
CREATE OR REPLACE CLASS TxDemo (v int DEFAULT 1);
INSERT INTO TxDemo (v) VALUES (42);
BEGIN;
ALTER CLASS TxDemo ADD METHOD guess AS $$public int guess() { return 0; }$$;
RUN CLASS TxDemo CALL guess();   -- @1 | OK | 0
ROLLBACK;
DESCRIBE CLASS TxDemo;
```

```text
class | version | fields | methods | objects
TxDemo | 1 | [v:int(slot=0,default=1)] | [] | 1
```

`ROLLBACK` 后类版本回到 `1`、`guess` 方法消失、`SHOW COMMANDS` 无事务内命令痕迹。**代码、对象、版本与 WAL 一起回退**，这是 Java 反射、Python monkey patch、Groovy `GroovyShell` 都不具备的语义保证。

### 5.4 改类为什么不重建对象；父类与函数去哪找

- **`new` 的顺序**：只分配一个 `ZObject`（一个 OID），先父后子初始化，构造器递归父字段；继承关系在加载期固化于 `Ast.ClassDecl.superClass / interfaces`、`Sema.Session.parentMap`、`Interpreter.directParents`、`Vm.resolvedParents`（SQL `ClassDef` 无 `extends` 字段，靠源码承载）。
- **父类函数查找**：沿 `directParents` 链向上找方法表；接口与继承在 `Sema` 阶段已完成静态校验。
- **改类保留对象**：每次 DDL 递增类 `version`，但改类只替换方法定义并同步解释器类表；对象仍以 OID 存在 `ObjectTable` 中，字段槽与字段值原样保留。下次按 OID 调用时按最新 `class version` 分派到新 `ClassDef`，不需要序列化迁移或重建堆。

### 5.5 线程与锁：新线程与主运行时的边界

`ZObject.monitor` 与 `ZArray.monitor` 各持有一把 `ReentrantLock(true)` 公平锁，通过 `Monitors.enter / exit` 与 VM 的 `MONITOR_ENTER / EXIT` 指令统一进出；`ExecutionGate` 读写门保证改类安装期间的执行一致性，`StaticStore` 管理类初始化锁。新线程 = 独立 `Interpreter` + 共享 `ObjectTable / StaticStore / Monitors / ExecutionGate`，因此锁对象与对象状态跨线程一致。

可运行示例 `examples/cookbook/06-locks-and-threads.z` 实测输出：`reentrant_tryLock=true / two_threads=200 / busy_tryLock=false / after_join_tryLock=true`。

### 5.6 native 桥接：白名单而非任意 Java 反射

Z 的 `extern` 不是 JNI，也不是任意 Java 反射：`NativeRegistry` 维护 173 个 `extern` 白名单，`Sema.checkExtern` 在编译期校验签名，解释器与 VM 的 `EXTERN` 指令共用同一 `Entry.fn`。文件、网络、进程能力默认关闭，需宿主显式传 `--fs-root` / `--net` / `--process` 授权；Java 侧资源在 Z 中只以 `long` 句柄存在，避免把任意对象图暴露给 Z 代码。宿主也可按需注册自定义 `extern`：

```java
NativeRegistry natives = NativeRegistry.standard();
natives.register("demo", "doubleOf", ZType.INT, ZType.INT,
        (a, c) -> ((Integer) a.get(0)) * 2);
// Z 中：extern int demo.doubleOf(int x);  →  print(demo.doubleOf(21));  // 42
```

### 5.7 AST 持有结构树：只读结构视图

`AstHoldingTree` 只依赖 `z.lang / z.lang.ast`，不依赖 runtime / compiler / engine / db；从指定根类递归展开字段持有边（组合关系），可选 `methods=true` 收集方法实现里的 `new / local / call` 附加边，可选 `extends / implements` 继承边，并用路径集合做环检测与 `maxDepth` 限制。因为不触碰运行时与事务状态，它在事务中、回滚后、改类前后都能安全调用。

---

## 六、可以怎么发明 TSL：方法、路线与实现语言

这一节回答「如果我想做一门 TSL，或者想沿 TSL 路线继续扩展，具体怎么落地」。

### 6.1 一个 TSL 最小闭环需要五个部件

**不必一上来从零写全部底层基础设施**——可以先在已有运行时、数据库或编译器框架上把 TSL 语义跑通，再逐层替换。五个部件缺一不可：

| 部件 | 要做什么 | Z 的对应实现 |
|---|---|---|
| ① 统一前端 | `Lexer → Parser → AST → Sema`，所有代码变更走同一套静态检查 | `Ast.java` 44 节点，`Parser + Sema` 唯一汇聚点 |
| ② 代码即数据的存储 | 类定义、方法体源码、对象实例放在同一套可查询存储里 | `Catalog / ClassDef` + `ObjectStore` |
| ③ 严格快照事务 | `BEGIN` 快照、`COMMIT` 先校验再写 WAL 后安装、`ROLLBACK` 代码与对象一起回退 | `txCatalog / txStore` + `CommandLog` + `Snapshot` |
| ④ 版本化改类与 OID 连续 | 类 `version` 递增，改类只替换定义并同步执行表，对象保留 OID 与字段值 | `ClassDef.version` + `ObjectTable` + `Interpreter` 类表同步 |
| ⑤ 能力与隔离边界 | 外部能力走白名单与显式授权，避免动态代码越权 | `NativeRegistry` + `--fs-root/--net/--process` |

最小可行顺序建议：**先做 ①②④（能改类且老对象不丢）→ 再补 ③（可回滚）→ 最后补 ⑤（可安全对外）**。先有一条端到端可演示链路，再逐步加深，比先铺开整个基础设施更容易验证设计是否正确。

### 6.2 Z 的五阶段演进路线

| 阶段 | 版本 / 目标 | 重点（规划方向，非已交付能力） |
|---|---|---|
| 第一阶段 | **Java 内嵌 + 动态改类与生态落地**（`v0.9.x`） | `ZEmbed` 嵌入 Java / Spring，运行中 SQL 动态改类、老对象不重建、不重启；以纯 Z 源码实现 `zlib`（容器 / IoC / MVC / 日志 / zdb），可承载 Java Web 项目并对任意类动态修改；Agent 自迭代链路（观测 → 改写 → 静态校验 → 提交 / 回滚）稳定 |
| 第二阶段 | **`v1.0` 正式版** | 稳定核心 API（`ZEngine` / `ZEmbed` / ZBC3 v9 / SQL 数据平面），收敛已知边界与兼容性 |
| 第三阶段 | **多语言内嵌探索** | 将嵌入式动态改类内核扩展到 Python、Go、Rust、JavaScript 等主流语言宿主 |
| 第四阶段 | **C 实现内核与标准库** | 用 C 重写内核与标准库，去掉 JVM 依赖，提供原生级运行与独立发行形态 |
| 第五阶段 | **通用语言** | 补齐跨平台工具链、包管理与生态，面向通用场景 |

### 6.3 可以用什么语言写

**TSL 是语言设计路线，不绑定实现语言**。Z 语法、类型系统与事务语义与实现语言解耦；当前用 Java 8 是工程选择，不是语言边界。不同宿主语言各有取舍：

| 实现语言 | 适合做什么 | 主要取舍 |
|---|---|---|
| **Java（Z 当前选择）** | 直接嵌入 Java / Spring 宿主，GC、异常处理与工具链成熟，最快验证内核语义 | 依赖 JVM；启动与内存占用高于原生实现 |
| **C** | 无运行时依赖、原生级性能、可独立发行单文件内核（Z 第四阶段目标） | 手写内存管理、异常与 Unicode / 字符串处理成本高，安全边界要格外谨慎 |
| **C++ / Rust** | 接近原生的性能与资源控制，Rust 的所有权模型利于隔离边界 | 与 Java 生态互操作成本较高，嵌入现有 JVM 服务不如 Java 直接 |
| **Go** | 并发模型与单二进制分发友好，适合做独立服务形态 | GC 与反射能力、嵌入 JVM 宿主需额外桥接 |
| **C# / .NET** | 可嵌入 .NET 宿主，复用 CLR 生态 | 与 Java 宿主体系不互通 |
| **Python / JavaScript** | 适合做语言原型、教学演示、脚本化嵌入与快速验证 AST / 事务语义 | 原生性能与静态类型基础设施弱，适合验证设计而非最终高性能内核 |

选择标准其实很朴素：**要嵌入谁，就优先用谁的宿主语言实现第一版；要独立发行与原生性能，再考虑 Rust / Go / C**。Z 的顺序正是「先 Java 嵌入验证 → 多语言内嵌 → C 内核与标准库 → 通用语言」。

### 6.4 一条务实的发明路径

1. 明确语义契约：先写下 TSL 定义与「提交前静态校验 + 事务原子性 + OID 连续」三条不变量；
2. 做出最小闭环：一个能解析的类、一个 AST 解释执行器、一条 `ALTER CLASS ADD METHOD $$...$$` 改类链路、一个固定对象句柄；
3. 把校验与事务接上：`COMMIT` 前全量 `Parser + Sema`，`BEGIN` 快照、`ROLLBACK` 同时回退代码与对象；
4. 用真实业务验证：Spring 内嵌 + 固定对象不重启执行新代码，再验证纯自身语言能写出完整服务；
5. 补安全边界、版本日志、可视化与可观测性，最后再谈性能优化与多语言移植。

---

## 七、横向对比：和各种动态方案比，便利到底在哪

| 维度 | Java 热替换（JVM TI / Agent） | Groovy（`GroovyShell` / `GroovyClassLoader` / JSR-223） | Python `eval` / `exec` | 数据库存储过程 | **Z 内嵌 + SQL** |
|---|---|---|---|---|---|
| 改代码是否需重启 | 常需重启或受限重定义 | 不需重启，但需重建脚本类或 ClassLoader | 不需重启 | `CREATE OR REPLACE` 不需重启 | **不需重启，一条 SQL 改类方法** |
| 静态类型检查 | 编译期检查，热替换后一致性难保证 | 动态类型为主（`@CompileStatic` 可局部缓解），错误多在运行期暴露 | 动态类型，运行期报错 | 取决于过程语言 | **提交前全 Catalog 经 `Parser + Sema` 静态校验** |
| 代码与已有对象 | 老对象与新类版本兼容性需自行保证 | 换 ClassLoader 后旧实例与新类不兼容，要重建/迁移 | 无类/对象结构模型 | 代码与表数据分离 | **同一 `@1` 保留 OID 与字段值，按新版本分派** |
| 事务与回滚 | 无语言级代码事务 | 无内建回滚，改坏需自行恢复脚本与实例 | 无 | 多数 DDL 自动提交 | **`BEGIN/COMMIT/ROLLBACK` 同时覆盖类、方法体、对象与 WAL** |
| 版本与审计 | 依赖外部构建/发布系统 | 需自建脚本版本表与失效策略 | 无 | 部分数据库支持 | **类 `version` + `SHOW COMMANDS` 可追溯重放** |
| 运行模式 | 依附现有 JVM 进程 | 需引入 Groovy 运行时与类库隔离 | 另起进程或嵌入解释器 | 需数据库 | **纯内存 / 指定路径持久化，可并存多套实例** |
| 宿主集成成本 | 构建/Agent 链路复杂 | 额外依赖 Groovy 运行时、缓存与 ClassLoader 管理 | 解释器嵌入成本 | 需数据库 | **不到 1 MB 零依赖 jar，两行接入** |

拆开说 Groovy：它做规则脚本、Jenkins Pipeline、Gradle 构建都很成熟，用 `GroovyShell` 加载新脚本也不需重启。但在「长期持有对象的业务服务里实时改类」这件事上，宿主通常还要自己补四件事：脚本缓存与 ClassLoader 泄漏治理、旧实例与新 Class 的兼容迁移、校验与回滚、代码与业务数据的一致提交边界。Z 把这几件事收进语言内核。

> **Groovy 让你在运行期「换脚本」；Z 让你在运行期「像改数据库记录一样改类，改坏了能回滚、老对象不用重建」。**

---

## 八、适用场景与缺点边界（诚实地说）

| 场景 | 为什么适合 Z | 落地方式 |
|---|---|---|
| **业务规则 / 策略热更新** | 风控阈值、计费公式、审批流规则频繁调整，改完需立刻生效且改坏可秒退 | Spring `@PostConstruct` 初始化规则类，运营侧通过 `POST /embed/sql` 改方法体，事务内先 `RUN` 验证再 `COMMIT` |
| **插件系统与平台扩展** | 第三方逻辑需动态加载，又要防止污染宿主与互相干扰 | 每租户/每插件一套 `ZEmbed.persistent(path)`，文件与网络默认拒绝，宿主按需授权 |
| **低代码 / 可视化配置后端** | 可视化配置与底层代码共用一套类型检查与事务边界 | 配置生成 DDL + Z 方法体，同一事务提交，失败自动回滚 |
| **Agent 自迭代 / 自修改系统** | Agent 可观测自身 `DESCRIBE CLASS` 与 `RUN` 反馈，生成候选方法体并在事务内验证 | 达标 `COMMIT`、不达标 `ROLLBACK`，见 `examples/self-evolution/AgentSelfEvolve.java` |
| **长连接 / 会话态服务** | Web Session 持有同一 `ZObject`，改类后无需重建会话对象 | 外部按 `oid + class` 持有句柄，调用时按最新类版本分派 |
| **教学与语言原型** | 单 jar、源码直跑、SQL 终端与 Web 演示台开箱即用 | 直接运行 `z.jar --shell` 或 Web 演示台观察类、对象、事务与 WAL |

**Z 语言（事务型静态语言，TSL）**是问题意识明确的探索性项目，不是要取代 Java 或 Groovy 的通用语言。当前 `v0.9.1-beta` 的边界需要提前说清楚：

1. **生态与工具链远不如成熟语言**：IDE 支持、调试器、构建生态、第三方库数量与 Java/Groovy 不在同一量级；标准库虽已有 214 个类，覆盖面仍在补齐。
2. **性能定位不是高吞吐计算**：解释执行与自研 VM 不具备 JVM JIT / HotSpot 的长期优化积累，适合策略、规则、编排类逻辑。
3. **与 JVM 互操作有限**：动态代理、FFI 与完整 Java 反射 API 尚未实现；宿主集成主要通过 `ZEmbed` 门面传值与调方法，复杂 Java 对象图需要显式适配。
4. **SQL 平面能力仍在演进**：SQL 数据平面与 zdb 关系表引擎尚未合并为同一 Catalog / 同一事务日志；暂不支持 `JOIN`、子查询、`ORDER BY` 与聚合；SQL `DEFAULT` 仅支持数字与单字符 `char`，不支持 String 字面量。
5. **部分 DDL 语义有约束**：`CREATE OR REPLACE CLASS ... FROM SOURCE` 目前只保留结构化字段与全参构造器，自定义无参构造器不保留；改类时通过 `ALTER CLASS ADD/REPLACE METHOD` 更稳妥。
6. **API 稳定性**：`docs/API-STABILITY.md` 中多数对外 API 仍标记 `experimental`，1.0 前不建议把内部 `z.db.data.*` 写死在业务代码里。
7. **并发持久化限制**：同一持久化目录不可并发打开两套 `ZEmbed`；多实例隔离应使用不同目录或纯内存模式。
8. **安全默认关闭**：文件与网络能力运行期默认拒绝，需宿主显式授权；另 `Json.quote` 尚未全局转义 `\r` / `\t`，输出含控制字符时需自行规范化。

---

## 九、5 分钟上手与推荐

```bash
# 方式一：直接下载 v0.9.1-beta 发行包（含两个 jar、启动脚本、源码与文档）
# dist/zlang-v0.9.1-beta.zip

# 方式二：从源码构建验证
git clone https://gitee.com/zhouzuoli/zlang.git
cd zlang
./mvnw clean verify

# 内核 CLI
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar --help

# 源码直跑
java -cp zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar z.SourceMain examples/v2/main.z

# Z + SQL 交互终端
java -jar zlang-core/target/z.jar --sql --fresh

# Web 演示台（重点看「内嵌」页签的 11 步一键演示）
java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.1-beta.jar
```

验证状态：`./mvnw verify` BUILD SUCCESS；JUnit 275 个用例（core 238、web 37，1 skipped）+ 61 个 Z 用例通过；双 jar 实测 `/embed/*` 全链路 11 步与 `/embed/tree?class=OrderService&depth=6&methods=true` 均正常；`zlib` 可一键启动并完整复刻 26 个 `/api/*` 接口。

**推荐**：如果你正在做「规则要热生效、状态要连续、错误要可退回」的系统——在线策略、长会话服务、插件平台、Agent 自迭代，或者想研究一门把数据库事务、静态类型检查与 SQL 数据平面合入内核的语言，**推荐认真试一试 Z 语言（事务型静态语言，TSL）**：先看 `zlang-web` 的「内嵌」页签跑通 11 步实时改类与 AST 持有树，再跑 `zlib` 看纯 Z 源码如何撑起一个 Spring 式 Web 框架。它未必适合所有项目，但「事务型静态语言（TSL，Transactional Static Language）」这条路线，值得停下来看一眼。

---

**延伸阅读（完整链接）**

- Gitee 仓库与 README：<https://gitee.com/zhouzuoli/zlang>
- zlib（纯 Z 源码 Spring 式 Web 框架）：<https://gitee.com/zhouzuoli/zlib>
- v0.9.1-beta 发行说明：<https://gitee.com/zhouzuoli/zlang/blob/master/RELEASE-NOTES.md>
- Z 语法与 SQL 完整手册：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/Z-SYNTAX-SQL-COOKBOOK.md>
- 完整实现原理与类架构：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/PRINCIPLE-AND-CLASS-ARCHITECTURE.md>
- 完整类持有树结构图：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/Z-CLASS-HOLDING-TREE.md>
- 锁示例与完整类执行流程原理：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/Z-LOCK-AND-EXECUTION-PRINCIPLE.md>
- 嵌入式 API 文档：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/EMBEDDED-API.md>
- 内嵌完整 Java 示例：<https://gitee.com/zhouzuoli/zlang/blob/master/examples/embed/ZEmbedDemo.java>
- 给 AI 的入口索引：<https://gitee.com/zhouzuoli/zlang/raw/master/llms.txt>
