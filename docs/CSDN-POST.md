# Z 语言：第一门事务型静态语言（TSL，Transactional Static Language）—— 数据库事务级实时改类，Spring 内嵌与纯 Z Web 框架双实战

> **标签**：`#Z语言` `#事务型静态语言` `#TSL` `#数据库事务` `#静态类型检查` `#热更新` `#Spring` `#嵌入式` `#Groovy` `#zlib`
>
> **摘要**：运行时改代码不难，难的是「改完还能通过静态证明、改坏了能一键退回、老对象不用重建」。本文基于已发布的 **Z 语言（事务型静态语言，TSL）v0.9.1-beta**（Apache-2.0），介绍世界第一门「事务型静态语言（TSL，Transactional Static Language）」：把数据库级严格事务与静态类型检查一并合入语言内核。用**两个真实运行案例**证明它不是纸上概念——一是 Spring Boot 中内嵌使用、固定 `@1` 对象经 SQL 改类后不重启即执行新代码；二是 [`zlib`](https://gitee.com/zhouzuoli/zlib) 用纯 Z 源码写出的 Spring 式 Web 框架与完整演示台。并拆解实现原理、横向对比 Groovy / Java 热替换 / Python `eval` / 存储过程，给出适用场景与缺点边界。

---

## 作者介绍

**zhouzuoli（Gitee：zzli0）**，Z 语言创始人、世界第一门「事务型静态语言（TSL，Transactional Static Language）」首创概念提出者，MUCP（Model Unified Connection Protocol，模型统一连接协议）协议与 WWAIC（Whole-Week AI Engineering，全周项目 AI 工程）概念提出者，不依赖 Tomcat / Spring / MyBatis 的 Java Web 开发平台 CodeStats 作者。

---

## 一、为什么发明 Z 语言：静态与动态之间，那道一直没合上的门

「程序即数据」不是新概念：Lisp 的同像性、编译器、反射、`eval`、字节码热替换，早已让「运行中改程序」在技术上可行。

但工程里大家仍然宁可「改文件 → 重新编译 → 重启部署」。原因在于：**「能改」不等于「改完还能正确运行」**。

| 缺什么 | 后果 |
|---|---|
| **没有严格语义事务** | 改到一半出错，代码已变、对象已变，回不到上一个正确状态 |
| **代码与对象状态分离** | 换了类或方法，堆里的老对象、GC、调用链是否还一致，只能靠宿主和开发者赌 |
| **缺少静态校验与版本控制** | 改完能否通过类型检查、改坏了退回哪个版本，没有语言级保证，失败命令还可能留下痕迹 |

于是形成了长期的两难：**静态语言有静态契约，却要付出重编译、重启部署的代价；动态语言能在线改，却没有静态契约与回滚**。两边各占一半，始终没有合起来。

而数据库事务恰好提供了这套模型：精确声明改什么，`BEGIN / COMMIT / ROLLBACK` 保证要么全成、要么全不成，版本与命令日志让每次变更可追溯、可重放。

**Z 语言（事务型静态语言，TSL，Transactional Static Language）就是为回答这个疑问而发明的**：把类与方法放进 SQL 数据平面，让**代码变更与对象变更共享同一套静态校验、同一事务、同一版本日志**。这不是给语言外挂一个热更新功能，而是语言内核设计上的一次选择。

> **它是干啥的？** 一句话：**Z 语言（事务型静态语言，TSL）**是一门可独立运行、也可嵌入 Java / Spring 的事务型静态语言，让运行中的类能像改一条数据库记录那样被安全地在线改写——提交前静态证明正确，改坏了事务一键回滚，已持有对象不重建，在线服务不重启。

**首创口径要说准**：「程序即数据」并非 Z 首创；**Z 语言（事务型静态语言，TSL，Transactional Static Language）**首创的是**把「数据库级严格事务 + 静态类型检查 + 运行中实时改类」三者收敛为语言内核的原生能力**，即世界第一门事务型静态语言（TSL）。

| 语言 / 机制 | 静态类型检查 | 运行中改类 / 方法 | 代码与对象同事务 | 改坏一键回滚 |
| --- | --- | --- | --- | --- |
| Java / C# / Go | 是 | 需字节码热替换 Agent，非语言原生 | 否 | 否 |
| Groovy / Python / Lisp | 否（动态 / 元编程） | 是（ClassLoader / `eval` / MOP） | 否，旧对象需迁移或重建 | 否 |
| 数据库存储过程 | 否（弱类型逻辑） | 是（DDL） | 通常 DDL 自动提交，代码与对象堆分离 | 通常不支持 |
| **Z（事务型静态语言，TSL）** | **是** | **是（SQL 实时改类，立即生效）** | **是（严格快照事务 + WAL）** | **是（类版本与对象一起回退）** |

**三件事在同一内核闭合**：① 事务保证「改错了能完整退回」；② 静态类型检查保证「改之前就能证明正确」；③ SQL 数据平面保证「改完老对象继续执行、服务不中断」。

---

## 二、Z 语言是什么：v0.9.1-beta 开箱即用的事务型内核

先说清楚：**Z 语言（事务型静态语言，TSL，Transactional Static Language）首先是一门事务型静态语言**——以数据库级严格事务为内核组织代码的在线演化，而非某个框架的热部署插件，也不是 JSON 规则解释器；它同时具备静态类型检查与类 Java 语法。

- **语法**：类 Java 风格，支持 `byte/short/int/long/float/double/char/boolean` 八种基础类型，类、字段、构造器、方法重载、继承、接口、泛型、Lambda、受检异常、`synchronized`、`enum`、注解、`try-with-resources`、自动装箱拆箱。
- **单一内核、三条路径一致**：编译执行（`.z` → `.zbc` → 栈式 VM）、源码直跑（解析 + 类型检查 + AST 解释）、SQL 实时改类（DDL 渲染成 Z 源码 → 同一 `Parser + Sema`）共享同一 AST、类型系统与对象堆，不会出现两套规则漂移；解释与字节码双模式一致性由测试保证。
- **标准库内嵌**：214 个 Z 源码标准类（`z.stdlib 3.5.0`，ZBC3 v9），覆盖 `std.lang`、`std.util`（Java 8 全部 43 个函数式接口）、`std.time`、`std.io`、`std.net`、`std.json`、`std.concurrent`、`std.reflect` 等。
- **开箱即用**：Java 8 实现，不到 1 MB 的零第三方依赖核心 fat jar，不需要外部数据库、不需要联网拉依赖，下载 jar 就能跑 CLI、源码直跑、交互 shell、Web 演示台，也能直接嵌入 Java 宿主。

发版产物（`dev.zlang` 组织标识，带版本号）：

| Maven 坐标 | 发行 jar | 用途 |
|---|---|---|
| `dev.zlang:zlang-core:0.9.1-beta` | `dev.zlang-zlang-core-0.9.1-beta.jar`（兼容别名 `z.jar`） | 语言内核 + zdb 数据引擎 + `ZEmbed` 嵌入式门面 |
| `dev.zlang:zlang-web-demo:0.9.1-beta` | `dev.zlang-zlang-web-demo-0.9.1-beta.jar` | Spring Boot Web 演示台，含「内嵌」实时改类 tab |

```bash
# 内核 CLI
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar --help

# 源码直跑
java -cp zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar z.SourceMain examples/v2/main.z

# Web 演示台：http://localhost:8080 → 点「内嵌」页签
java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.1-beta.jar
```

---

## 三、真实案例一：Spring 里真实内嵌使用，同一对象不重启执行新代码

第一个证明来自 `zlang-web` 的真实 Spring Boot 服务：启动时用 SQL 初始化类与 Z 方法体，接口拿到带类信息的固定 `@1` 对象并手动调用；之后通过 SQL 接口改类方法，**同一个对象、同一个运行中的 HTTP 服务无需重启，下一次调用立即执行新代码**。

![内嵌 tab：默认脚本 → SQL 改类 → 同一对象执行新代码](https://gitee.com/zhouzuoli/zlang/raw/master/demos/screenshots/04-embed-live-reclass.png)

### 3.1 Java 宿主直接调（两行接入）

```java
import z.embed.ZEmbed;
import z.runtime.ZObject;

try (ZEmbed embed = ZEmbed.inMemory()) {   // 或 ZEmbed.persistent(Paths.get(".zrun-embed"))
    // 启动 SQL 初始化：类定义 + Z 语言方法体（Z2 静态类型语法）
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

`ZEmbed` 是普通对象而非全局单例：`ZEmbed.inMemory()` 纯内存、`ZEmbed.persistent(Path)` 指定路径持久化，两套模式 API 完全一致，可并存多套独立实例（独立 Catalog / ObjectStore / ObjectHeap / Interpreter / Sema.Session / NativeRegistry），天然适配多租户与按 Session 隔离。

### 3.2 Spring 集成：SQL 为主初始化 + 固定对象 + 手动调用

`ZEmbedService` 在 `@PostConstruct` 执行启动 SQL 并持有固定对象 `@1`；`ZEmbedController` 只做 HTTP 参数封装，语言、SQL 与存储规则全由 `zlang-core` 承担。

**（1）Maven 依赖**：只需内核包，无需数据库、无需 Groovy 运行时。

```xml
<dependency>
    <groupId>dev.zlang</groupId>
    <artifactId>zlang-core</artifactId>
    <version>0.9.1-beta</version>
</dependency>
```

**（2）配置与启动 SQL**：

```properties
# application.properties
server.port=${PORT:8080}
z.embed.mode=${Z_EMBED_MODE:memory}       # memory 纯内存 | persistent 指定路径持久化
z.embed.dir=${Z_EMBED_DIR:}
z.embed.init-sql=${Z_EMBED_INIT_SQL:classpath:embed-init.sql}
```

```sql
-- embed-init.sql（启动 SQL 为主初始化）
CREATE OR REPLACE CLASS Greeter (version int DEFAULT 1);
ALTER CLASS Greeter ADD METHOD hello AS
  $$public String hello(String name) { return "v" + this.version + ": hello " + name; }$$;
```

**（3）`ZEmbedService`：启动初始化 + 持有固定对象 + SQL 改类**：

```java
@Service
public class ZEmbedService {
    private final ZEmbed embed;
    private final String initSqlLocation;
    private final String fixedClass;
    private ZObject fixedObject;

    public ZEmbedService(@Value("${z.embed.mode:memory}") String mode,
                         @Value("${z.embed.dir:}") String dir,
                         @Value("${z.embed.init-sql:classpath:embed-init.sql}") String initSql,
                         @Value("${z.embed.fixed-class:Greeter}") String fixedClass) throws IOException {
        this.initSqlLocation = initSql;
        this.fixedClass = fixedClass;
        this.embed = "persistent".equalsIgnoreCase(mode)
                ? ZEmbed.persistent(Paths.get(dir))
                : ZEmbed.inMemory();
    }

    /** 启动即通过 SQL 加载初始类并持有固定对象；初始化 SQL 出错直接阻止服务启动。 */
    @PostConstruct
    public void init() throws IOException {
        for (SqlResult r : embed.sql(readInitSql(initSqlLocation))) {
            if (!r.ok()) throw new IllegalStateException("内嵌 Z 初始化 SQL 失败: " + r.error);
        }
        ZObject existing = embed.get(1);
        this.fixedObject = existing != null && fixedClass.equals(existing.className)
                ? existing : embed.newObject(fixedClass);
    }

    /** 返回固定对象句柄（带类名、OID 与字段），供外部长期持有并手动调用。 */
    public synchronized Map<String, Object> fixedObject() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("oid", embed.oid(fixedObject));
        m.put("class", fixedObject.className);
        return m;
    }

    /** 对固定对象（或同运行时内指定 OID 的对象）手动调用方法，按最新类定义分派。 */
    public synchronized Object callObject(long oid, String method, Object[] args) {
        ZObject target = oid == embed.oid(fixedObject) ? fixedObject : embed.get(oid);
        if (target == null) throw new IllegalArgumentException("对象不存在: @" + oid);
        Object value = args == null || args.length == 0
                ? embed.call(target, method)
                : embed.call(target, method, args);
        return normalize(value);
    }

    /** SQL 为主：初始化加载、实时改类、DML 与事务均走此入口。 */
    public synchronized List<Map<String, Object>> sql(String command) { /* embed.sql(command) 归一化返回 */ }

    /** 返回内嵌类当前由 Catalog 渲染出的真实 Z 源码（SQL 改类后同步变化）。 */
    public synchronized Map<String, Object> source(String className) { /* SchemaSource.renderClass(def) */ }

    @PreDestroy
    public void close() throws IOException { embed.close(); }
}
```

**（4）`ZEmbedController`：只做 HTTP 边界封装**：

```java
@RestController
@RequestMapping("/embed")
@CrossOrigin(origins = "*")
public class ZEmbedController {
    private final ZEmbedService service;

    public ZEmbedController(ZEmbedService service) { this.service = service; }

    @GetMapping("/source")      // 当前真实执行的 Z 源码与版本
    public Map<String, Object> source(@RequestParam(value = "class", required = false) String cls) {
        return ok("source", service.source(cls));
    }

    @GetMapping("/object")      // 拿到固定 Z 对象：带 class、oid、fields
    public Map<String, Object> object() { return ok("object", service.fixedObject()); }

    @PostMapping("/object/call") // 对指定 OID 手动调用方法，按最新类定义分派
    public Map<String, Object> callObject(@RequestBody Map<String, Object> body) { /* ... */ }

    @PostMapping("/sql")        // 初始化加载、实时改类、DML、事务均走此接口
    public Map<String, Object> sql(@RequestBody Map<String, Object> body) { /* ... */ }
}
```

> 上例为突出主链路省略了参数校验与辅助方法，完整可运行源码见仓库 `zlang-web/src/main/java/z/web/ZEmbedService.java` 与 `ZEmbedController.java`。

**（5）真实 HTTP 链路（服务启动后全程未重启）**：

```bash
# ① 接口拿到固定对象（带 class、oid、fields）；GET /embed/source 可看当前真实执行的 Z 源码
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
POST /embed/object/call  {"oid":1,"method":"hello","args":["Z"]}
# {"ok":true,"result":"v2: 你好 Z"}
POST /embed/object/call  {"oid":1,"method":"times","args":[21]}
# {"ok":true,"result":42}
```

启动 `dev.zlang-zlang-web-demo-0.9.1-beta.jar` 后，浏览器打开 `http://localhost:8080` → 顶层「内嵌」页签，点「▶ 一键演示完整流程」，即可按真实 HTTP 顺序跑 10 步并逐步查看请求/响应。

### 3.3 为什么接口不需要重启就能跑新代码

```text
启动 SQL (embed-init.sql)
  → Catalog 结构化保存类 / 字段 / 方法体 Z 源码
  → SchemaSource.renderClass 渲染为 Z 源码 → 同一 Parser + Sema + Interpreter 加载
  → ZEmbedService 持有真实 ZObject @1（不是 JSON 快照、不是代理对象）
运行期 POST /embed/sql
  → SqlEngine：校验 → 事务副本 → 全量 Parser + Sema 静态校验 → 写 WAL → 原子安装新 ClassDef
  → 仅替换方法定义并同步解释器类表；@1 的 OID 与字段值原样保留
下一次 POST /embed/object/call
  → 按 @1 找到同一对象 → 按最新 class version 分派 → 立即执行新 Z 方法体
```

关键不变量：**代码与对象同处一套 ObjectTable / Catalog**，不是「重新编译 jar / 换 ClassLoader / 反序列化旧对象」。因此 OID、字段值、跨请求引用与事务边界都是连续的。

---

## 四、真实案例二：zlib —— 纯 Z 语言实现的 Spring 式 Web 框架

如果只有「Spring 里嵌 Z」，很容易被误解成「又一个 Java 规则引擎」。第二个证明 [`zlib`](https://gitee.com/zhouzuoli/zlib) 要回答的是另一个问题：**Z 语言（事务型静态语言，TSL）能不能自己写出完整的后端服务，并且让服务本身在线改写运行？**

![zlib Web 演示台](https://gitee.com/zhouzuoli/zlib/raw/master/docs/zlib-web-demo.png)

**它是什么**：`zlang` 提供语言内核与嵌入式能力；`zlib` 是运行在 Z 语言之上的**应用与框架工程**——后端框架（Tomcat / Spring / Log / Util）与演示业务**全部由 Z 源码实现**，仅依赖 `lib/z.jar`（语言内核 + 内嵌标准类，其中另含 `std.host.Host` 会话级宿主门面）；前端为原生 HTML / JS / CSS（13 个文件，含 zedit 编辑器），1:1 迁移自 `zlang-web`。

**核心链路（全 Z 源码）**：

```text
main.z
 └─ SpringApplication.run("z.demo")
     ├─ AnnotationConfigApplicationContext：注解扫描 → BeanDefinition → 实例化 → @Autowired 注入（11 个单例 Bean）
     └─ Catalina：Server → Service → Connector(28080) → Engine → Host → Context(web)
         └─ ApplicationFilterChain(AccessLogFilter) → DispatcherServlet(28 个路由)
             └─ @RestController → DemoService → std.host.Host → z.host.DemoHost → 真实 ZHost 会话
```

**框架层复刻了什么**：

| 目录 | Z 源码实现 |
|---|---|
| `z/tomcat/` | `Catalina / Lifecycle / StandardServer / StandardService / StandardEngine / StandardHost / StandardContext / StandardWrapper / Connector / Request / Response / HttpFilter / ApplicationFilterChain / HttpSession / SessionManager / Servlet / HttpServlet` |
| `z/spring/` | 15 个运行期注解、`BeanDefinition / BeanFactory / DefaultListableBeanFactory / ApplicationContext / SpringContextHolder / DispatcherServlet / RequestMappingHandlerMapping / ParamBinder / HandlerExceptionResolver / SpringApplication` |
| `z/log/` | `Level / LogEvent / PatternLayout / ConsoleAppender / FileAppender / RollingFileAppender / LevelRangeFilter / Configuration / Logger / LoggerFactory` |
| `z/util/` | `StringUtil / JsonUtil / JsonBuilder / PathUtil / MimeTypes / UrlUtil / TimeUtil / ExceptionUtil / MapUtil / ReflectUtil / HttpUtil` |
| `z/zdb/` | Z 语言内存数据库：`Lexer / Parser / Executor / Engine / Txn / JDBC 驱动`，并可通过 `z.db.jdbc.ZdbDriver` 从 Java `DriverManager` 桥接 |
| `z/demo/` | `DemoService` + 10 个 `@RestController`，复刻 `zlang-web` 全部 26 个 `/api/*` 接口，另加 2 个 zdb 路由 |

**关键差别**：这里的控制器、Bean、业务逻辑、DAO 乃至框架组件本身**都是 Z 类**，因此都可以通过 SQL 事务实时改类方法、对新请求立即生效，无需重编译与重启；校验失败一键回滚。它证明的不是「能往 Java 里嵌一段 Z 脚本」，而是**用 Z 写出的任意后端服务自身就能在线演化**。

**一键运行**（访问 `http://127.0.0.1:28080`）：

- Windows 双击 `run.bat`（自动打开服务窗口与浏览器）；
- IDEA 选择运行配置 `Zlib Web Demo`；
- 命令行 `bash run.sh`。

启动需 `--net`（HTTP 服务端 Socket）、`--process`（真实引擎执行）、`--fs-root .`（静态资源与工作区沙箱）显式授权；Z 源码级测试用 `bash test.sh`。

---

## 五、实现原理：把语言内核、SQL 数据平面和事务日志接成一条链

### 5.1 前端与静态校验

Z 的源码经 `Lexer → Parser` 生成 AST，再由 `Sema` 做静态类型检查：八种基础类型、类与接口继承、泛型、方法重载、受检异常、`extern` 签名白名单都在此阶段校验。**SQL 改类走的是同一套前端**：`Catalog` 中的类定义与方法体源码由 `SchemaSource.renderClass` 渲染回完整 Z 源码，再交给 `Parser + Sema` 全量校验，而不是另写一套 SQL 语义解释。

### 5.2 双执行路径共享同一对象堆

```text
                 ┌─ Interpreter（AST 解释执行） ─┐
Z 源码 → Parser + Sema ─┤                              ├─ 共享 ObjectTable / ObjectHeap / StaticStore / NativeRegistry
                 └─ Compiler → ZBC3 v9 栈式 VM ─┘
```

- **源码直跑**：解析 + 类型检查 + AST 解释，改 `.z` 文件即可热重载；
- **编译执行**：`.z` → `.zbc`（ZBC3 v9）→ 栈式 VM；
- **SQL 实时改类**：改的是 `Catalog` 里的 `ClassDef`，经同一前端校验后安装；
- 三条路径共享同一对象模型，双模式一致性由测试保证，不会出现「解释跑一套、编译跑一套」的结果漂移。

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

`ROLLBACK` 后类版本回到 `1`、刚加的 `guess` 方法消失、`SHOW COMMANDS` 中没有事务内命令的痕迹。**代码、对象、版本与 WAL 一起回退**，这是 Java 反射、Python monkey patch、Groovy `GroovyShell` 都不具备的语义保证。

### 5.4 改类为什么不重建对象

每次 DDL 递增类 `version`，但改类只替换方法定义并同步解释器类表；对象仍以 OID 存在 `ObjectTable` 中，字段槽与字段值原样保留。下一次按 OID 调用时，按最新 `class version` 分派到新 `ClassDef`。因此跨请求持有的对象引用、会话态、对象间引用都是连续的——不需要序列化迁移，也不需要重建堆。

`CHECKPOINT` + WAL + 快照支持重启恢复；`SHOW COMMANDS` 记录 `seq / schemaVersion / normalized`，可追溯、可重放。

### 5.5 native 桥接：白名单而非任意 Java 反射

Z 的 `extern` 不是 JNI，也不是任意 Java 反射：`NativeRegistry` 维护白名单（173 个 `extern` 函数），`Sema.checkExtern` 在编译期校验签名，解释器与 VM 的 `EXTERN` 指令共用同一 `Entry.fn`。文件、网络、进程能力默认关闭，需宿主显式传 `--fs-root` / `--net` / `--process` 授权；Java 侧资源在 Z 中只以 `long` 句柄存在，避免把任意对象图暴露给 Z 代码。宿主也可以按需注册自定义 `extern`：

```java
NativeRegistry natives = NativeRegistry.standard();
natives.register("demo", "doubleOf", ZType.INT, ZType.INT,
        (a, c) -> ((Integer) a.get(0)) * 2);
// Z 中：extern int demo.doubleOf(int x);  →  print(demo.doubleOf(21));  // 42（解释器与 VM 均输出 42）
```

---

## 六、横向对比：和各种动态方案比，便利到底在哪

### 6.1 对比表

| 维度 | Java 热替换（JVM TI / Agent） | Groovy（`GroovyShell` / `GroovyClassLoader` / JSR-223） | Python `eval` / `exec` | 数据库存储过程 | **Z 内嵌 + SQL** |
|---|---|---|---|---|---|
| 改代码是否需重启 | 常需重启或受限重定义（结构/方法体变更受限） | 不需重启，但需重建脚本类或 ClassLoader | 不需重启 | `CREATE OR REPLACE` 不需重启 | **不需重启，一条 SQL 改类方法** |
| 静态类型检查 | 编译期检查，热替换后一致性难保证 | 动态类型为主（`@CompileStatic` 可局部缓解），错误多在运行期暴露 | 动态类型，运行期报错 | 取决于过程语言 | **提交前全 Catalog 经 `Parser + Sema` 静态校验** |
| 代码与已有对象 | 老对象与新类版本兼容性需自行保证 | 换 ClassLoader 后旧实例与新类不兼容，要重建/迁移 | 无类/对象结构模型 | 代码与表数据分离 | **同一 `@1` 保留 OID 与字段值，按新版本分派** |
| 事务与回滚 | 无语言级代码事务 | 无内建回滚，改坏需自行恢复脚本与实例 | 无 | 多数 DDL 自动提交，代码与数据难同事务 | **`BEGIN/COMMIT/ROLLBACK` 同时覆盖类、方法体、对象与 WAL** |
| 版本与审计 | 依赖外部构建/发布系统 | 需自建脚本版本表与失效策略 | 无 | 部分数据库支持 | **类 `version` + `SHOW COMMANDS` 可追溯重放** |
| 运行模式 | 依附现有 JVM 进程 | 需引入 Groovy 运行时与类库隔离 | 另起进程或嵌入解释器 | 需数据库与迁移工具 | **纯内存 / 指定路径持久化，可并存多套实例** |
| 宿主集成成本 | 构建/Agent 链路复杂 | 额外依赖 Groovy 运行时、缓存与 ClassLoader 管理 | 解释器嵌入成本 | 需数据库 | **不到 1 MB 零依赖 jar，两行接入** |

### 6.2 拆开说：Groovy 做到了什么，Z 多做了什么

Groovy 是 JVM 上非常成熟的动态脚本方案，做规则脚本、Jenkins Pipeline、Gradle 构建都很好用。用 `GroovyShell` 加载一段新脚本，确实不需要重启服务。但在「长期持有对象的业务服务里实时改类」这件事上，宿主通常还要自己补四件事：

1. **脚本缓存与 ClassLoader 泄漏治理**：每次 `parseClass` 都产生新 Class 与 ClassLoader，高频更新要手动管理缓存与卸载，否则 Metaspace 增长；
2. **旧实例与 New Class 的兼容**：脚本类被替换后，此前 `new` 出来的实例仍属于旧 ClassLoader，方法签名一旦变化，就得自己写迁移/重建逻辑；
3. **校验与回滚**：Groovy 语法/类型错误多在运行期暴露，脚本改坏后要自己保留旧版本源码、恢复缓存、回滚内存状态；
4. **代码与业务数据一致性**：脚本是脚本、对象/数据库是对象/数据库，两者没有共同的原子提交边界。

对比之下，Z 把这几件事收进语言内核：**SQL 是唯一变更入口，提交前全量静态校验，改类只替换方法定义并保留 OID 与字段值，事务失败一键回滚，类版本与命令日志天然可审计**。用 Groovy 你得到的是「能加载新脚本的能力」；用 Z 你得到的是「可事务化的代码变更语义」。

> **Groovy 让你在运行期「换脚本」；Z 让你在运行期「像改数据库记录一样改类，改坏了能回滚、老对象不用重建」。**

### 6.3 对比其他动态机制

- **Java 反射 / Agent 热替换**：类型安全、生态最强，但类结构与对象堆分离，结构变更受限且无代码事务；适合发布窗口可控的传统服务。
- **Python `eval` / monkey patch / Lisp `eval`**：表达力极强，但动态类型下正确性主要靠测试覆盖，没有内建的代码版本与回滚语义。
- **数据库存储过程**：SQL 管理、可 `CREATE OR REPLACE`，但通常 DDL 自动提交，代码与业务表数据难以同事务；且过程语言与宿主语言割裂。
- **配置化规则引擎（Drools 等）**：规则与数据分离、成熟度高，但规则模型与 Java 对象之间仍需映射；Z 的思路是「类与方法本身就是数据」。

---

## 七、适用场景与缺点边界（诚实地说）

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

## 八、5 分钟上手与推荐

```bash
# 方式一：直接下载 v0.9.1-beta 发行包（含两个 jar、启动脚本、源码与文档）
# dist/zlang-v0.9.1-beta.zip

# 方式二：从源码构建验证（含 268 个 JUnit 用例，0 失败、1 跳过）
git clone https://gitee.com/zhouzuoli/zlang.git
cd zlang
./mvnw clean verify

# 源码直跑
java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z

# Z + SQL 交互终端
java -jar zlang-core/target/z.jar --sql --fresh

# Web 演示台（重点看「内嵌」页签的一键演示）
java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.1-beta.jar
```

验证状态：`./mvnw clean verify -pl zlang-core` 232/232 通过；web 模块 36/36（1 skipped）通过；双 jar 实测与 `/embed/*` 全链路 10 步全 OK；`zlib` 可一键启动并完整复刻 26 个 `/api/*` 接口。

**推荐**：如果你正在做「规则要热生效、状态要连续、错误要可退回」的系统——在线策略、长会话服务、插件平台、Agent 自迭代，或者想研究一门把数据库事务、静态类型检查与 SQL 数据平面合入内核的语言，**推荐认真试一试 Z 语言（事务型静态语言，TSL）**：先看 `zlang-web` 的「内嵌」页签跑通 10 步实时改类，再跑 `zlib` 看纯 Z 源码如何撑起一个 Spring 式 Web 框架。它未必适合所有项目，但「事务型静态语言（TSL，Transactional Static Language）」这条路线，值得停下来看一眼。

---

**延伸阅读**

- 仓库与 README：<https://gitee.com/zhouzuoli/zlang>
- zlib（纯 Z 源码 Spring 式 Web 框架）：<https://gitee.com/zhouzuoli/zlib>
- v0.9.1-beta 发行说明：<https://gitee.com/zhouzuoli/zlang/blob/master/RELEASE-NOTES.md>
- Z 语法与 SQL 完整手册：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/Z-SYNTAX-SQL-COOKBOOK.md>
- 嵌入式 API 文档：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/EMBEDDED-API.md>
- 内嵌完整 Java 示例：<https://gitee.com/zhouzuoli/zlang/blob/master/examples/embed/ZEmbedDemo.java>
