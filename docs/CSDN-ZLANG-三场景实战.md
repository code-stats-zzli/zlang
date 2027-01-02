# Z 语言三种使用场景实战：Java 内嵌改类、Spring 业务 Jar、纯 Z 全栈服务（附完整示例与真实截图）

> **完整 Gitee 仓库地址（置顶，可直接复制）**
>
> - Z 语言内核与三场景演示台：**https://gitee.com/zhouzuoli/zlang**
> - 纯 Z 源码实现的轻量级 Web 框架 zlib：**https://gitee.com/zhouzuoli/zlib**
> - 纯 JS 类 Vue 响应式框架 zlite：**https://gitee.com/zhouzuoli/zlite**
> - 模型驱动块级编辑器 zedit：**https://gitee.com/zhouzuoli/zedit**
> - v0.9.3-beta 发行页：**https://gitee.com/zhouzuoli/zlang/releases**

上一篇我们聊的是「Z 语言为什么这么设计」。这一篇换个角度，**不谈概念、不堆原理，只按真实可运行的三种使用场景展开**：每一种都给出场景定位、可复制的完整代码或命令、实测请求响应，以及对应界面的真实截图。看完你就知道：**Z 语言到底能拿来干什么，以及哪一种适合你。**

当前版本 `v0.9.3-beta`，全部示例来自仓库真实代码与运行态服务（`web:8080`、`zweb:28080`），没有设计稿和模拟数据。

## 目录

- [1 先看总览：三种场景分别解决什么问题](#1-先看总览三种场景分别解决什么问题)
- [2 场景一｜Java 内嵌脚本：固定对象不重建，SQL 改类立即分派](#2-场景一java-内嵌脚本固定对象不重建sql-改类立即分派)
  - [2.1 场景定位](#21-场景定位)
  - [2.2 启动即用：一份 SQL 建出运行态类与固定对象](#22-启动即用一份-sql-建出运行态类与固定对象)
  - [2.3 Java 侧代码：只负责持有对象与手动分派](#23-java-侧代码只负责持有对象与手动分派)
  - [2.4 最小闭环示例：改类 → 同一对象调用 → 事务回滚](#24-最小闭环示例改类-同一对象调用-事务回滚)
  - [2.5 截图：执行中的内嵌页与 AST 持有树](#25-截图执行中的内嵌页与-ast-持有树)
- [3 场景二｜内嵌 Spring：REST 边界 + 业务 Jar 在线改类](#3-场景二内嵌-springrest-边界-业务-jar-在线改类)
  - [3.1 场景定位](#31-场景定位)
  - [3.2 8 步真实 HTTP 链路（curl 可直接复现）](#32-8-步真实-http-链路curl-可直接复现)
  - [3.3 进阶：导入 Java 8 业务 Jar，改掉其中一个类看业务结果变化](#33-进阶导入-java-8-业务-jar改掉其中一个类看业务结果变化)
  - [3.4 运行中新增业务类，新接口自动可用](#34-运行中新增业务类新接口自动可用)
  - [3.5 不兼容 Jar 原子拒绝，已加载业务不受影响](#35-不兼容-jar-原子拒绝已加载业务不受影响)
  - [3.6 截图：REST 链路、Jar 导入改类、错误提示](#36-截图rest-链路jar-导入改类错误提示)
- [4 场景三｜Z 语言服务自己：不启动 Spring 的纯 Z 全栈服务](#4-场景三z-语言服务自己不启动-spring-的纯-z-全栈服务)
  - [4.1 场景定位](#41-场景定位)
  - [4.2 唯一 z main 入口与启动方式](#42-唯一-z-main-入口与启动方式)
  - [4.3 真实运行态探测：一次请求看到的全部家底](#43-真实运行态探测一次请求看到的全部家底)
  - [4.4 动态业务：新增 Z 代码保存即生效](#44-动态业务新增-z-代码保存即生效)
  - [4.5 截图：纯 Z 工作台与动态业务页](#45-截图纯-z-工作台与动态业务页)
- [5 三种场景怎么选 + 30 秒复现命令](#5-三种场景怎么选-30-秒复现命令)
- [6 边界与版本口径](#6-边界与版本口径)
- [7 直接粘贴 CSDN 与源码地址](#7-直接粘贴-csdn-与源码地址)

---

## 1 先看总览：三种场景分别解决什么问题

| 场景 | 宿主是谁 | 你要做的事 | 最适合的用途 |
|---|---|---|---|
| **① Java 内嵌脚本** | 你的 Java 程序（`ZEmbed`） | 把 Z 类与对象嵌进 JVM，持有一个对象句柄，需要时用 SQL 改类再调用 | 规则引擎、可在线修订的业务逻辑、Agent 自改写与回滚 |
| **② 内嵌 Spring** | Spring Boot 服务（`web:8080`） | Spring 只做 REST 边界，Z 引擎管语义与事务；还能导入 Java 8 及以下 jar 当业务类改 | 不重启调整线上业务、把老 Java 8 jar 纳入在线演化 |
| **③ Z 语言服务自己** | Z 运行时（`z main`，`zweb:28080`） | 不启动 Java Spring 容器，容器/IoC/MVC/连接池全用 Z 源码实现 | 纯 Z 全栈应用、验证语言自身表达能力 |

![三场景总览：内嵌脚本 / 内嵌 Spring / Z 语言服务自己](../demos/screenshots/v093-00-overview.png)

三者的共同底座只有一个：类定义、方法体、对象堆同处一套 SQL 数据平面；改类前走 `Parser + Sema` 静态校验，`COMMIT` 成功后老对象 OID 不变，下一次方法调用按新类定义分派，**服务不用重启**。下面直接进入每一种的代码与实测。

---

## 2 场景一｜Java 内嵌脚本：固定对象不重建，SQL 改类立即分派

### 2.1 场景定位

假设你有一个 Java 程序，希望某段业务逻辑能在运行中改掉，而且**已经创建好的对象不能丢、不能重新 new、不能重启进程**。这就是 `ZEmbed` 的活：Java 侧只拿一个 `ZObject` 句柄，类与方法体交给内嵌 SQL 引擎。

### 2.2 启动即用：一份 SQL 建出运行态类与固定对象

`web/src/main/resources/embed-init.sql` 在启动时执行，先建 `Greeter` 与固定 `@1` 对象，再建一组多类持有结构（`OrderService → OrderRepository → OrderStore`、`OrderItem → Money`），用于 AST 持有树浏览：

```sql
CREATE OR REPLACE CLASS Greeter (version int DEFAULT 1);
ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) {
  return "v" + this.version + ": hello " + name;
}$$;

CREATE OR REPLACE CLASS Money FROM SOURCE $$public class Money {
  public long cents;
}$$;
CREATE OR REPLACE CLASS OrderItem FROM SOURCE $$public class OrderItem {
  public Money price;
  public char sku;
}$$;
CREATE OR REPLACE CLASS OrderStore FROM SOURCE $$public class OrderStore {
  public int capacity;
  public void put(OrderItem item) { this.capacity = this.capacity + 1; }
}$$;
CREATE OR REPLACE CLASS OrderRepository FROM SOURCE $$public class OrderRepository {
  public OrderStore store;
  public void save(OrderItem item) { this.store.put(item); }
}$$;
CREATE OR REPLACE CLASS OrderService FROM SOURCE $$public class OrderService {
  public OrderRepository repository;
  public PricingEngine pricing;
  public OrderItem submit(int qty) {
    OrderItem item = new OrderItem(new Money(0), 'A');
    this.repository.save(item);
    return item;
  }
}$$;
```

### 2.3 Java 侧代码：只负责持有对象与手动分派

真实代码在 `web/src/main/java/z/web/ZEmbedService.java`，核心就是三件事：初始化时执行 SQL、固定持有一个 `ZObject`、把调用与 SQL 转给 `ZEmbed`：

```java
@Service
public class ZEmbedService {
    private final ZEmbed embed;
    private ZObject fixedObject;

    public ZEmbedService(@Value("${z.embed.mode:memory}") String mode,
                         @Value("${z.embed.dir:}") String dir, ...) {
        this.embed = "persistent".equalsIgnoreCase(mode)
                ? ZEmbed.persistent(Paths.get(dir))
                : ZEmbed.inMemory();
    }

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
        return embed.call(target, method, args);   // 按最新类定义动态分派
    }

    public synchronized List<Map<String, Object>> sql(String command) {
        List<SqlResult> results = embed.sql(command);
        // 逐条封装 ok / message / error / rows 返回
        ...
    }
}
```

脱离 Spring 单独用也一样简洁，下面是一个最小可运行片段：

```java
ZEmbed embed = ZEmbed.inMemory();
embed.sql("CREATE OR REPLACE CLASS Greeter (version int DEFAULT 1);\n"
        + "ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) {"
        + " return \"v1: hello \" + name; }$$;");
ZObject obj = embed.newObject("Greeter");
System.out.println(embed.call(obj, "hello", "ZLang"));     // v1: hello ZLang

embed.sql("BEGIN;\n"
        + "CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2);\n"
        + "ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) {"
        + " return \"v2: 你好 \" + name; }$$;\n"
        + "ALTER CLASS Greeter ADD METHOD times AS $$public int times(int k) { return k * 2; }$$;\n"
        + "COMMIT;");
System.out.println(embed.call(obj, "hello", "ZLang"));     // v2: 你好 ZLang，obj 未重建
System.out.println(embed.call(obj, "times", 21));           // 42
```

### 2.4 最小闭环示例：改类 → 同一对象调用 → 事务回滚

在同一套演示台里，用真实接口跑完这条闭环。先看服务启动时固定的对象和默认源码：

```bash
BASE=http://127.0.0.1:8080
curl -s "$BASE/embed/source?class=Greeter"
curl -s "$BASE/embed/object"
curl -s -X POST "$BASE/embed/object/call" -H 'Content-Type: application/json' \
  -d '{"oid":1,"method":"hello","args":["ZLang"]}'
```

```json
{"ok":true,"object":{"oid":1,"class":"Greeter","fields":{"version":1}}}
{"ok":true,"result":"v1: hello ZLang"}
```

执行 SQL 事务改类，再**用同一个 oid=1** 调用：

```bash
curl -s -X POST "$BASE/embed/sql" -H 'Content-Type: application/json' -d '{
  "sql": "CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2);\nALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return \"v2: 你好 \" + name; }$$;\nALTER CLASS Greeter ADD METHOD times AS $$public int times(int k) { return k * 2; }$$;"
}'
curl -s -X POST "$BASE/embed/object/call" -H 'Content-Type: application/json' \
  -d '{"oid":1,"method":"hello","args":["ZLang"]}'
curl -s -X POST "$BASE/embed/object/call" -H 'Content-Type: application/json' \
  -d '{"oid":1,"method":"times","args":[21]}'
```

```json
{"ok":true,"results":[{"ok":true,"message":"CREATED Greeter version=3","rows":[]},
                      {"ok":true,"message":"ALTERED Greeter version=4","rows":[]},
                      {"ok":true,"message":"ALTERED Greeter version=5","rows":[]}]}
{"ok":true,"result":"v2: 你好 ZLang"}
{"ok":true,"result":42}
```

再用一个 `BEGIN / ROLLBACK` 验证事务保护——事务里试图把 `version` 改成 9，回滚后一切保持原样：

```bash
curl -s -X POST "$BASE/embed/sql" -H 'Content-Type: application/json' \
  -d '{"sql":"BEGIN;\nCREATE OR REPLACE CLASS Greeter (version int DEFAULT 9);\nROLLBACK;"}'
curl -s -X POST "$BASE/embed/object/call" -H 'Content-Type: application/json' \
  -d '{"oid":1,"method":"hello","args":["ZLang"]}'
```

```json
{"ok":true,"results":[{"ok":true,"message":"BEGIN"},
                      {"ok":true,"message":"CREATED Greeter version=6"},
                      {"ok":true,"message":"ROLLBACK"}]}
{"ok":true,"result":"v2: 你好 ZLang"}
```

关键点：**`@1` 对象从头到尾没有重建，字段 `version=1` 也没变，变的是类定义与方法分派目标**；`times(21)` 是改类时新增的方法，立刻就能调用。

### 2.5 截图：执行中的内嵌页与 AST 持有树

![场景① 内嵌脚本：默认脚本、固定对象 @1、SQL 改类 v2、同一 OID 调用得 42 与多类持有树](../demos/screenshots/v093-01-embed-script.png)

![内嵌页真实请求响应轨迹：改类后同一对象执行新代码](../demos/screenshots/04-embed-live-reclass.png)

---

## 3 场景二｜内嵌 Spring：REST 边界 + 业务 Jar 在线改类

### 3.1 场景定位

场景一是 Java 代码直接调 `ZEmbed`。场景二把它放进 Spring Boot 服务：**Spring 只负责 HTTP 边界，语言语义、SQL 与事务全部由 `zlang-core` 承担**。更进一步，还可以把一个 Java 8 及以下（`major ≤ 52`）的普通业务 jar 导入运行时，让它像 Z 类一样被 SQL 事务修改，而**正常 Spring 业务接口的结果当场改变**。

启动演示台：

```bash
java -jar dev.zlang-zlang-web-embed-0.9.3-beta.jar
# 打开 http://127.0.0.1:8080/?tab=overview
```

真实代码：`web/src/main/java/z/web/ZEmbedController.java`（`/embed/*` 与 `/embed/business/*`）和 `ZScenarioController.java`（真实探测场景③）。

### 3.2 8 步真实 HTTP 链路（curl 可直接复现）

演示台「② 内嵌 Spring」页签的「▶ 一键跑 Spring 内嵌链路」执行的正是下面 8 个真实请求：

```bash
BASE=http://127.0.0.1:8080
# 1. 运行时信息
curl -s "$BASE/embed/info"
# 2. Java 侧固定持有的 ZObject
curl -s "$BASE/embed/object"
# 3. 默认脚本调用
curl -s -X POST "$BASE/embed/object/call" -H 'Content-Type: application/json' \
  -d '{"oid":1,"method":"hello","args":["ZLang"]}'
# 4. SQL 事务改类（v2 + 新增 times）
curl -s -X POST "$BASE/embed/sql" -H 'Content-Type: application/json' -d '{"sql":"CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2);\nALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return \"v2: 你好 \" + name; }$$;\nALTER CLASS Greeter ADD METHOD times AS $$public int times(int k) { return k * 2; }$$;"}'
# 5. 同一 OID 调用新方法
curl -s -X POST "$BASE/embed/object/call" -H 'Content-Type: application/json' \
  -d '{"oid":1,"method":"hello","args":["ZLang"]}'
# 6. 新增方法立即生效
curl -s -X POST "$BASE/embed/object/call" -H 'Content-Type: application/json' \
  -d '{"oid":1,"method":"times","args":[21]}'
# 7. SQL 回滚验证
curl -s -X POST "$BASE/embed/sql" -H 'Content-Type: application/json' \
  -d '{"sql":"BEGIN;\nCREATE OR REPLACE CLASS Greeter (version int DEFAULT 9);\nROLLBACK;"}'
# 8. 回滚后同一对象恢复执行
curl -s -X POST "$BASE/embed/object/call" -H 'Content-Type: application/json' \
  -d '{"oid":1,"method":"hello","args":["ZLang"]}'
```

实测关键响应（与页面逐字一致）：

```text
GET  /embed/info      → {"ok":true,"mode":"memory","classes":7,"fixedOid":1,"fixedClass":"Greeter"}
GET  /embed/object    → {"ok":true,"object":{"oid":1,"class":"Greeter","fields":{"version":1}}}
POST /embed/object/call (hello) → {"ok":true,"result":"v1: hello ZLang"}
POST /embed/sql       → {"ok":true,"results":[CREATED Greeter version=3, ALTERED ... version=4, ALTERED ... version=5]}
POST /embed/object/call (hello) → {"ok":true,"result":"v2: 你好 ZLang"}
POST /embed/object/call (times) → {"ok":true,"result":42}
POST /embed/sql (BEGIN..ROLLBACK) → BEGIN / CREATED version=6 / ROLLBACK
POST /embed/object/call (hello) → {"ok":true,"result":"v2: 你好 ZLang"}
```

### 3.3 进阶：导入 Java 8 业务 Jar，改掉其中一个类看业务结果变化

这是最贴近真实工程的一幕：`examples/j8/j8-shop.jar` 里有 5 个普通 Java 类（`ShopApp / ShopItem / ShopOrder / ShopRule / ShopService`），订单小票接口 `GET /embed/business/order?level=2` 调用其中的 `ShopApp.summary(level)`。

**第 1 步：导入 jar（字节码离线归一到 Z AST，进入同一 Catalog）**

```bash
BASE=http://127.0.0.1:8080
JAR_B64=$(base64 -w0 examples/j8/j8-shop.jar)
curl -s -X POST "$BASE/embed/jar" -H 'Content-Type: application/json' \
  -d "{\"jarBase64\":\"$JAR_B64\"}"
```

```json
{"ok":true,"import":{"mainClass":"ShopApp","classes":["ShopApp","ShopItem","ShopOrder","ShopRule","ShopService"],
"coverage":{"classes":5,"diagnostics":[],"unsupported":[],"externDowngrades":[],"transactionSafe":true}}}
```

**第 2 步：正常业务请求（改类前）**

```bash
curl -s "$BASE/embed/business/order?level=2"
```

```json
{"ok":true,"class":"ShopApp","method":"summary","level":2,
 "result":"SHOP[2] CNY SUB:250 DIS:25 TOTAL:225"}
```

**第 3 步：事务内修改 jar 里的 `ShopRule`（把币种改成 USD、折扣改成半价）**

```bash
curl -s -X POST "$BASE/embed/sql" -H 'Content-Type: application/json' -d '{
  "sql": "BEGIN;\nCREATE OR REPLACE CLASS ShopRule FROM SOURCE $$\npublic class ShopRule {\n  public static String currency() { return \"USD\"; }\n  public static int discount(int subtotal, int level) { return subtotal / 2; }\n}$$;"
}'
curl -s "$BASE/embed/business/order?level=2"
```

```json
{"ok":true,"results":[{"ok":true,"message":"BEGIN"},{"ok":true,"message":"CREATED ShopRule version=1"}]}
{"ok":true,"class":"ShopApp","method":"summary","level":2,
 "result":"SHOP[2] USD SUB:250 DIS:125 TOTAL:125"}
```

`ShopApp`、`ShopOrder`、`ShopService` 一行没动，只替换了 `ShopRule`，业务小票立刻从 `CNY ... TOTAL:225` 变成 `USD ... TOTAL:125`。

**第 4 步：回滚，业务结果恢复**

```bash
curl -s -X POST "$BASE/embed/sql" -H 'Content-Type: application/json' -d '{"sql":"ROLLBACK;"}'
curl -s "$BASE/embed/business/order?level=2"
```

```json
{"ok":true,"result":"SHOP[2] CNY SUB:250 DIS:25 TOTAL:225"}
```

### 3.4 运行中新增业务类，新接口自动可用

Spring 控制器里还有一个正常业务接口 `GET /embed/business/invoice?level=2`，它调用 `ShopTax.invoice(level)`。这个类 jar 里本来没有，运行中新增即可：

```bash
curl -s -X POST "$BASE/embed/sql" -H 'Content-Type: application/json' -d '{
  "sql": "CREATE OR REPLACE CLASS ShopTax FROM SOURCE $$\npublic class ShopTax {\n  public static int rate(int total) { return total * 6 / 100; }\n  public static String invoice(int level) {\n    return \"TAX:\" + rate(ShopService.total(level)) + \" | \" + ShopService.receipt(level);\n  }\n}$$;"
}'
curl -s "$BASE/embed/business/invoice?level=2"
```

```json
{"ok":true,"results":[{"ok":true,"message":"CREATED ShopTax version=1"}]}
{"ok":true,"class":"ShopTax","method":"invoice","level":2,
 "result":"TAX:10 | CNY SUB:250 DIS:25 TOTAL:225"}
```

### 3.5 不兼容 Jar 原子拒绝，已加载业务不受影响

导入 `j8-incompatible.jar`（Java 11 编译，`major=55` 且带 `invokedynamic`）会被**安装前**原子拒绝，不会污染已加载的类：

```bash
BAD_JAR_B64=$(base64 -w0 examples/j8/j8-incompatible.jar)
curl -s -X POST "$BASE/embed/jar" -H 'Content-Type: application/json' \
  -d "{\"jarBase64\":\"$BAD_JAR_B64\"}"
curl -s "$BASE/embed/business/order?level=2"
```

```json
{"ok":false,"error":"导入失败：jar 含不兼容内容（仅支持 Java 8 及以下 major ≤ 52 与已映射子集），共 3 项: class 版本高于 Java 8（major > 52）: j8incompatible.Incompatible11 major=55 | j8incompatible.LambdaApp.apply 不支持指令 opcode=186 @0 | 不支持的方法所属类: java.util.function.IntUnaryOperator.applyAsInt"}
{"ok":true,"class":"ShopApp","method":"summary","level":2,
 "result":"SHOP[2] CNY SUB:250 DIS:25 TOTAL:225"}
```

支持范围一句话：**Java 8 及以下（`major ≤ 52`）＋ 已映射的 Java 标准库子集**；`j7-demo.jar` 同样可跑，而 lambda / `invokedynamic` / `jsr/ret` / 未映射标准库会被明确列出拒绝。

### 3.6 截图：REST 链路、Jar 导入改类、错误提示

![场景② 内嵌 Spring：Spring 宿主边界与 8 步真实请求响应轨迹](../demos/screenshots/v093-02-embed-spring.png)

![导入 Jar：5 类导入成功 → 持有树与 ShopRule 源码 → 事务改类 → 业务 API 结果对比](../demos/screenshots/10-jar-import-business-compare.png)

![不兼容 jar 原子拒绝安装，随后同一业务请求仍正常返回](../demos/screenshots/06-jar-incompatible-error.png)

---

## 4 场景三｜Z 语言服务自己：不启动 Spring 的纯 Z 全栈服务

### 4.1 场景定位

前两种里，宿主是 Java / Spring。第三种把宿主也换成 Z：**整个 Web 服务由 Z 源码实现，不启动 Java Spring 容器，只依赖 `lib/z.jar`**，由 `z.engine.Main` 以唯一 `z main` 入口启动。适合验证语言自身能力，或搭建一套可在线改业务的纯 Z 应用。

`dist/zweb-v0.9.3-beta.zip` 解压即跑，监听 `28080`。

### 4.2 唯一 z main 入口与启动方式

入口 `src/main/z/main.z` 只有两行：

```z
import z.spring.boot.SpringApplication;
SpringApplication.run("z.demo");
```

启动：

```bash
cd zweb && bash run.sh
# 浏览器打开 http://127.0.0.1:28080/
```

容器、IoC、MVC、MyBatis 注解映射、连接池、JDBC、zdb、动态发布全部是 Z 源码；`application.properties` 保留 Spring 风格配置键，由 Z 侧 `ConfigLoader` 读取。

### 4.3 真实运行态探测：一次请求看到的全部家底

```bash
curl -s http://127.0.0.1:28080/api/framework/overview
```

实测响应（节选）：

```json
{"ok":true,"name":"zlite · zlib 轻量级业务开发框架","stdlibCount":216,"zbcVersion":10,
 "routes":88,"beans":18,"sourceFiles":318,"zFiles":182,"astClasses":198,
 "dbUrl":"jdbc:zdb:memory:zlib","poolMax":10,"poolIdle":2}
```

演示台「③ Z 语言服务自己」页签并不是写死的介绍文字，而是每次点击都通过 `GET /api/scenarios/zweb/probe` 真实请求 `28080` 的 `/api/framework/overview` 与 `/api/omnicode/info` 拿运行态数据：

```json
{"ok":true,"base":"http://127.0.0.1:28080",
 "overview":"{\"ok\":true,...,\"routes\":88,\"beans\":18,\"zFiles\":182,\"astClasses\":198,\"stdlibCount\":216,...}"}
```

工作台 7 个顶层页签：项目介绍、数据库操作、API 接口、全量代码、AST 类持有树、动态业务、OmniCode；前端由 `zlite + zedit` 驱动。

### 4.4 动态业务：新增 Z 代码保存即生效

场景三也支持在线业务演化。在「动态业务」页左侧修改 `dynamic/hello.z`，点「保存并校验 AST」后立刻可调用 `GET /api/business/hello`；右侧可输入业务名直接生成并保存新 `dynamic/*.z`，再通过 `/api/framework/business/call` 调用，无需重启。

下面是页面上真实的 `dynamic/hello.z` 代码形态：

```z
import std.json.Json;
import std.json.JsonValue;

/** 动态新增业务示例：无需重启，保存后即可 GET/POST /api/business/hello 调用。 */
public static String handle(String args) {
  JsonValue input = Json.parse(args);
  String name = input.field("name").isNull() ? "zlib" : input.field("name").asString();
  int times = input.field("times").isNull() ? 1 : input.field("times").asInt();
  if (times < 1) times = 1;
  return "{\"ok\":true,\"greeting\":\"Hello, " + name + "!\",\"times\":"
       + times + ",\"engine\":\"zlite + zedit + zlang\"}";
}

public static void main() { print(handle("{\"name\":\"zlib\",\"times\":2}")); }
```

多类批量发布走 `BusinessPublisher.z` 的变更集事务：`zclass.commit(classNames, sources)` 先做内核语义校验与原子提交，再由 `publishBatch` 两阶段注册 Bean / 统一依赖注入 / 重建路由，任一步失败逆序恢复 Bean、注入、路由、内核类定义与文件。

### 4.5 截图：纯 Z 工作台与动态业务页

![场景③ Z 语言服务自己：88 路由 / 18 Bean / 182 .z / 198 AST 类 / 216 标准类](../demos/screenshots/v093-03-zweb-service.png)

![动态业务：左侧修改 Demo 业务类即时生效，右侧新增 Z 业务代码保存即调用](../demos/screenshots/09-zlib-live-business.png)

---

## 5 三种场景怎么选 + 30 秒复现命令

| 你的需求 | 选哪个 | 入口 |
|---|---|---|
| 在已有 Java 程序里嵌入可在线改的业务逻辑 | **场景①** | `ZEmbed.inMemory()` / `persistent(Path)` |
| 已有 Spring 服务，想不重启改业务，或把 Java 8 jar 纳入在线演化 | **场景②** | `web:8080` 的 `/embed/*` 与 `/embed/business/*` |
| 想用纯 Z 写完整个后端，不依赖 Java Spring | **场景③** | `zweb:28080` 的 `z main` |

从 **https://gitee.com/zhouzuoli/zlang/releases** 下载 `v0.9.3-beta` 三个包后：

```bash
# ① zlang 内核 jar：CLI、ZEmbed、TSL-J8
java -jar dev.zlang-zlang-core-0.9.3-beta.jar --help

# ② web 三场景演示台（8080，包含场景 ① 的实时交互、场景 ② 的业务链路与对场景 ③ 的真实探测）
java -jar dev.zlang-zlang-web-embed-0.9.3-beta.jar
# http://127.0.0.1:8080/?tab=overview
# 直达：?tab=embed&demo=1、?tab=spring&demo=1、?tab=zweb、?tab=jar

# ③ zweb 整合包（28080，z + zlib + 前端，唯一 z main 入口）
cd zweb && bash run.sh
# http://127.0.0.1:28080/
```

---

## 6 边界与版本口径

诚实说明当前 `v0.9.3-beta` 的边界，方便判断能不能用：

- 多数对外 API 仍为 `experimental`；SQL 暂不支持 `JOIN`、子查询、`ORDER BY`、聚合。
- TSL-J8 只支持 **Java 8 及以下（`major ≤ 52`）＋ 已映射子集**；不兼容 jar 安装前原子拒绝；`extern` 降级调用不受事务回滚保护。
- 同一持久化目录不可并发打开两套 `ZEmbed`；没有完整 Java 反射与第三方包生态，扩展路径是自己用 Z 实现、导入范围内 Java 8 jar、或通过 `NativeRegistry` 桥接。

验证结果：`./mvnw verify` 内核 249 + web 42 个 JUnit 用例通过；zweb 自带 `test.sh` 17 通过 / 0 失败；三个发行包均解压实跑验证。

---

## 7 直接粘贴 CSDN 与源码地址

本文所有截图均来自 `v0.9.3-beta` 真实运行服务，另提供**图片已 base64 内嵌、目录可点击跳转的可直接粘贴版**：`docs/CSDN-ZLANG-三场景实战-可直接粘贴.html`——用浏览器打开后 `Ctrl+A` 全选、`Ctrl+C` 复制，直接粘贴进 CSDN 编辑器即可发表，无需逐张上传图片。

> 仓库：**https://gitee.com/zhouzuoli/zlang**
> 纯 Z Web 框架：**https://gitee.com/zhouzuoli/zlib**
> 发行页：**https://gitee.com/zhouzuoli/zlang/releases**
