# Z 语言：可实时修改的嵌入式语言内核

Z 是一门用 Java 实现的静态类型语言。它最核心的能力不是"能编译运行"，而是：

> **程序在运行中可以直接改——像操作数据库一样，用 SQL 建类、改类、改对象、加方法，改完立刻生效，无需重启、无需重新编译。**

编译执行、源码直跑、SQL 实时修改共享**同一个语言内核**。源码语法类 Java，支持八种基础数据类型。一个 `zlang-core/target/z.jar` 就是全部。

```
         ┌──────────────── 单一内核 ────────────────┐
源码 .z ──┼─> 编译 .zbc ─> VM 执行                  │
         ├─> 源码直跑（解析 + 类型检查 + AST 解释）  │
         └─> SQL 实时修改 ─> 渲染源码 ─> 同一 Parser/Sema ─┘
                                      \── 同一对象堆 / GC /
```

---

## 一、核心特点（先看这里）

### 特点 1：实时运行，改完即跑

源码不需要先编译成字节码才能跑。加载 → 类型检查 → 直接解释执行，也可以走编译后的 `.zbc`。更关键的是**运行目录可热重载**：改了源码重新加载，对象堆、GC、函数表都在同一个引擎里延续。

```bash
java -jar zlang-core/target/z.jar                         # 零参数：加载示例立即运行
java -jar zlang-core/target/z.jar --demo                  # 动态渲染热重载演示
```

### 特点 2：像 SQL 一样修改语言本身

这是 Z 与其他嵌入式语言最大的不同。类不是编译期写死的结构，而是**可持久化的数据**：

```sql
-- 运行中创建一个类
CREATE CLASS Counter (value int DEFAULT 0, step int DEFAULT 1);

-- 运行中给这个类加一个方法（方法体就是一段 Z 源码）
ALTER CLASS Counter ADD METHOD doubleValue AS
  "public int doubleValue() { return this.value * 2; }";

-- 运行中插入对象、调用刚加的方法
INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID;
CALL @1.doubleValue();        -- 立刻返回 20
SELECT OID, value FROM Counter WHERE value >= 10;
```

每一次 DDL 都会把类定义**重新渲染成 Z 源码，再走同一套 `Parser + Sema` 校验**。所以"改类"和"写源码"用的是同一个类型系统，不会出现两套规则漂移。字段类型也能改，已有对象自动迁移：

```sql
ALTER CLASS Counter MODIFY FIELD step FROM int TO long;   -- checked 转换，溢出则回滚
ALTER CLASS Counter ADD FIELD tag char DEFAULT 'A';       -- 老对象补默认值
ALTER CLASS Counter DROP FIELD tag;
```

### 特点 3：SQL 建的类，源码里直接 `new`

`z.host.ZHost` 把 SQL Catalog 里的类渲染成 Z 源码，拼在你的程序前面。于是 SQL 定义的类型对源码完全可见：

```java
ZHost host = new ZHost(Paths.get(".zrun"));
host.sql("CREATE CLASS Acc (total int DEFAULT 0);");
host.execute("public static void main() { Acc a = new Acc(2); print(a.total); }");
```

### 特点 4：批量执行与源码直跑（`RUN`）

SQL 不只是查数据，还能**执行逻辑**：

```sql
ALTER CLASS Acc ADD METHOD bump AS $$public int bump(int x) {
  this.total = this.total + x;
  return this.total;
}$$;
RUN CLASS Acc CALL bump(2);          -- 遍历该类所有实例执行方法

RUN SOURCE $$public static void main() { print(42); }$$;   -- 直接跑一段 Z 程序
```

`$$...$$` 是原样代码块，里面的换行、`"`、`;` 都不用转义。`RUN` 是执行求值，不写 WAL，重启不会重放历史执行。

### 特点 5：单一内核，双语法，八类型

- **一种内核，两种语法**：类 Java 语法是当前示例与生成代码的默认语法；早期 `fn/var/->` v1 语法仅保留兼容和历史回归，后续废弃。两者解析到同一套 AST，共享类型检查器与解释器。
- **八种基础类型**：`byte short int long float double char boolean`，含 checked 类型转换。
- **双执行模式**：同一程序可在 AST 解释器与字节码 VM 上跑出逐字节一致的结果（有测试保证不漂移）。
- **对象堆 + GC**：标记-清除、可插拔根集、free list 复用。
- **持久化恢复**：`.zrun` 目录存类定义、对象数据、WAL、快照，重启后自动恢复。

### 特点 6：独立类库（按类编译 `.zbc`，调用方无需源码）

- **命名空间**：`package` / `import` / 全限定名；`import std.util.Counter;` 后可直接 `new Counter(...)`、`Counter.of(9)`。
- **语言地基**：`T[]` 数组与下标、`extern` 原生函数白名单、类继承 `extends` 与虚方法重写、`abstract` 类与方法、`static` 字段与 `static {}`、`final` 类/方法/字段/参数、`synchronized` 对象/数组监视器、接口 `implements`、`try/catch/finally/throw` 与 `try (AutoCloseable r = ...)`、类级泛型 `<T>`（类型擦除）、`enum` 枚举与 `switch`、`@interface` 注解与运行期读取、8 个包装类与自动装箱拆箱、构造器重载与 `this(...)` 委托、增强 `for (T x : array | iterable)`、`instanceof` 类型判断。
- **稳定编译产物**：ZBC3 v9 二进制格式（magic + 常量池 + 类型化签名 + 注解元数据 + `final`/`abstract`/`@interface` 标记 + 全部构造器签名 + 类/方法级泛型参数与上界 + 未擦除的方法泛型签名 + 接口 `default` 标记 + `throwsTypes` 受检异常声明），按类产出 `.zbc`；`Sema` 直接从 `.zbc` 读取符号表，调用方**不需要库源码**。
- **双模式一致**：源码直跑通过 `LibraryBridge` 调用同一份 `.zbc`，编译执行由 `Vm` 直接执行；库对象与源码对象共享同一 `ObjectTable` 与统一 OID；类库回调源码对象（如 `Comparator`）通过 `Vm.MethodCallback` 回派解释器。
- **标准目录**：标准类库源码与构建工具统一放在 `stdlib/`（按 package 分子目录，共 212 个 Z 源码类），不放 `examples/`；`String` 仍由内核内置，异常体系由 `stdlib/std/lang/` 的 Z 源码实现（内核仅保留未加载类库时的兼容引导签名）。

```bash
./mvnw clean package            # 自动把 212 个标准类打成 z/stdlib/stdlib.zbc 内嵌进 zlang-core/target/z.jar
bash stdlib/build.sh            # stdlib/std/**/*.z -> build/stdlib/lib/**/*.zbc（212 个标准类，z.stdlib 3.5.0）
bash stdlib/test.sh             # Z 源码级标准库测试（ztest，61 个用例）
bash examples/zbc/build.sh      # 构建标准库 -> app.zbc2 -> 运行，输出覆盖全部标准库
```

**开箱即用（无需 `--lib` 与外部 `.zbc`）**：`z.jar` 已内嵌完整标准库（`/z/stdlib/stdlib.zbc`，含 212 个类与 `zlib.json`）。

```bash
java -jar zlang-core/target/z.jar --stdlib Main.z                 # 源码直跑 + 全量标准库
java -jar zlang-core/target/z.jar --stdlib demos/dynamic-render    # 目录加载运行
java -cp zlang-core/target/z.jar z.compiler.Main --stdlib Main.z -o Main.zbc2
java -cp zlang-core/target/z.jar z.vm.Main Main.zbc2 --stdlib      # 编译执行同样自带标准库
java -cp zlang-core/target/z.jar z.engine.ZTestMain --stdlib stdlib/tests/reflection_tools.z
# Java 宿主 API：ZEngine.withStandardLibrary(System.out::println) 或 ZbcLibrary.standard()
```

### 特点 6A：标准类库（`stdlib/`，Z 语言实现）

| 包 | 主要内容 |
|---|---|
| `std.lang` | 8 个包装类（`Boolean/Byte/Character/Short/Integer/Long/Float/Double`，含 `parseInt/parseLong/compare` 等 Java 风格别名）、`StringBuilder`（`char[]` 可变缓冲）、`System`（`out/err` 标准流、时间、属性、`arraycopy`、受控 `exit`）与 41 个异常/错误类（`Throwable/Exception/RuntimeException/Error/...` 及其子类） |
| `std.util` | `List/ArrayList`、`Map/HashMap`、`Set/HashSet`、`Objects`、`Optional`、`Arrays.sort`、`ArrayUtil`、`Counter`、`IntList`、`Pair`、`StringList`；`Iterator/Iterable/Comparator/Queue/Deque`、`ArrayListIterator/HashSetIterator/ArrayIterator`、`Collections`（sort/reverse/shuffle/fill/max/min）、`LinkedList`、`ArrayDeque`、`LinkedHashMap`、`TreeMap`、`TreeSet` |
| `std.text` | `Strings`（`split/join/format/startsWith/endsWith/repeat/...`）与内置 `String` 扩展 |
| `std.reflect` | `Annotations`（运行期读取类/方法/字段注解与 `@interface` 默认值）、`Class/Method/Field`（受限反射：只操作已加载 Z 类与 Z 对象，禁止触达宿主 Java 类） |
| `std.io` | `AutoCloseable`、`InputStream/OutputStream`、`Reader/Writer` 基础接口；`ByteArray*`、`FileInputStream/FileOutputStream`、`FileReader/FileWriter`、`BufferedReader/BufferedWriter`、`PrintStream`、`StdoutStream/StderrStream` 继承实现；`File/Path/Files/Stdio/Console`；`ObjectSerializer` 长度前缀二进制对象序列化；`RandomAccessFile` 随机访问；`Resources` 授权根目录只读资源查询与读取 |
| `std.net` / `std.codec` / `std.regex` | `HttpClient`（GET/POST/HEAD/文件下载，支持 HTTPS）、`Socket`、`Uri`；`Base64/Hex/UrlCodec/Charsets/Zip`；`Pattern/Matcher/Regex` |
| `std.json` / `std.log` | `JsonValue` 值树 + `JsonParser` 递归下降解析/序列化；`ObjectJson` 任意 Z 对象 ↔ JSON 无损编解码；`Logger` 级别日志 |
| `std.time` | `Clock/Time`、`Duration`、`Instant`、`LocalDate`、`LocalDateTime`、`DateTimeFormatter`、`ZoneId`/`ZonedDateTime` |
| `std.math` / `std.concurrent` / `std.test` | `Math/MathExt`；`Mutex/AtomicInt/AtomicLong/Thread/ReentrantLock/Semaphore/CountDownLatch/ConcurrentHashMap/ThreadLocal/Callable/Future/ExecutorService`；`Assert`（`assertTrue/assertEquals/assertThrows` 等断言库） |

### 特点 7：多线程与并发

- **宿主地基**：`ExecutionGate` 读写锁（多读者并发、单写者独占，写锁作 GC 安全点）；`ObjectStore` 线程安全 OID 与字符串驻留；`ObjectHeap` 同步分配/回收，支持多解释器帧共同注册 GC 根；`StaticStore` 按类初始化互斥量。
- **语言级同步**：`synchronized (objOrArray) { ... }` 绑定可重入对象监视器，源码直跑与 ZBC3 字节码 VM 共用 `Monitors`；异常、`return`、`break`、`continue` 均安全释放监视器。
- **标准并发库**：`std.concurrent`（`Mutex` / `AtomicInt` / `Thread`），配合 `concurrent.*` 原生白名单；`Thread("worker")` 启动独立 Z 调用帧执行无参顶层函数或 `ClassName.staticMethod`，共享统一对象表、静态字段与监视器。
- **安全边界**：`NativeRegistry.standard()` 注册全部官方签名（保证标准库离线编译），但文件系统与网络能力在运行期默认拒绝，需宿主显式授权：`ZEngine.withFileSystem(root)` / `ZEngine.withCapabilities(sink, fsRoot, args, allowNetwork)` 或 CLI `--fs-root dir`、`--net`、`--args ...`；所有路径被限制在授权根目录内，禁止 `../` 穿越。线程启动器仅由 `ZEngine` 装配，编译与类库加载可离线完成。

```java
import std.concurrent.AtomicInt;
import std.concurrent.Thread;

public class Shared { public static AtomicInt counter = new AtomicInt(0); }
public static void worker() {
    for (int i = 0; i < 200; i++) Shared.counter.incrementAndGet();
}
public static void main() {
    Thread[] ts = new Thread[4];
    for (int i = 0; i < 4; i++) { ts[i] = new Thread("worker"); ts[i].start(); }
    for (int i = 0; i < 4; i++) ts[i].join();
    print(Shared.counter.get()); // 800
}
```

---

## 二、30 秒体验：一条命令看懂"实时 + 可改"

```bash
cd D:\work\git\zlang
java -jar zlang-core/target/z.jar --debug --sql \
  "SHOW CLASSES; UPDATE Counter SET step = 2 WHERE OID = @1; CALL @1.inc(); SELECT OID, value, step FROM Counter;"
```

这条命令会：加载 3 个 Java 语法示例 → 把示例里的类注册进 SQL Catalog → 用 SQL 改对象字段 → 调用源码里的 `Counter.inc()` → 用 SQL 看到改动结果。

真实输出：

```text
UPDATED 1
CALL inc -> 2
OID | value | step
@1  | 2     | 2
```

---

## 三、功能操作

### 3.1 语言能写什么

```java
public class Counter {
    private int value;
    private int step;

    public Counter(int value, int step) {
        this.value = value;
        this.step = step;
    }

    public int inc() {
        this.value = this.value + this.step;
        return this.value;
    }
}

public static int factorial(int n) {
    if (n <= 1) return 1;
    return n * factorial(n - 1);
}

public static void main() {
    byte b = 1;  short s = 2;  int i = b + s;
    long l = i + 3L;  float f = 1.5f;  double d = f + 2.0d;
    char c = 'A';  boolean ok = true;
    Counter counter = new Counter(10, 2);
    print(counter.inc());
    for (int k = 0; k < 3; k++) print(k);
}
```

已实现：类 / 字段 / 构造器 / 方法 / 方法重载（按签名区分）/ 访问控制、`if/else`、`for/while/do/break/continue`、三元、复合赋值、强转、位运算、递归、方法链、短路逻辑、对象引用、标准库 `String` 与 GC。

**标准库 `String`（ZObject 类）**：`"hello"` 字面量按内容驻留进统一 `ObjectStore`（占 oid、进关系图、计入 `count(String)`）；`+` 拼接生成非驻留新对象，由 GC 回收；`==` 按内容比较；内置方法 `length / charAt / substring / equals / isEmpty / indexOf / concat / parseInt / toString`；`print(String)` 输出原文；SQL 字段类型 `String` 支持默认值与持久化往返。规格见 `spec/String-standard-library-design.md`，示例见 `demos/string-demo/main.z`。

**内置 `count(类名)`**：查询统一数据平面中该类的当前实例数，返回 `int`。参数是类名标识符（如 `count(Sensor)`、`count(String)`），源码直跑与编译执行两种模式都支持。循环示例 `demos/live-graph/main.z` 就用它自行判断——每类达到 100 个实例即 `return` 不再 `new`，对象数量由示例代码掌控，而非引擎底层强制拦截。

**统一对象表**：`ObjectHeap` 直接建在 `ObjectStore` 上，运行时 `new` 的对象与 SQL `INSERT` 的对象共用唯一 oid 分配器，不再有静态 `ZObject.NEXT_OID` 与事后搬运。

### 3.2 SQL 能做什么

**类与 Schema**

```sql
CREATE CLASS Counter (value int DEFAULT 0, step int DEFAULT 1);
CREATE OR REPLACE CLASS Counter FROM SOURCE "public class Counter { ... }";
DESCRIBE CLASS Counter;
SHOW CLASSES;
DROP CLASS Counter;
ALTER CLASS Counter ADD FIELD tag char DEFAULT 'A';
ALTER CLASS Counter DROP FIELD tag;
ALTER CLASS Counter MODIFY FIELD step FROM int TO long;
ALTER CLASS Counter ADD METHOD doubleValue AS "public int doubleValue() { return this.value * 2; }";
ALTER CLASS Counter DROP METHOD doubleValue;
```

**对象增删改查**

```sql
INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID;
SELECT OID, value, step FROM Counter WHERE value >= 10 AND step < 5;
UPDATE Counter SET value = 99 WHERE OID = @1;
DELETE FROM Counter WHERE OID = @1;
```

`WHERE` 支持 `= != <> < <= > >=`、`IS NULL / IS NOT NULL`、`AND / OR`。字段支持八种基础类型与 `String` 引用类型，字面量含 `123 / 123L / 1.5f / 1.5d / 'A' / "hello" / true / false / null / @1`。

**调用方法 / 批量执行**

```sql
CALL @1.inc();
CALL @1.setStep(5);
RUN CLASS Acc CALL bump(2);
RUN SOURCE $$public static void main() { print(42); }$$;
```

**事务与持久化**

```sql
BEGIN;
INSERT INTO Counter (value) VALUES (1);
COMMIT;        -- ROLLBACK 丢弃变更；COMMIT 先写 WAL 再安装
CHECKPOINT;    -- 写全量快照
SHOW COMMANDS;
SHOW STATUS;
EXIT;
```

失败命令不写 WAL，只读命令不写 WAL，重启从 `.zrun` 恢复。

### 3.3 宿主 API（统一数据引擎）

数据面板已整体迁入 `z.db.data.*`，zdb 现由一个统一引擎同时承载两套执行能力：

| 门面 | 用途 | 特点 |
|---|---|---|
| `z.host.ZHost` | 源码引擎 + SQL 数据面板 | SQL 建的类源码可见、批量 RUN、运行态快照（含 SQL 执行日志） |
| `z.host.SourceClasses` | 源码类块抽取 | 按 `class` 声明切出完整类块，Web 代码页创建类与命令行调试入口共用 |
| `z.db.ZdbDataEngine` | 统一数据引擎 | 一个实例同时跑对象数据面板与关系表两套 SQL |
| `z.db.ZdbEngine` | 纯关系表引擎 | `CREATE TABLE`、B+Tree 索引、表锁、UndoLog、JDBC |

```java
try (ZdbDataEngine engine = ZdbDataEngine.open(Paths.get(".zrun"))) {
    // 对象数据面板：可持久化、可实时改类、CALL 源码方法
    engine.dataSql("CREATE CLASS Counter (value int DEFAULT 0); INSERT INTO Counter (value) VALUES (10);");
    // 关系表：内存表 SQL
    engine.tableSqlAndPrint("CREATE TABLE t (id INT PRIMARY KEY);", System.out);
}
```

包结构映射（旧入口 `z.sql.Main` 保留为薄适配，转发到新实现）：

```text
z.sql.*      → z.db.data.sql.*       SQL AST / Lexer / Parser / 多语句切分 / ZsqlMain
z.console.*  → z.db.data.engine.*    SqlEngine / SqlResult / SchemaSource / Repl
z.store.*    → z.db.data.store.*     Catalog / ClassDef / ObjectStore / 持久化 / JSON
```

---

## 四、如何使用

### 4.1 构建（Spring Boot 父子多模块）

环境：JDK 11+。项目自带 Maven Wrapper，无需全局 Maven。父 pom 采用 Spring Boot 2.7.18 的依赖管理。

```text
zlang/
  pom.xml            父模块：聚合 zlang-core + zlang-web，Spring Boot 2.7.18 依赖管理
  zlang-core/        内核模块：语言/编译器/VM/源码引擎/统一数据引擎(z.db)/宿主门面
  zlang-web/         Web 模块：Spring Boot REST API + HTML/JS 演示界面
  examples/ tests/ demos/    测试与示例资源（保留在仓库根，surefire 工作目录指向根）
```

```bash
cd D:\work\git\zlang
./mvnw clean verify                       # 构建全部模块 + 全部测试（推荐入口）
./mvnw -pl zlang-core -am test            # 只测内核模块
.\mvnw.cmd clean verify                   # PowerShell / CMD
```

### 4.1.1 启动 Web 演示界面

```bash
# 方式一：Spring Boot 可执行 jar（推荐）
java -jar zlang-web/target/zlang-web-1.0.0-SNAPSHOT.jar
# 自定义端口
java -jar zlang-web/target/zlang-web-1.0.0-SNAPSHOT.jar --server.port=8081

# 方式二：Maven 插件启动
./mvnw -pl zlang-web -am spring-boot:run
```

浏览器打开 `http://localhost:8080`（默认端口 8080），即可看到 HTML/JS 演示台：
- **源码运行**：编辑类 Java 语法 Z 源码，点「运行」由后端真实解释/编译执行；默认示例全部使用 Java 语法；
- **SQL 数据面板**：建类、改方法、INSERT、CALL、RUN、事务，点「执行」立即看结果；
- **一键示例**：内置 4 个完整示例（Java 语法算术/循环/SQL CRUD+改方法/批量 RUN），一键运行看分阶段输出；
- **运行态**：实时工作台，每 1 秒自动刷新，按功能分区而非堆叠：
  - **左侧默认显示工作目录源码树**：项目根下全部 `.z`（排除 `target`/`build`/隐藏目录），文件与目录节点只显示类名/目录名、完整路径悬浮显示；单击文件/目录即在代码页显示内容并设为当前加载目标；原左侧整块类列表已移走；
  - **顶部运行控制**：与工具按钮同层级，下拉列出**工作目录全部 `.z` 源码**（`GET /api/workspace/run-targets`），**只显示类名**，完整相对路径、入口与 main 信息在悬浮提示中；默认选中多类实时对象演示 `demos/live-graph/main.z`（主类 `Sensor`，加载 `Sensor / Reading / Dashboard` 三个类）；「单次运行」走 `POST /api/workspace/run`，只加载所选文件所在目录的入口 + 非 main 依赖并执行真实 main，main 中 `new` 出的对象会同步到统一对象库；「循环运行」每 2 秒重复同一路径，堆对象与关系图随之实时增长；不补 main、不做方法级运行、不依赖「代码」页；
  - **中栏五个顶层页签**：`类` / `SQL` / `代码` / `关系图` / `SQL命令`；`类` 下恰好四个子页 `数据` / `字段` / `方法` / `引用`；`SQL` 只有 SQL 执行，无子页；`代码` 独立成页，作为后续加载代码的入口；
  - **代码页**：目录树已迁至左侧常驻位置（默认显示，不随顶层页签切换），本页只保留右侧文件/目录内容预览；在左侧树点选即自动切到代码页显示内容并设为「当前文件或目录修改指向」，当前类与 DDL 入口实时跟随；「加载并创建类」**只按完整类定义加载**（`CREATE OR REPLACE CLASS ... FROM SOURCE`），不补 main、不执行入口、不调用顶层函数；DDL 不占独立面板，点按钮在弹窗查看/复制/修改；**中栏不再保留任何结果块**；
  - **类 DDL 弹窗**：按 `类 / 字段 / 方法` 三个区块独立切换，各自显示自己的内容与 DDL——类区显示类 DDL 与渲染源码，字段区点字段看字段详情与 `ADD/MODIFY/DROP FIELD` DDL，方法区点方法看方法源码与 `ADD/DROP METHOD` DDL；点 DDL 行填入 SQL 编辑器，底部「复制 DDL → SQL 执行」填当前类 DDL；字段/方法的增删改在各自区块内操作；
  - **SQL 运行示例**：含「删除实例 · DELETE」（`DELETE FROM ... WHERE OID = @n`）、「实例不存在」与「语法错误」示例，失败语句以 `[ERR]` 连同错误详情记入底部 SQL 日志；
  - **关系图页**：从无入边的入口类开始按引用层次展开并带方向箭头；显示全部类、全部堆对象与类型/实例/对象引用边（不做快照截断）；入口类高亮，悬浮节点查看字段、方法、实例数、DDL 或对象字段值与引用；**单个类节点可独立拖拽**，相连边实时重连且位置在重绘后保留；按住画布空白处拖动可平移，滚轮或按钮以指针为中心缩放（比例标签、放大/缩小/复位），点「全屏」占满视口，`Esc` 退出，离开运行态也会自动退出；点「重新渲染」重新拉取并整图重画且保留当前视图比例与平移，状态轮询时也会自动刷新；
  - **SQL命令页**：关系图之后的同级页签，改为**两栏工作台**——左侧是控制台（一次提交一条命令，`help` / `help <命令名>` 给帮助），输入时自动提示关键字、运行态类、字段、对象数据 OID 与类方法，Tab/↑/↓ 采纳提示，Enter 执行、Ctrl+Enter 直接执行，查询结果以表格回显；右侧仍按 `DDL / DML / CALL·RUN / DESCRIBE·SHOW / 事务与持久化` 分类列出**全部 24 条已实现命令**，每条给出语法、说明、注意事项与一段完整可运行示例，可「复制语法」「复制示例」「填入 SQL 执行」「填入控制台」，也可一键复制全部示例；两栏中间的分隔条可拖动改变宽度（保存本地偏好）；只展示解析器真实支持的语法，设计稿中未实现的 `ORDER BY` / `LIMIT` / `CASCADE` / `USING` / `CALL Class.method(...)` 明确标注为未实现；
  - **底部日志窗口**：保留 `运行日志（含执行记录与循环实例）/ SQL执行 / 查询结果 / 类列表` 四个页签；最右侧原「循环实例」已改为「类列表」，承载完整类树（字段 / 方法 / 实例 / 引用），单击类名选中并在中栏显示，双击打开编辑弹窗，循环状态并入「运行日志」；`SQL执行` 统一收录每条 SQL 的状态、返回行摘要以及代码页目录加载/建类摘要；`查询结果` 把 SELECT / SHOW / DESCRIBE / CALL 等带返回行的语句单独渲染成表格（列名、全部行，可复制），SQL 执行后自动切到对应页；顶部 SQL 数据面板的查询也以表格单独显示；拖动顶部分隔条可上下调整高度，点「停靠：下方/右方」可切换到底部或右侧；
- **循环运行实例**：顶部选中工作目录 `.z` 后，每 2 秒重复加载并运行该源码的真实 main；默认多类示例每轮分配 `Sensor / Reading / Dashboard` 三个对象并同步进对象库，类数据面板与关系图实时增长；不选路径时兼容旧版 `TickCounter.step()` 实例循环（100 次归零）和示例目录循环；按钮运行时变为「停止循环」，更新期间仍可在 SQL 页实时新增/修改类；
- **类弹窗编辑**：在底部「类列表」双击类名或在「代码」页点「当前类 DDL / 修改」打开弹窗，三个独立区块分别处理类 DDL、字段与方法，可查看/复制 DDL、编辑/应用 DDL、新增/删除字段、改字段类型、新增/删除方法；
- **滚动条**：全站统一细窄圆角滚动条，hover 高亮；
- **会话隔离**：每个浏览器会话有独立 `.zrun` 临时目录，可点「新会话」重置。

REST API（前端全部走这些接口真执行）：

```text
GET  /api/health              健康检查
POST /api/session             新建隔离会话 → sessionId
POST /api/source/run          {sessionId, source}        运行源码
POST /api/source/directory    {sessionId, dir}           加载白名单示例目录并运行 main
GET  /api/directories         白名单示例目录清单（源码运行/一键示例使用；顶部运行控件已改用工作目录）
GET  /api/workspace/run-targets  工作目录全部 .z 运行主类候选（label 类名/path 全路径/hasMain/entry/mainClass/runnable/className）
GET  /api/source/tree         白名单源码目录 + 文件清单（含文件内容）
GET  /api/workspace/tree      工作目录树：项目根下所有目录与 .z 文件（含内容，排除构建/隐藏目录）
POST /api/workspace/file      {path}                   读取工作目录单个 .z 文件内容（越界会被拒绝）
POST /api/workspace/run       {sessionId, path}        单次运行：加载真实 .z 入口与依赖并运行 main，同步真实堆对象到统一对象库
POST /api/source/create-class {sessionId, scope?, dir, file?}  选中目录或单文件仅按完整类加载（不运行入口/函数）；scope=workspace 时 dir 走工作目录安全路径
POST /api/invoke              {sessionId, source, function, args}  调用顶层函数
POST /api/sql                 {sessionId, sql}           执行 SQL 数据面板
GET  /api/examples            内置示例列表
POST /api/demo                {sessionId, id}            一键运行完整示例
POST /api/live/start          {sessionId, path?, dir?}   启动循环：优先 path（工作目录 .z 主类）；兼容 dir 示例目录；都不带为 TickCounter.step()（2s/次）
POST /api/live/stop           {sessionId}                停止循环运行实例
GET  /api/status?sessionId=   运行态快照（类详情/引用/运行日志/SQL执行日志/循环状态，供前端轮询）
GET  /api/graph?sessionId=    完整堆关系图（类 + 全部对象 + 类型/实例/对象引用边，不截断）
```

### 4.2 命令行入口

```bash
# ── 实时运行 / 源码直跑 ──
java -jar zlang-core/target/z.jar                                  # 零参数运行 Java 语法示例
java -jar zlang-core/target/z.jar examples/v2/main.z               # 运行指定 Java 语法示例
java -jar zlang-core/target/z.jar --all                            # 运行 examples/v2 全部 Java 语法示例
java -jar zlang-core/target/z.jar --dir examples                   # 按目录加载运行 main
java -jar zlang-core/target/z.jar --demo                           # 热重载动态渲染演示
java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z   # Java 风格源码直跑

# ── 编译执行 ──
java -cp zlang-core/target/z.jar z.compiler.Main examples/v2/main.z -o out.zbc
java -cp zlang-core/target/z.jar z.runtime.Main out.zbc
java -cp zlang-core/target/z.jar z.vm.Main out.zbc

# ── 带标准库与宿主能力运行（源码直跑 / 字节码运行）──
java -cp zlang-core/target/z.jar z.engine.Main app.z --lib build/stdlib/lib --fs-root . --args "a b"
java -cp zlang-core/target/z.jar z.vm.Main app.zbc2 --lib build/stdlib/lib --fs-root . --net --args "a b"
java -cp zlang-core/target/z.jar z.engine.ZTestMain stdlib/tests --lib build/stdlib/lib --fs-root /tmp

# ── 标准类库与独立类库（ZBC3，按类编译，无需库源码）──
bash stdlib/build.sh                                                  # stdlib/std/**/*.z -> build/stdlib/lib
java -cp zlang-core/target/z.jar z.compiler.ZbcMain stdlib/std --out-dir build/stdlib/lib
java -cp zlang-core/target/z.jar z.compiler.Main examples/zbc/app/Main.z -o build/zbc-example/app.zbc2 --lib build/stdlib/lib
java -cp zlang-core/target/z.jar z.vm.Main build/zbc-example/app.zbc2 --lib build/stdlib/lib
bash examples/zbc/build.sh                                            # 一键执行上面三步

# ── SQL 实时修改（可持久化对象平面）──
java -cp zlang-core/target/z.jar z.sql.Main --dir .zrun            # 交互控制台
java -cp zlang-core/target/z.jar z.sql.Main --dir .zrun --file examples/sql/demo.sql
java -cp zlang-core/target/z.jar z.sql.Main --dir .zrun "SHOW CLASSES;"
java -jar zlang-core/target/z.jar --sql --dir .zrun "SHOW CLASSES;"   # 统一启动器转发
java -cp zlang-core/target/z.jar z.sql.Main --dir .zrun --file examples/sql/run-demo.sql  # RUN + $$

# ── 源码引擎 + SQL 调试控制台（加载示例后立即调试）──
java -cp zlang-core/target/z.jar z.EngineSqlDebugMain              # 进入 REPL
java -jar zlang-core/target/z.jar --debug                          # 统一启动器转发
java -cp zlang-core/target/z.jar z.EngineSqlDebugMain --sql "SHOW CLASSES; CALL @1.inc();"

# ── zdb 内嵌内存数据库 ──
java -cp zlang-core/target/z.jar z.db.ZdbEngineMain                # 无参数跑演示
java -jar zlang-core/target/z.jar --zdb --file examples/zdb/demo.sql
java -cp zlang-core/target/z.jar z.db.ZdbEngineMain --repl
```

### 4.3 SQL 控制台实操（推荐调试方式）

```bash
java -cp zlang-core/target/z.jar z.EngineSqlDebugMain
```

进入后默认是 3 个示例的类，`Counter` 为 `@1`。可直接粘贴：

```sql
SHOW CLASSES;
DESCRIBE CLASS Counter;
SELECT OID, value, step FROM Counter;
UPDATE Counter SET step = 2 WHERE OID = @1;
CALL @1.inc();
SELECT OID, value, step FROM Counter;
EXIT;
```

`EngineSqlDebugMain` 常用参数：

```bash
--src <path>     # 指定源码文件，可重复
--dir <path>     # SQL 运行目录，默认 .zrun
--sql "..."      # 非交互执行内联 SQL 后退出
--file <path>    # 执行 SQL 文件后退出
--no-run         # 只加载类，不执行源码 main()
--no-seed        # 不自动创建默认值对象
```

### 4.4 在 IntelliJ IDEA 中运行

打开项目根目录即可识别为单模块 Maven 项目，顶部运行下拉框已内置配置：

| 配置 | Main class | 作用 |
|---|---|---|
| `Z5 启动器` | `z.Launcher` | 推荐：无参数加载源码运行示例 |
| `Z7 源码引擎 + SQL 调试` | `z.EngineSqlDebugMain` | 加载示例并进入 SQL 控制台 |
| `Z6 zdb 内嵌数据库` | `z.db.ZdbEngineMain` | 内存 SQL 与事务演示 |
| `Z1/Z2/Z3` | `z.compiler.Main` / `z.runtime.Main` / `z.engine.Main` | 编译 / 字节码运行 / 源码直跑 |
| `Z4 动态渲染热重载` | `z.demo.DynamicRenderDemo` | 按目录加载 + 热重载 |

`z.Launcher` 的 Program arguments 支持：`--all` / `--dir <path>` / `--demo` / `--sql` / `--zdb` / `--debug` / `--help`。

> 若报 `找不到或无法加载主类 IDEA`：删除被填成字面量 `IDEA` 的旧配置，改用上面内置项；`Project SDK` 选 JDK 11+，working directory 为 `$PROJECT_DIR$`。

---

## 五、其他

### 5.1 目录结构

```
zlang/                          Spring Boot 父子多模块
  pom.xml                       父模块：聚合 + Spring Boot 2.7.18 依赖管理
  mvnw / mvnw.cmd               Maven Wrapper
  stdlib/                        标准类库源码与构建工具（不放 examples/）
    build.sh                     一键编译 stdlib/std/**/*.z -> build/stdlib/lib/**/*.zbc（6 遍解决前向引用）
    test.sh                      Z 源码级标准库测试（ztest）
    zlib.json                    类库清单 z.stdlib 3.5.0（minZbcVersion=9 + 原生白名单）
    tests/*.z                    标准库 Z 源码级测试（61 用例）
    std/
      lang/*.z                   8 包装类 + StringBuilder + 23 个标准异常/错误类
      util/*.z                   List/ArrayList、Map/HashMap、Set/HashSet、Objects/Optional/Arrays 等
      text/Strings.z             split/join/format/startsWith/endsWith/repeat 等
      reflect/Annotations.z      运行期注解读取
      io/*.z                     AutoCloseable/InputStream/OutputStream/Reader/Writer 及缓冲/文件实现、File/Path/Files/Stdio
      net/*.z codec/*.z regex/*.z  HTTP/Socket/Uri、Base64/Hex/UrlCodec/Charsets、Pattern/Matcher/Regex
      json/*.z log/*.z           JsonValue/JsonParser/Json（真解析与序列化）、Logger
      time/*.z                   Clock/Time/Duration/Instant/LocalDate/LocalDateTime/DateTimeFormatter
      math/ concurrent/           Math/MathExt、Mutex/AtomicInt/Thread
  zlang-core/                   内核模块（jar：zlang-core/target/z.jar）
    src/main/java/z/
      Launcher.java             统一启动器（java -jar 入口）
      EngineSqlDebugMain.java   源码引擎 + SQL 调试控制台
      host/ZHost.java           框架无关宿主门面（源码 + SQL 双引擎）
      lang/                     语言前端：Token/Lexer/ZType/Ast/Parser/Sema
      compiler/                 编译：Compiler / Bytecode（.zbc）
      runtime/                  解释执行：Interpreter / ObjectHeap(GC) / ZObject
      vm/                       字节码虚拟机
      engine/                   引擎整合：ZEngine / 热重载 / 宿主调用
      db/                       统一数据引擎
        data/sql/               Z SQL 前端：SqlLexer/Parser/Ast/Statements/ZsqlMain
        data/engine/            数据面板编排：SqlEngine/Result/SchemaSource/Repl
        data/store/             ClassDef/Catalog/ObjectStore/WAL/Snapshot/JSON
        api/ common/ engine/    关系表 zdb：SQL/B+Tree/Txn/Lock/JDBC
        ZdbEngine.java          关系表引擎门面
        ZdbDataEngine.java      统一门面（对象数据面板 + 关系表）
      sql/Main.java             兼容入口（转发到 z.db.data.sql.ZsqlMain）
      legacy/                   归档 v1 前端（仅历史单测，不参与执行）
  zlang-web/                    Web 模块（可执行 Spring Boot jar）
    src/main/java/z/web/        ZWebApplication / ZDemoController / ZDemoService
    src/main/resources/static/  index.html / style.css / app.js（HTML/JS 演示台）
  examples/ tests/ demos/       测试与示例资源（surefire 工作目录指向仓库根）
  spec/ docs/                   设计规格、架构、AI 使用说明
```

依赖单向：`lang/compiler/runtime/vm` 是唯一语言内核；`z.db.data` 调用语言层做校验，语言层不依赖数据引擎；`zlang-web` 依赖 `zlang-core`，反向不依赖；`legacy` 不被生产代码依赖。

### 5.2 测试结构

`./mvnw clean verify` 共 **178 个 JUnit 用例**（core 161 + web 17，177 通过、1 跳过）；`z.db.ZdbPortedSuiteTest` 另驱动 zdb 原仓库 43 个自包含用例；`bash stdlib/test.sh` 运行 45 个 Z 源码级用例，`bash tests/run-tests.sh` 运行 7 个 golden 用例：

- `z.engine`（9）：示例源码直跑与 golden 一致、目录加载 + 热重载、共享堆 GC。
- `z.test`（21 个测试类）：golden 编译运行 + 双模式逐字节一致性；覆盖 IO 流与文件安全边界、网络与编解码/正则/JSON、增强 for 与 `instanceof`、枚举/注解/集合/装箱/并发/异常体系/ZBC3 类库、受限反射/资源加载/`.zpak` 分发包与本地仓库、jar 内嵌标准库。
- 顶层 `z.*`（25）：Z2 语言、SQL CRUD/CALL/事务/WAL/恢复、v1 兼容、GC、调试入口、RUN 与关键字标识符。
- `z.host`（4）：SQL 类对源码可见、批量 RUN、运行态快照、类详情/引用/DDL、目录加载与内置示例 Java 语法回归。
- `z.db`（6）：统一数据引擎 `ZdbDataEngine`、内存引擎、演示脚本、启动类、JDBC，以及移植套件。
- `z.web`（13）：循环运行实例启停与运行期间 SQL 改类、多类实时对象示例单次/循环运行并同步堆对象、工作目录源码运行主类候选与类名显示、SQL 命令手册 24 条完整示例逐条实跑、源码/工作目录浏览与越界拒绝。
- `z.legacy`（4）：归档 v1 前端历史单测。

### 5.3 示例清单

| 文件 | 覆盖 | 状态 |
|---|---|---|
| `examples/v2/main.z` | Java 语法 + 八类型 + 控制流 + 递归 + 对象 | 默认源码运行示例 |
| `examples/v2/class_field.z` | 字段、构造器、多参数方法、方法链 | 默认源码运行示例 |
| `examples/v2/gc_stress.z` | 大量分配与 GC | 默认源码运行示例 |
| `examples/v2/directory-demo/*.z` | 多文件目录加载、跨文件引用、目录树运行态 | Web「运行态」目录加载示例 |
| `stdlib/std/**` | 标准类库 212 类：`std.lang`/`std.util`/`std.util.function`/`std.text`/`std.reflect`/`std.test`、`std.io`（流继承体系 + 文件 + 序列化 + 资源）、`std.net`/`std.codec`/`std.regex`、`std.json`/`std.log`、`std.time`、`std.math`/`std.concurrent` | `bash stdlib/build.sh` 编译为 `.zbc`，`bash stdlib/test.sh` 运行 61 个 Z 测试 |
| `examples/zbc/app/Main.z` | `package`/`import`、静态调用、无源码挂载 `stdlib` 编译产物 | 独立类库示例（`examples/zbc/build.sh`） |
| `demos/string-demo/main.z` | String 驻留、拼接、内置方法、`count(String)` 编程控制 | 标准库 String 演示 |
| `examples/sql/*.sql` | 实时改类改对象 / RUN 执行 | 默认数据面板示例 |
| `examples/zdb/demo.sql` | 内存关系表 SQL 与事务 | 默认 zdb 示例 |
| `examples/hello.z` / `arith.z` / `logic.z` / `loop.z` / `factorial.z` / `class_field.z` / `gc_stress.z` | v1 `fn/var` 语法 golden 回归 | 兼容保留，后续废弃，不作为演示入口 |

### 5.4 文档

- `spec/Z-Language.md` — v1 语言规格；`spec/zbc-format.md` — 字节码格式（第 5 节为 ZBC3 按类格式）
- `spec/Z2-Java-SQL-Design.md` — Z2 完整设计（Java 语法、八类型、SQL 实时修改）
- `spec/String-standard-library-design.md` — String 标准库类设计（ZObject + 驻留 + LDC_STRING）
- `docs/ARCHITECTURE.md` — 目标架构与扩展点；`docs/AI-USAGE.md` — AI 维护与使用说明
- `AGENTS.md` — AI 改动硬规则；`DESIGN.md` — 单模块架构与迭代路线

### 5.5 当前状态与边界

- 单一内核：v1 与类 Java 语法共享 AST / 类型检查 / 执行；对外示例、Web 演示与 AI 生成代码统一使用类 Java 语法，v1 语法只保留兼容回归，后续废弃。入口 `z.Launcher`、`z.SourceMain`、`z.compiler.Main`、`z.runtime.Main`、`z.vm.Main`、`z.engine.Main`、`z.sql.Main` 全部可用。
- 双执行模式经 golden、双模式一致性、v1 兼容三重验证；SQL 平面支持 CRUD、`CALL`、`RUN`、事务、WAL、快照恢复、字段宽化。
- 从 omni-dev 回迁 `RUN CLASS/RUN SOURCE`、`$$` 块、关键字标识符、`CREATE OR REPLACE` 与 `ADD METHOD` 修复。
- **zdb 与数据面板已合并**：SQL 执行能力整体迁入 `z.db.data.*`，`ZdbDataEngine` 一个实例同时承载对象数据面板（可持久化/CALL/RUN）与关系表（B+Tree/UndoLog）；旧 `z.sql/z.console/z.store` 包已移除，`z.sql.Main` 保留为薄适配入口。
- **Spring Boot 父子多模块**：根聚合 + `zlang-core` + `zlang-web`；Web 模块提供 HTML/JS 演示台与 REST API，前端真执行 Z 源码与 SQL。
- 仍需后续：源码引擎与数据面板共享同一 oid 存储底座（当前 `ZHost` 通过「SQL 类渲染成源码前缀」互通，源码对象与 `.zbc` 库对象已共享 `ObjectTable`，但 SQL 类与源码类仍未合并为同一 Catalog）；SQL 的事务与 zdb UndoLog 尚未合并为一套；动态代理与 FFI 尚未实现。
- **已实现边界**：`package/import`、全限定名、`T[]` 数组、`extern` 白名单、类继承 `extends`、`abstract` 类与方法、`static` 字段与 `static {}`、`final`、`synchronized`、`std.concurrent` 多线程、接口、泛型（类型擦除，支持类/方法级类型参数、上界与调用点推断）、`enum` 与 `switch`、`@interface` 与运行期注解读取、8 个包装类与自动装箱拆箱、`ArrayList/HashMap/HashSet` 与 `List/Map/Set` 接口、`Collections/LinkedList/ArrayDeque/LinkedHashMap/TreeMap/TreeSet` 与 `Iterable/Iterator/Comparator/Queue/Deque`、`StringBuilder` 可变缓冲、`Objects/Optional/Arrays.sort`、Z 源码实现的 41 个标准异常/错误类与 `System` 门面、按类 ZBC3 v9 编译与无源码符号表加载、`zlib.json` manifest/依赖解析/API 文档导出/Z 源码测试 runner/Web 白名单类库挂载；构造器重载与 `this(...)` 委托、`try (AutoCloseable r = ...)`、增强 `for (T x : array | iterable)`、`instanceof`；接口 `default`/`static` 方法、嵌套类与匿名类、静态导入、varargs、multi-catch、受检异常强制检查、`assert`、元注解、泛型通配符与 diamond；Lambda（捕获/块体/方法引用）与 Java 8 全部 43 个函数式接口、`Stream`、`Iterable/Iterator/Comparator`、IO 流与文件系统（受根目录授权）、HTTP/Socket/下载、Base64/Hex/URL/正则、JSON 真解析器与 `ObjectJson` 对象序列化、二进制 `ObjectSerializer`、`java.time` 日期时间类库（`LocalDate`/`LocalTime`/`LocalDateTime`/`Period`/`Duration`/`ZoneOffset`/`OffsetTime`/`OffsetDateTime`/`Year`/`YearMonth`/`MonthDay`/`Month`/`DayOfWeek`/`ChronoUnit` 等）、泛型方法与有界泛型、并发包与 ZIP/随机访问文件/时区、受限反射（`reflect.classNames/methodNames/fieldNames/newInstance/invoke/invokeStatic` + `std.reflect.{Class,Method,Field}`）、授权根目录只读资源加载（`std.io.Resources`）、断言库（`std.test.Assert`）、`.zpak` 分发包（`ZbcPackMain pack/unpack/inspect`）与本地版本仓库（`ZbcRepo install/resolve`）。标准类库源码与构建工具在 `stdlib/`（212 个类，`z.stdlib 3.5.0`），构建时自动内嵌进 `z.jar`（`/z/stdlib/stdlib.zbc` + `zlib.json`），`--stdlib` 或 `ZEngine.withStandardLibrary` 即可免外部类库运行，`String` 仍由内核内置；SQL 不支持 `JOIN`、子查询、`ORDER BY`、`LIMIT`、聚合。
- **尚未实现**：动态代理与 FFI（原生库直调）、运行期模块化热插拔与完整 Java 反射 API。
- `z.db` 是独立纯内存关系表引擎，尚未替换 Z2 的 `ObjectStore`；两套 SQL AST 也未合并。
