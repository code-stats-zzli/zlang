# Z 语言嵌入式 API：纯内存 / 指定路径持久化双模式

> 面向 Java 宿主与 Web 服务：不启动进程、不依赖 Web 容器，直接把 Z 函数、类、对象与动态修改能力嵌入宿主 JVM。

## 入口

```java
import z.embed.ZEmbed;
import z.runtime.ZObject;

// 模式一：纯内存，零文件写入，进程结束即释放
ZEmbed mem = ZEmbed.inMemory();

// 模式二：指定路径持久化，类定义/对象/WAL/快照落盘，重启可恢复
ZEmbed disk = ZEmbed.persistent(Paths.get("data/zruntime"));
```

两种模式共享同一套 `ZEmbed` API 与 `SqlEngine` 数据平面语义，仅存储后端不同。

## 多套并存（非全局单例）

`ZEmbed` 是**实例级**运行时，不是全局单例。每个实例各自拥有独立的 `SqlEngine`（Catalog、ObjectStore、WAL、Snapshot）、`ZEngine`（Sema.Session、Interpreter、ObjectHeap、NativeRegistry），因此可以按租户、Web Session 或业务域同时创建多套，互不干扰：

```java
Map<String, ZEmbed> runtimes = new HashMap<>();
runtimes.put("tenant-a", ZEmbed.persistent(Paths.get("data/tenant-a")));
runtimes.put("tenant-b", ZEmbed.persistent(Paths.get("data/tenant-b")));
runtimes.put("ephemeral", ZEmbed.inMemory());

// 同名类、同名函数、同名 OID 在各套之间完全隔离
runtimes.get("tenant-a").redefine("Counter", sourceA);
runtimes.get("tenant-b").redefine("Counter", sourceB);
ZObject oa = runtimes.get("tenant-a").newObject("Counter", 10);
ZObject ob = runtimes.get("tenant-b").newObject("Counter", 100);
```

- 同名类可定义不同字段与方法；A 的 `redefine` 不影响 B 已持有的对象。
- 两套实例各自从 OID `@1` 开始，`ZObject` 句柄不可跨实例混用。
- 持久化模式须为每套指定不同目录；同一目录同一时刻只应打开一套，避免 WAL 竞争。

## 核心能力

| 方法 | 说明 |
|---|---|
| `load(String source)` | 加载 Z 顶层函数与类，进入同一对象表 |
| `invoke(String fn, Object... args)` | 调用顶层 Z 函数 |
| `newObject(String cls, Object... args)` | 创建 Z 对象并返回真实 `ZObject` 句柄给宿主持有 |
| `call(ZObject, String method, Object... args)` | 对已持有对象调用实例方法 |
| `callStatic` / `get` / `set` | 静态方法调用与字段读写 |
| `bind(String name, Object value)` / `eval(String stmt)` | 把宿主对象绑定进 Z 会话并执行语句 |
| `redefine(String cls, String source)` | 动态替换类定义；**已持有对象不重建**，按最新类分派 |
| `sql(String sql)` | 数据平面 SQL：`CREATE/ALTER/DROP CLASS`、`INSERT/UPDATE/DELETE`、`CALL/RUN`、`BEGIN/COMMIT/ROLLBACK` |
| `get(long oid)` / `oid(ZObject)` | 按 OID 找回对象（事务提交后可刷新旧句柄） |
| `collect()` / `close()` | 触发 GC / 持久化模式写整状态快照 |

## Web 持有对象与动态改类

```java
// Web Session 中跨请求持有同一个 ZObject
Map<String, ZObject> session = new HashMap<>();
ZObject counter = embed.newObject("Counter", 10);
session.put("counter", counter);

// 运行时改类：同一对象句柄立即获得新方法
embed.redefine("Counter",
    "public class Counter {\n"
    + "  public int value;\n"
    + "  public Counter(int v) { this.value = v; }\n"
    + "  public int times(int k) { return this.value * k; }\n"
    + "}");
int result = (int) embed.call(session.get("counter"), "times", 3); // 30
```

实现基础：`ZEngine.withStore(out, () -> sql.store())` 让源码解释器与数据平面共享同一 `ObjectTable`；`redefine` 先由 `SqlEngine` 用 `Parser + Sema` 校验（持久化模式同步写 WAL），再通过 `repl().syncClasses` 原子替换解释器和 Sema 会话中的类定义，因此对象身份与字段值保持不变。

## 事务语义

- 非事务 DDL/DML 直接作用于活动对象表，持有的 `ZObject` 引用始终有效。
- `BEGIN` 会建立对象表副本；`COMMIT` 后活动对象表替换，旧句柄应按 `oid` 通过 `embed.get(oid)` 刷新；`ROLLBACK` 丢弃副本，活动对象与句柄不变。

## 完整可运行示例

[`examples/embed/ZEmbedDemo.java`](../examples/embed/ZEmbedDemo.java) 演示两种模式、多套实例并存、Web 会话持有对象、改类后调用新方法、SQL 事务回滚、GC 保活与重启恢复：

```bash
./mvnw -pl zlang-core package -DskipTests
javac -cp zlang-core/target/z.jar -d target/embed-demo examples/embed/ZEmbedDemo.java
java -Dsun.stdout.encoding=UTF-8 -cp "zlang-core/target/z.jar;target/embed-demo" ZEmbedDemo
```

## Spring 服务内嵌：启动 SQL 初始化 + 接口拿固定对象 + SQL 实时改类

`zlang-web` 内置一套 Spring 内嵌运行时（`ZEmbedService` + `ZEmbedController`），体现「Java 手动调 + SQL 为主 + 接口拿到带类固定对象」的完整链路：

- 启动时执行 `zlang-web/src/main/resources/embed-init.sql` 初始化类，并固定持有一个 `ZObject`（`@1`，带类名与字段）；
- `GET /embed/info` 返回内嵌模式（memory/persistent）、类数量与固定对象信息；
- `GET /embed/source?class=Greeter` 返回 Catalog 渲染出的当前真实 Z 源码与类版本，SQL 改类后同步变化；
- `GET /embed/object` 返回固定对象的 `oid`、`class` 与 `fields`；
- `POST /embed/object/call` 按 `oid` 对该对象手动调用方法；
- `POST /embed/sql` 实时 `CREATE OR REPLACE CLASS` / `ALTER CLASS` 改类，同一固定对象立即按新类分派；
- `GET /embed/tree?class=OrderService&depth=6&methods=true` 依据内核已装入的 AST 递归生成指定类的完整持有结构树（字段持有为主边，`methods=true` 展开方法体里的 `new` / 局部变量 / 字段调用附加边，带环检测与深度截断）；
- `POST /embed/load` 与 `service.embed()` 提供 API / Java 手动调用入口（初始化与改类以 SQL 为主）。

配置（`application.properties`）：`z.embed.mode=memory|persistent`、`z.embed.dir=<路径>`、`z.embed.init-sql=classpath:embed-init.sql`、`z.embed.fixed-class=Greeter`。

```bash
./mvnw -pl zlang-web -am spring-boot:run     # 默认 http://127.0.0.1:8080

# 1) 启动 SQL 已初始化 Greeter 并持有固定对象 @1
curl -s http://127.0.0.1:8080/embed/object
# {"ok":true,"object":{"oid":1,"class":"Greeter","fields":{"version":1}}}

# 2) 对固定对象手动调方法
curl -s -X POST http://127.0.0.1:8080/embed/object/call -H "Content-Type: application/json" \
  -d '{"oid":1,"method":"hello","args":["Z"]}'
# {"ok":true,"result":"v1: hello Z"}

# 3) 通过 SQL 接口实时改内嵌类的 hello 并新增 times
curl -s -X POST http://127.0.0.1:8080/embed/sql -H "Content-Type: application/json" \
  -d '{"sql":"CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2); ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return \"v2: 你好 \" + name; }$$; ALTER CLASS Greeter ADD METHOD times AS $$public int times(int k) { return k * 2; }$$;"}'

# 4) 同一固定对象 @1，行为立即改变且新方法一可用
curl -s -X POST http://127.0.0.1:8080/embed/object/call -H "Content-Type: application/json" \
  -d '{"oid":1,"method":"hello","args":["Z"]}'
# {"ok":true,"result":"v2: 你好 Z"}
curl -s -X POST http://127.0.0.1:8080/embed/object/call -H "Content-Type: application/json" \
  -d '{"oid":1,"method":"times","args":[21]}'
# {"ok":true,"result":42}
```

Java 侧同样可直接手动调同一运行时：`service.embed().invoke("fn", ...)`、`service.embed().newObject("Greeter")`、`service.callObject(1L, "hello", new Object[]{"Java"})`，与 SQL 改动共享同一 `ObjectTable`。

### 多类持有结构树（AST）

`embed-init.sql` 除固定 `Greeter` 外，还初始化一组多类持有示例：`OrderService → OrderRepository / PricingEngine → OrderStore → OrderItem → Money`。`GET /embed/tree` 返回 `{ok, depth, methods, tree}`，每个节点含 `class / depth / fields / methods / children`，每条边含 `via`（`field` 主边；`new` / `local` / `call` 方法实现附加边；`extends` / `implements` 可选继承边）、`label`、`type`、`cycle`、`truncated`、`resolved`、`builtin` 与递归 `node`。

```bash
# 默认只看字段持有（组合优先）
curl -s 'http://127.0.0.1:8080/embed/tree?class=OrderService&depth=6'
# 展开方法实现：submit() 里的 new OrderItem 与 this.repository.save() 成为附加边
curl -s 'http://127.0.0.1:8080/embed/tree?class=OrderService&depth=6&methods=true'
```

Java 侧对应 `ZEmbed.holdingTree(className, maxDepth, includeMethods)`，底层是纯 AST 分析器 `z.lang.AstHoldingTree`（只依赖 `z.lang` / `z.lang.ast`）。Web「内嵌」页签的「⑥ 多类持有结构树（AST）」卡片直接调用该接口渲染竖向树图。

Web 演示台顶层「内嵌」页签（`js/embed-tab.js`）把上述接口做成可交互页面示例：左侧展示默认 Z 源码与固定对象，中间可手动调用并按预设 SQL 改类，右侧「▶ 一键演示完整流程」按真实 HTTP 顺序跑完「初始化默认脚本 → 读取源码与固定对象 → 默认调用 `v1: hello Z` → SQL 改类 → 同一 `@1` 调用 `v2: 你好 Z` 与新增 `times(21)=42`」，逐步显示请求与响应。

### 导入 Java 8 及以下 jar（TSL-J8）

`ZEmbed.loadJar(Path)` / `loadJarBytes(byte[])` 将 `major ≤ 52` 的 jar 反编译为 Z AST，导入类进入同一 `Catalog + ObjectStore`，可被 SQL 事务实时改类与回滚；超出支持子集时 `requireCompatible()` 原子拒绝安装，已加载类不变。Web 边界为 `POST /embed/jar`（`{"jarBase64":"..."}` 或受控目录 `{"path":"..."}`），配合 `GET /embed/classes`、`GET /embed/tree`、`GET /embed/source`、`POST /embed/sql` 与正常 Spring 业务接口 `GET /embed/business/order?level=2`、`GET /embed/business/invoice?level=2`。支持范围、降级策略与明确限制见 [README TSL-J8 章节](README.md#tsl-j8java-8-及以下-jar-加载支持范围与限制) 与 [设计说明](TSL-J8-DESIGN.md)。
