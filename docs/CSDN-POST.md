# Z 语言：把「改代码」变成一条可回滚的 SQL——嵌入式实时改类实战，对比 Groovy 强在哪？

> **标签**：`#Z语言` `#嵌入式脚本` `#热更新` `#Groovy` `#SQL事务` `#Java` `#规则引擎` `#Agent`
>
> **摘要**：运行时改代码不难，难的是「改完还能正确运行、改坏了能一键退回」。本文完整介绍 Z 语言（v0.9.1-beta）：一个把类定义、方法体源码与对象堆统一放进 SQL 数据平面的静态类型语言内核。重点演示 Java/Spring 内嵌调用与「SQL 改类方法后同一对象无需重启即执行新代码」，横向对比 Groovy、Java 热替换、Python `eval` 与存储过程的动态性差异，并给出适用场景与冷静的缺点边界。

---

## 一、一个被大多数语言跳过的提问

程序和数据本来同源：指令与数据同驻内存、同样可被读写。从 Lisp 的同像性，到 Java 反射、 Agent 热替换，再到 Groovy 动态脚本、Python `eval`，「在运行中改程序」这件事技术上早就做得到。

但工程里大家仍然宁可「改文件 → 重新编译 → 重启部署」，原因是：**「能改」不等于「改完还能正确运行」。**

| 缺什么 | 后果 |
|---|---|
| 没有严格语义事务 | 改到一半出错，代码已变、对象已变，回不到上一个正确状态 |
| 代码与对象状态分离 | 换了类或方法，堆里老对象、GC、调用链是否还一致，只能靠宿主和开发者赌 |
| 缺少静态校验与版本控制 | 改完能否通过类型检查、改坏了退回哪个版本，没有语言级保证，失败命令还可能留下痕迹 |

于是动态性不是不存在，而是**不敢用**。

**Z 语言给出的答案是把 SQL 的事务模型搬进语言内核**：类定义、方法体源码、对象实例统一进 SQL 数据平面，用 `BEGIN / COMMIT / ROLLBACK` 同时保护代码与对象，用类 `version` 与 WAL 命令日志追溯每一次变更。本文基于已发布的 `v0.9.1-beta`（Apache-2.0），所有示例与输出均来自真实运行。

---

## 二、Z 语言是什么：开箱即用的静态类型语言内核

先说清楚一件事：**Z 首先是一门完整的静态类型语言**，不是某个框架的热部署插件，也不是 JSON 规则解释器。

- **语法**：类 Java 风格，支持 `byte/short/int/long/float/double/char/boolean` 八种基础类型，类、字段、构造器、方法重载、继承、接口、泛型、Lambda、受检异常、`synchronized`、`enum`、注解、`try-with-resources`、自动装箱拆箱。
- **单一内核、三条路径一致**：编译执行（`.z` → `.zbc` → VM）、源码直跑（解析 + 类型检查 + AST 解释）、SQL 实时修改（DDL 渲染成 Z 源码 → 同一 `Parser + Sema`）共享同一 AST、类型系统与对象堆，不会出现两套规则漂移；解释与字节码双模式一致性由测试保证。
- **标准库内嵌**：214 个 Z 源码标准类（`z.stdlib 3.5.0`，ZBC3 v9），覆盖 `std.lang`、`std.util`（Java 8 全部 43 个函数式接口）、`std.time`、`std.io`、`std.net`、`std.json`、`std.concurrent`、`std.reflect` 等。
- **开箱即用**：Java 8 实现，零第三方依赖的核心 fat jar 约 846 KB，不需要外部数据库、不需要联网拉依赖，下载 jar 就能跑 CLI、源码直跑、交互 shell、Web 演示台，也能直接嵌入 Java 宿主。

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

## 三、核心能力拆解

### 3.1 程序即 SQL 数据

在 Z 里，类不是编译产物里的黑盒，而是一行行可查询、可改写的数据：

```sql
CREATE OR REPLACE CLASS Counter (value int DEFAULT 10, step int DEFAULT 2);
ALTER CLASS Counter ADD METHOD doubleValue AS
  $$public int doubleValue() { return this.value * 2; }$$;
INSERT INTO Counter (value, step) VALUES (10, 2);
CALL @1.doubleValue();      -- 20
DESCRIBE CLASS Counter;     -- 查看字段、方法体、version、对象数
SHOW COMMANDS;              -- 查看命令日志 seq / schemaVersion / normalized
```

SQL 建的 `class`，Z 源码直接可见；Z 里 `new` 出来的对象，SQL `SELECT` 立即能查到；`ALTER CLASS ... ADD METHOD` 加上的方法，运行中的对象马上可以调用。

### 3.2 严格语义事务：代码与对象同事务回滚

```text
BEGIN        复制 Catalog（含类定义与方法体源码）+ ObjectStore（对象堆）快照
  ↓          事务内 RUN 直接执行候选新代码，走同一套 Parser + Sema 校验
COMMIT       全量静态校验 → 写 WAL → 安装新状态 → 落全量快照
ROLLBACK     代码、对象、类 version 一并回到 BEGIN 之前；失败命令不写 WAL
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

`ROLLBACK` 后类版本回到 `1`、刚加的 `guess` 方法消失、`SHOW COMMANDS` 里没有任何事务内命令的痕迹。**代码、对象、版本与 WAL 一起回退**，这是 Java 反射、Python monkey patch、Groovy `GroovyShell` 都没有的语义保证。

### 3.3 嵌入式双模式与多实例隔离

`z.embed.ZEmbed` 是框架无关的嵌入式门面：

- `ZEmbed.inMemory()`：纯内存，适合规则沙箱、单测、临时会话；
- `ZEmbed.persistent(Path)`：指定路径持久化，WAL + 快照支持重启恢复；
- 两套模式 API 完全一致，且 `ZEmbed` 是普通对象而非全局单例，可并存多套独立实例（每套独立 Catalog / ObjectStore / ObjectHeap / Interpreter / Sema.Session / NativeRegistry），天然适配多租户与按 Session 隔离。

---

## 四、重点实战：内嵌 + Spring 实时改类（接口不重启即运行新代码）

这是 Z 最能体现「嵌入式 + 动态性」的场景：Java/Spring 服务启动时用 SQL 初始化类与 Z 方法体，接口拿到带类信息的固定 `ZObject` 并手动调用；之后通过 SQL 接口改类方法，**同一个对象、同一个运行中的 HTTP 服务无需重启，下一次调用立即执行新代码**。

![内嵌 tab：默认脚本 → SQL 改类 → 同一对象执行新代码](https://gitee.com/zhouzuoli/zlang/raw/master/demos/screenshots/04-embed-live-reclass.png)

### 4.1 核心演示代码（Java 宿主直接调）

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

完整可运行示例（双模式、多套实例、Web Session 持对象、事务回滚、GC、重启恢复）见仓库 `examples/embed/ZEmbedDemo.java`：

```bash
javac -cp zlang-core/target/z.jar -d target/embed-demo examples/embed/ZEmbedDemo.java
java -Dsun.stdout.encoding=UTF-8 -cp "zlang-core/target/z.jar;target/embed-demo" ZEmbedDemo
```

### 4.2 Spring 服务集成代码（真实可运行）

`ZEmbedService` 在 `@PostConstruct` 执行启动 SQL 并持有固定对象 `@1`；`ZEmbedController` 只做 HTTP 参数封装，语言、SQL 与存储规则全由 `zlang-core` 承担。

**（1）Maven 依赖**：只需引入内核包，无需数据库、无需 Groovy 运行时。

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
# 固定类名在 ZEmbedService 的 @Value("${z.embed.fixed-class:Greeter}") 中默认 Greeter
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
        Map<String, Object> fields = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : fixedObject.fields.entrySet()) {
            fields.put(e.getKey(), normalize(e.getValue()));
        }
        m.put("fields", fields);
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
    public synchronized List<Map<String, Object>> sql(String command) {
        List<SqlResult> results = embed.sql(command);
        List<Map<String, Object>> out = new ArrayList<>();
        for (SqlResult r : results) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", r.ok());
            m.put("message", r.message);
            m.put("error", r.error);
            m.put("rows", r.rows);
            out.add(m);
        }
        return out;
    }

    /** 返回内嵌类当前由 Catalog 渲染出的真实 Z 源码（即默认执行逻辑，SQL 改类后同步变化）。 */
    public synchronized Map<String, Object> source(String className) {
        String name = className == null || className.trim().isEmpty() ? fixedClass : className.trim();
        ClassDef def = embed.sqlEngine().catalog().get(name);
        if (def == null) throw new IllegalArgumentException("内嵌类不存在: " + name);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("class", def.name);
        m.put("version", def.version);
        m.put("source", SchemaSource.renderClass(def));
        return m;
    }

    @PreDestroy
    public void close() throws IOException { embed.close(); }

    private static Object normalize(Object value) {
        return value instanceof ZString ? value.toString() : value;
    }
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

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.putAll(service.info());
        return m;
    }

    @GetMapping("/source")
    public Map<String, Object> source(@RequestParam(value = "class", required = false) String cls) {
        return ok("source", service.source(cls));
    }

    /** 拿到固定 Z 对象：带 class、oid、fields，外部按 OID 手动调。 */
    @GetMapping("/object")
    public Map<String, Object> object() { return ok("object", service.fixedObject()); }

    /** 对指定 OID 手动调用方法，按最新类定义分派。 */
    @PostMapping("/object/call")
    public Map<String, Object> callObject(@RequestBody Map<String, Object> body) {
        return ok("result", service.callObject(
                Long.parseLong(String.valueOf(body.getOrDefault("oid", 1L))),
                String.valueOf(body.get("method")),
                body.get("args") instanceof List ? ((List<?>) body.get("args")).toArray() : new Object[0]));
    }

    /** SQL 为主：初始化加载、实时改类、DML、事务均走此接口。 */
    @PostMapping("/sql")
    public Map<String, Object> sql(@RequestBody Map<String, Object> body) {
        return ok("results", service.sql(String.valueOf(body.get("sql"))));
    }

    private static Map<String, Object> ok(String key, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put(key, value);
        return m;
    }
}
```

> 上面为突出主链路省略了参数校验、异常响应与 `readInitSql` / `load` / `call` 等辅助方法，完整可运行源码见仓库 `zlang-web/src/main/java/z/web/ZEmbedService.java` 与 `ZEmbedController.java`。

**（5）运行演示：HTTP 链路（服务启动后无需任何重启）**：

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

启动 `dev.zlang-zlang-web-demo-0.9.1-beta.jar` 后，浏览器打开 `http://localhost:8080` → 顶层「内嵌」页签，点「▶ 一键演示完整流程」，即可按真实 HTTP 顺序跑 10 步并逐步查看请求/响应。手动用命令行调接口时，Windows Git Bash 的 `curl` 传中文可能按本地代码页编码导致 400，建议用 Postman / Node 等 UTF-8 客户端（页面内一键演示由浏览器 UTF-8 提交）。

> **内嵌示例截图**（见本文第 4 节开头 `04-embed-live-reclass.png`）：左栏为 `GET /embed/source` 渲染出的当前默认 Z 源码与 `GET /embed/object` 返回的固定 `@1` 对象；中栏为手动调用与 SQL 改类预设；右栏为 10 步真实请求/响应，最终可见同一 `@1` 执行修改后方法输出 `v2: 你好 Z` 与新增方法 `times(21)=42`，服务全程未重启。

### 4.3 为什么接口不需要重启就能跑新代码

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

关键不变量：**代码与对象同处一套 ObjectTable / Catalog**，不是「重新编译 jar / 换 ClassLoader / 反序列化旧对象」。因此 OID、字段值、跨请求引用与事务边界都是连续的，HTTP 服务与接口地址始终在线。

---

## 五、对比 Groovy 与其他动态方案：Z 的便利性到底在哪

### 5.1 横向对比表

| 维度 | Java 热替换（JVM TI / Agent） | Groovy（`GroovyShell` / `GroovyClassLoader` / JSR-223） | Python `eval` / `exec` | 数据库存储过程 | **Z 内嵌 + SQL** |
|---|---|---|---|---|---|
| 改代码是否需重启 | 常需重启或受限重定义（结构/方法体变更受限） | 不需重启，但需重建脚本类或 ClassLoader | 不需重启 | `CREATE OR REPLACE` 不需重启 | **不需重启，一条 SQL 改类方法** |
| 静态类型检查 | 编译期检查，热替换后一致性难保证 | 动态类型为主（可用 `@CompileStatic` 局部缓解），错误多在运行期暴露 | 动态类型，运行期报错 | 取决于过程语言 | **提交前全 Catalog 经 `Parser + Sema` 静态校验** |
| 代码与已有对象 | 老对象与新类版本兼容性需自行保证 | 换 ClassLoader 后旧实例与新类不兼容，要重建/迁移 | 无类/对象结构模型 | 代码与表数据分离 | **同一 `@1` 保留 OID 与字段值，按新版本分派** |
| 事务与回滚 | 无语言级代码事务 | 无内建回滚，改坏需自行恢复脚本与实例 | 无 | 多数 DDL 自动提交，代码与数据难同事务 | **`BEGIN/COMMIT/ROLLBACK` 同时覆盖类、方法体、对象与 WAL** |
| 版本与审计 | 依赖外部构建/发布系统 | 需自建脚本版本表与失效策略 | 无 | 部分数据库支持 | **类 `version` + `SHOW COMMANDS` 可追溯重放** |
| 运行模式 | 依附现有 JVM 进程 | 需引入 Groovy 运行时与类库隔离 | 另起进程或嵌入解释器 | 需数据库与迁移工具 | **纯内存 / 指定路径持久化，可并存多套实例** |
| 宿主集成成本 | 构建/Agent 链路复杂 | 额外依赖 Groovy 运行时、缓存与 ClassLoader 管理 | 解释器嵌入成本 | 需数据库 | **约 846 KB 零依赖 jar，两行接入** |

### 5.2 拆开说：Groovy 做到了什么，Z 多做了什么

Groovy 是 JVM 上非常成熟的动态脚本方案，做规则脚本、Jenkins Pipeline、Gradle 构建都很好用。用 `GroovyShell` 加载一段新脚本，确实不需要重启服务。但在「长期持有对象的业务服务里实时改类」这件事上，宿主通常还要自己补四件事：

1. **脚本缓存与 ClassLoader 泄漏治理**：每次 `parseClass` 都产生新 Class 与 ClassLoader，高频更新要手动管理缓存与卸载，否则 Metaspace 增长；
2. **旧实例与 New Class 的兼容**：Groovy 脚本类被替换后，此前 `new` 出来的实例仍属于旧 ClassLoader，方法签名一旦变化，就得自己写迁移/重建逻辑；
3. **校验与回滚**：Groovy 语法/类型错误多在运行期暴露，脚本改坏后要自己保留旧版本源码、恢复缓存、回滚内存状态；
4. **代码与业务数据一致性**：脚本是脚本、对象/数据库是对象/数据库，两者没有共同的原子提交边界。

对比之下，Z 把这几件事收进语言内核：**SQL 是唯一变更入口，提交前全量静态校验，改类只替换方法定义并保留 OID 与字段值，事务失败一键回滚，类版本与命令日志天然可审计**。用 Groovy 你得到的是「能加载新脚本的能力」；用 Z 你得到的是「可事务化的代码变更语义」。

用一句话概括便利性差异：

> **Groovy 让你在运行期「换脚本」，Z 让你在运行期「像改数据库记录一样改类，而且改坏了能回滚、老对象不用重建」。**

### 5.3 对比其他动态机制

- **Java 反射 / Agent 热替换**：类型安全、生态最强，但类结构与对象堆分离，结构变更受限且无代码事务；适合发布窗口可控的传统服务。
- **Python `eval` / monkey patch / Lisp `eval`**：表达力极强，但动态类型下正确性主要靠测试覆盖，没有内建的代码版本与回滚语义。
- **数据库存储过程**：SQL 管理、可 `CREATE OR REPLACE`，但通常 DDL 自动提交，代码与业务表数据难以同事务；且过程语言与宿主语言割裂。
- **配置化规则引擎（Drools 等）**：规则与数据分离、成熟度高，但规则模型与 Java 对象之间仍需映射；Z 的思路是「类与方法本身就是数据」。

---

## 六、适用场景

| 场景 | 为什么适合 Z | 落地方式 |
|---|---|---|
| **业务规则 / 策略热更新** | 风控阈值、计费公式、审批流规则频繁调整，改完需立刻生效且改坏可秒退 | Spring `@PostConstruct` 初始化规则类，运营侧通过 `POST /embed/sql` 改方法体，事务内先 `RUN` 验证再 `COMMIT` |
| **插件系统与平台扩展** | 第三方逻辑需动态加载，又要防止污染宿主与互相干扰 | 每租户/每插件一套 `ZEmbed.persistent(path)`，文件与网络默认拒绝，宿主按需授权 |
| **低代码 / 可视化配置后端** | 可视化配置与底层代码共用一套类型检查与事务边界 | 配置生成 DDL + Z 方法体，同一事务提交，失败自动回滚 |
| **Agent 自迭代 / 自修改系统** | Agent 可观测自身 `DESCRIBE CLASS` 与 `RUN` 反馈，生成候选方法体并在事务内验证 | 达标 `COMMIT`、不达标 `ROLLBACK`，见 `examples/self-evolution/AgentSelfEvolve.java` |
| **长连接 / 会话态服务** | Web Session 持有同一 `ZObject`，改类后无需重建会话对象 | 外部按 `oid + class` 持有句柄，调用时按最新类版本分派 |
| **教学与语言原型** | 单 jar、源码直跑、SQL 终端与 Web 演示台开箱即用 | 直接运行 `z.jar --shell` 或 Web 演示台观察类、对象、事务与 WAL |

---

## 七、缺点与边界（诚实地说）

Z 是问题意识明确的探索性项目，不是要取代 Java 或 Groovy 的通用语言。当前 `v0.9.1-beta` 的边界需要提前说清楚：

1. **生态与工具链远不如成熟语言**：IDE 支持、调试器、构建生态、第三方库数量与 Java/Groovy 不在同一量级；标准库虽已有 214 个类，但覆盖面仍在补齐。
2. **性能定位不是高吞吐计算**：解释执行与自研 VM 不具备 JVM JIT / HotSpot 的长期优化积累，适合策略、规则、编排类逻辑，不适合把核心高频计算链路整体迁进来。
3. **与 JVM 互操作有限**：动态代理、FFI 与完整 Java 反射 API 尚未实现；宿主集成主要通过 `ZEmbed` 门面传值与调方法，复杂 Java 对象图需要显式适配。
4. **SQL 平面能力仍在演进**：SQL 数据平面与 zdb 关系表引擎尚未合并为同一 Catalog / 同一事务日志；暂不支持 `JOIN`、子查询、`ORDER BY` 与聚合。SQL `DEFAULT` 仅支持数字与单字符 `char`，不支持 String 字面量。
5. **部分 DDL 语义有约束**：`CREATE OR REPLACE CLASS ... FROM SOURCE` 目前只保留结构化字段与全参构造器，自定义无参构造器不保留；改类时通过 `ALTER CLASS ADD/REPLACE METHOD` 更稳妥。
6. **API 稳定性**：`docs/API-STABILITY.md` 中多数对外 API 仍标记 `experimental`；当前仅 `z.engine.ZEngine`、`z.Launcher`、ZBC3 v9 与 manifest 为 `stable`，1.0 前不建议把内部 `z.db.data.*` 写死在业务代码里。
7. **并发持久化限制**：同一持久化目录不可并发打开两套 `ZEmbed`；多实例隔离应使用不同目录或纯内存模式。
8. **安全默认关闭**：文件与网络能力运行期默认拒绝，需宿主显式传 `--net` / `--process` / `--fs-root` 授权；另 `Json.quote` 尚未全局转义 `\r` / `\t`，输出含控制字符时需自行规范化。
9. **协议与版本**：Apache-2.0、Beta 阶段，生产落地前建议先在规则沙箱与灰度链路验证。

---

## 八、5 分钟上手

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

验证状态：`./mvnw clean verify -pl zlang-core` 232/232 通过；web 模块 36/36（1 skipped）通过；双 jar 实测与 `/embed/*` 全链路 10 步全 OK。

---

## 九、总结

动态性本身不稀缺，稀缺的是**敢在生产里用的动态性**。

Groovy 让 JVM 应用拥有了运行时加载新脚本的能力；Z 语言往前多走了一步：把类与方法体源码也当作 SQL 数据，让**代码变更与对象变更共享同一事务、同一静态校验、同一版本日志**，并且支持以不到 1 MB 的零依赖 jar 嵌入 Java/Spring，改完类方法后同一对象无需重启即可执行新逻辑，改坏了还能一键回滚。

它未必适合所有项目，但在「规则要热生效、状态要连续、错误要可退回」的场景里，这条「程序即 SQL 数据」的路线值得认真看一看。

**延伸阅读**

- 仓库与 README：<https://gitee.com/zhouzuoli/zlang>
- v0.9.1-beta 发行说明：<https://gitee.com/zhouzuoli/zlang/blob/master/RELEASE-NOTES.md>
- 嵌入式 API 文档：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/EMBEDDED-API.md>
- 九项特殊能力：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/Z-SUPERPOWERS.md>
- 内嵌完整 Java 示例：<https://gitee.com/zhouzuoli/zlang/blob/master/examples/embed/ZEmbedDemo.java>
