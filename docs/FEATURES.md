# 语言与 SQL 特性全览

> 从 [README](../README.md) 下沉的详细能力说明：**首个把「程序即 SQL 数据」与「严格语义事务」统一到语言内核**、程序自迭代与 Agent 自我进化、单一内核、类 Java 语法、SQL 实时修改、标准库与并发安全边界。
>
> **立意**：程序与数据本来同源，那么程序能不能像 SQL 数据一样被安全地修改？反射、`eval`、热替换回答了「能改」，却因缺少严格语义事务、代码与对象状态分离、无静态校验与版本控制而让人不敢改。Z 把「程序即 SQL 数据」与 SQL 的事务/版本控制模型做进语言内核，让改代码像改数据一样可校验、可提交、可回滚。完整论证见 [README 的「为什么发明 Z 语言？」](../README.md#为什么发明-z-语言)。

### 一、核心特点（先看这里）

#### 特点 1：程序即 SQL 数据 + 严格语义事务 —— 自迭代与 Agent 自我进化的底座

Z 是第一门把「程序」当作 SQL 数据来管理的语言：**类定义、字段、方法体 Z 源码与对象堆统一存放于 `Catalog + ObjectStore`**，可 `SELECT` / `DESCRIBE CLASS` / `ALTER CLASS ... ADD METHOD $$Z 源码$$`；并用 `BEGIN/COMMIT/ROLLBACK` 为代码与数据提供严格语义事务回滚，配合类 `version` 与 WAL 命令日志实现版本控制。因此程序（或驱动它的 Agent）可以用 SQL 在运行中观测自己、改写自己、立刻运行验证，达标提交、失败一键回退，全程不重启、不重新编译。

```text
观测 DESCRIBE CLASS / RUN CLASS ──▶ 生成补丁 ALTER CLASS ... ADD/DROP METHOD $$Z 源码$$
        ▲                                          │
        │                                          ▼
   下一轮自我进化 ◀── COMMIT（验证达标） / ROLLBACK（失败，代码与数据一起回退）
```

**为什么其他语言也有自迭代，Z 能行**：Java/.NET 热替换需 ClassLoader 技巧且代码与堆分离，DDL 与数据不在同一事务；Python/Lisp 的 `eval` 缺少静态校验与事务；数据库存储过程虽有 SQL 管理，但 DDL 通常自动提交，代码与数据难以同事务回退；C/Rust 需重编译重启。Z 是第一门把下面四条同时做进语言内核的语言——
1. **程序当作 SQL 数据**：`SHOW CLASSES` / `DESCRIBE CLASS` / `SHOW COMMANDS` 可查询类结构、方法体与命令历史；
2. **严格语义事务**：`BEGIN` 复制 `Catalog + ObjectStore`，`commit()` 先全量校验再写 WAL 与快照，`ROLLBACK` 代码与数据整体回退、失败命令不写 WAL；
3. **版本控制降低容错成本**：每次 DDL 递增类 `version`，WAL 记录 `seq / schemaVersion / normalized` 可追溯重放，失败不留半截代码；
4. **单一内核校验**：每次 DDL 渲染成 Z 源码走同一 `Parser + Sema`，不存在两套规则漂移。

完整可运行示例与 Agent 闭环模板见 **[examples/self-evolution/README.md](../examples/self-evolution/README.md)**（含 `self-iterate.sql` 三代自迭代与 `AgentSelfEvolve.java`）。

源码本身也支持改完即跑：加载 → 类型检查 → 直接解释执行，或编译为 `.zbc`；运行目录可热重载，对象堆、GC、函数表在同一引擎里延续。

```bash
java -jar zlang-core/target/z.jar                         # 零参数：加载示例立即运行
java -jar zlang-core/target/z.jar --demo                  # 动态渲染热重载演示
java -jar zlang-core/target/z.jar --sql --dir .zrun-evolve --file examples/self-evolution/self-iterate.sql
```

#### 特点 2：像 SQL 一样修改语言本身（自迭代的底座）

类不是编译期写死的结构，而是**可持久化的数据**：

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

#### 特点 3：SQL 建的类，源码里直接 `new`

`z.host.ZHost` 把 SQL Catalog 里的类渲染成 Z 源码，拼在你的程序前面。于是 SQL 定义的类型对源码完全可见：

```java
ZHost host = new ZHost(Paths.get(".zrun"));
host.sql("CREATE CLASS Acc (total int DEFAULT 0);");
host.execute("public static void main() { Acc a = new Acc(2); print(a.total); }");
```

#### 特点 4：批量执行与源码直跑（`RUN`）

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

#### 特点 5：单一内核，双语法，八类型

- **一种内核，两种语法**：类 Java 语法是当前示例与生成代码的默认语法；早期 `fn/var/->` v1 语法仅保留兼容和历史回归，后续废弃。两者解析到同一套 AST，共享类型检查器与解释器。
- **八种基础类型**：`byte short int long float double char boolean`，含 checked 类型转换。
- **双执行模式**：同一程序可在 AST 解释器与字节码 VM 上跑出逐字节一致的结果（有测试保证不漂移）。
- **对象堆 + GC**：标记-清除、可插拔根集、free list 复用。
- **持久化恢复**：`.zrun` 目录存类定义、对象数据、WAL、快照，重启后自动恢复。

#### 特点 6：独立类库（按类编译 `.zbc`，调用方无需源码）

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

#### 特点 6A：标准类库（`stdlib/`，Z 语言实现）

| 包 | 主要内容 |
|---|---|
| `std.lang` | 8 个包装类（`Boolean/Byte/Character/Short/Integer/Long/Float/Double`，含 `parseInt/parseLong/compare` 等 Java 风格别名）、`StringBuilder`（`char[]` 可变缓冲）、`System`（`out/err` 标准流、时间、属性、`arraycopy`、受控 `exit`）与 41 个异常/错误类（`Throwable/Exception/RuntimeException/Error/...` 及其子类） |
| `std.util` | `function.*`（Java 8 全部 43 个函数式接口）、`Stream`、`List/ArrayList`、`Map/HashMap`、`Set/HashSet`、`Objects`、`Optional`、`Arrays.sort`、`ArrayUtil`、`Counter`、`IntList`、`Pair`、`StringList`；`Iterator/Iterable/Comparator/Queue/Deque`、`ArrayListIterator/HashSetIterator/ArrayIterator`、`Collections`（sort/reverse/shuffle/fill/max/min）、`LinkedList`、`ArrayDeque`、`LinkedHashMap`、`TreeMap`、`TreeSet` |
| `std.text` | `Strings`（`split/join/format/startsWith/endsWith/repeat/...`）与内置 `String` 扩展 |
| `std.reflect` | `Annotations`（运行期读取类/方法/字段注解与 `@interface` 默认值）、`Class/Method/Field`（受限反射：只操作已加载 Z 类与 Z 对象，禁止触达宿主 Java 类） |
| `std.io` | `AutoCloseable`、`InputStream/OutputStream`、`Reader/Writer` 基础接口；`ByteArray*`、`FileInputStream/FileOutputStream`、`FileReader/FileWriter`、`BufferedReader/BufferedWriter`、`PrintStream`、`StdoutStream/StderrStream` 继承实现；`File/Path/Files/Stdio/Console`；`ObjectSerializer` 长度前缀二进制对象序列化；`RandomAccessFile` 随机访问；`Resources` 授权根目录只读资源查询与读取 |
| `std.net` / `std.codec` / `std.regex` | `HttpClient`（GET/POST/HEAD/文件下载，支持 HTTPS）、`Socket`、`Uri`；`Base64/Hex/UrlCodec/Charsets/Zip`；`Pattern/Matcher/Regex` |
| `std.json` / `std.log` | `JsonValue` 值树 + `JsonParser` 递归下降解析/序列化；`ObjectJson` 任意 Z 对象 ↔ JSON 无损编解码；`Logger` 级别日志 |
| `std.time` | `Clock/Time`、`Duration`、`Instant`、`LocalDate`、`LocalTime`、`LocalDateTime`、`Period`、`ZoneOffset`、`OffsetTime`、`OffsetDateTime`、`Year`、`YearMonth`、`MonthDay`、`Month`、`DayOfWeek`、`ChronoUnit`、`DateTimeFormatter`、`ZoneId`/`ZonedDateTime`、`DateTimeException` |
| `std.math` / `std.concurrent` / `std.test` | `Math/MathExt`；`Mutex/AtomicInt/AtomicLong/Thread/ReentrantLock/Semaphore/CountDownLatch/ConcurrentHashMap/ThreadLocal/Callable/Future/ExecutorService`；`Assert`（`assertTrue/assertEquals/assertThrows` 等断言库） |

#### 特点 6B：统一交互 shell（Z 脚本 + SQL）

`java -jar zlang-core/target/z.jar --shell --dir .zrun` 进入单一交互会话，同一终端混输 Z 语句与 SQL 命令，共享同一 `ObjectStore`：

```text
> CREATE CLASS Counter (value int DEFAULT 0);
> ALTER CLASS Counter ADD METHOD inc AS "public int inc() { this.value = this.value + 1; return this.value; }";
> int x = 10;
> x
10
> Counter c = new Counter(x);
> x = x + 5;
> x;
15
> @1.inc();
11
> SELECT OID, value FROM Counter;
```

- **自动分流**：`ShellRouter` 按首标识符把 16 种 SQL 命令交给 `SqlEngine.sql()`，其余按 Z 脚本执行；`EXIT` 结束会话。
- **真增量 REPL**：`Sema.Session` 全局符号表与 `Interpreter.globalEnv` 跨输入保留，变量、函数、类直接交互编程；每条输入只执行当前片段、不重放历史，因此 `new` 与方法调用不会重复产生对象。裸变量 `x`、`x;`、`c.value;`、`x + 1;` 与 `@1.inc();` 直接回显；失败片段回滚，不污染会话。
- **共享对象与类热同步**：SQL Catalog 类在 Z 侧直接可用，`ALTER CLASS` 后自动同步类定义且不丢失变量；Z 创建的对象可由 SQL `SELECT` 查询，SQL 已插入的对象可在 Z 中用 `@<OID>` 直接读写字段或调用方法。
- **批处理与 Web**：`--file session.zsh` 与 `--sql "..."` 复用同一逐行分流逻辑，REPL 启动时加载内嵌标准类库（212 个类）；Web 端 `POST /api/shell` 按 `sessionId` 隔离并复用同一持久会话，顶层「Z + SQL 交互终端」页、运行态「Z + SQL 交互终端」页和「命令手册」页左侧终端均提供逐条 REPL 与 12 组一键示例，可按「Z 语言 / 数据与热更新」筛选，变量与对象跨面板互通。详见 [CLI 参考](CLI-REFERENCE.md#45-统一交互-shell-的输入分流规则)与 [Web 演示](WEB-DEMO.md)。

#### 特点 7：多线程与并发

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


### 三、功能操作

#### 3.1 语言能写什么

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

#### 3.2 SQL 能做什么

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

失败命令不写 WAL，只读命令不写 WAL，重启从 `.zrun` 恢复。**事务同时覆盖类定义与方法体源码**：`BEGIN` 复制 `Catalog + ObjectStore`，`COMMIT` 全量校验后先写 WAL 再安装并落快照，`ROLLBACK` 让代码与对象一起回退——这正是 Agent 自迭代可以反复试错而不损坏运行态的原因（见 [程序自迭代 / Agent 自我进化示例](../examples/self-evolution/README.md)）。

#### 3.3 宿主 API（统一数据引擎）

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
