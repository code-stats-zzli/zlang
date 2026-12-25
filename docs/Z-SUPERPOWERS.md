# Z 语言：静态类型语言内核与九项特殊能力逐章演示

> **为什么要有 Z 语言**：程序本身也是数据，那它能不能像 SQL 数据一样被安全地修改？动态语言与热替换只回答了「能改」，却因缺少严格语义事务、代码与堆分离、无静态校验与版本控制而风险过高。Z 的出发点是让 SQL 的事务与版本模型直接管到程序本身——详见 [README 的「为什么发明 Z 语言？」](../README.md#为什么发明-z-语言)。
>
> **Z 是第一门把「程序」当作 SQL 数据来管理、并用严格语义事务保护它的语言内核**：类定义、方法体源码与对象实例统一进 SQL 数据平面，可查询、可改写、可版本化；`BEGIN/COMMIT/ROLLBACK` 覆盖代码与数据，类 `version` 与 WAL 命令日志让每次变更可追溯、可回退。其他语言也有热替换或 `eval`，但缺少「程序即 SQL 数据 + 代码与数据同事务 + 版本控制」这三条同时成立，这也是 Z 能以低容错成本支撑程序自迭代与 Agent 自我进化的根本原因。
>
> Z 同时是一门用 Java 实现的静态类型语言：类 Java 语法、八种基础类型、单一内核支撑编译执行 / 源码直跑 / SQL 热更新。本页把 Z 的语言能力逐项展开，每项单独成章，给出**能干什么、可直接运行的程序示例、真实输出效果**，以及它与语言内核的关系。
>
> 环境：JDK 8+；在仓库根目录执行；`zlang-core/target/z.jar` 是零第三方依赖的可执行语言运行时（已内嵌 212 个 Z 标准类）。命令行完整清单见 [CLI 参考](CLI-REFERENCE.md)。

## 能力总览

| # | 特殊能力 | 一句话 | 运行入口 |
|---|---|---|---|
| 1 | **程序自迭代 / Agent 自我进化** | 程序观测自己、改写自己、验证自己，达标提交、失败回滚 | `--sql --file examples/self-evolution/self-iterate.sql` |
| 2 | **SQL 实时修改** | 运行中建类、加方法、改字段类型，改完立刻生效，无需重启 | `--sql --dir .zrun "..."` |
| 3 | **代码级事务** | `BEGIN/COMMIT/ROLLBACK` 同时覆盖类定义、方法体源码与对象堆 | `BEGIN; ...; ROLLBACK;` |
| 4 | **切入式 / 嵌入式** | Java 宿主一行接入，SQL 建的类和源码 `new` 的对象共享同一堆 | `ZHost` / `ZdbDataEngine` |
| 5 | **脚本与源码直跑** | 不编译直接跑 `.z`，运行目录可热重载 | `z.SourceMain` / `--demo` |
| 6 | **统一交互** | Z + SQL 一体 cmd 终端，结果与输入混排，补全与全局环境实时联动 | Web 演示台 / `--shell` |
| 7 | **单一内核、三路径一致** | 编译执行、源码直跑、SQL 热更新共享 AST、类型系统与对象堆 | `z.compiler.Main` + `z.vm.Main` |
| 8 | **现代语法 + 内嵌标准库** | 类 Java 语法与 212 个 Z 源码标准类，单个 `z.jar` 开箱即用 | `--stdlib` |
| 9 | **安全边界** | 文件与网络默认拒绝，宿主按目录/开关显式授权 | `ZEngine.withCapabilities` |

---

## 1. 程序自迭代：能修改程序的程序（核心能力）

### 能干什么

程序不再是编译期写死的二进制，而是**运行中的可查询、可改写数据**。程序可以：
1. 调用 `DESCRIBE CLASS` / `SHOW CLASSES` 读取自己的结构，用 `RUN CLASS` 观测自己的真实行为；
2. 在事务里生成一段新的 Z 方法体源码，替换自己的行为；
3. 立刻运行新代码验证，达标 `COMMIT`，不达标 `ROLLBACK`；
4. 重复 1–3，形成**自我进化循环**——不重启进程、不重新编译、不改磁盘源码文件。

进一步，把「生成补丁」这一步交给 LLM / 规则引擎，就是 **Agent 自主迭代**：Agent 拿到观测反馈和当前类结构，产出下一段 Z 源码，事务负责安全和回滚。Z 提供的是安全、可验证、可持久化的进化执行环境。

### 程序示例

[`examples/self-evolution/self-iterate.sql`](../examples/self-evolution/self-iterate.sql)（三代进化，含一次失败回滚）：

```sql
CREATE OR REPLACE CLASS Evolver (score int DEFAULT 0, generation int DEFAULT 0);
INSERT INTO Evolver (score, generation) VALUES (10, 0) RETURN OID;
ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) {
  return x + 1;
}$$;
RUN CLASS Evolver CALL policy(10);          -- 第 0 代：11，未达目标 20

BEGIN;                                     -- 第 1 代：事务内改写自己
ALTER CLASS Evolver DROP METHOD policy;
ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) {
  return x + x;
}$$;
RUN CLASS Evolver CALL policy(10);          -- 20，达标
UPDATE Evolver SET generation = 1 WHERE OID = @1;
COMMIT;

BEGIN;                                     -- 第 2 代：错误进化
ALTER CLASS Evolver DROP METHOD policy;
ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) {
  return x - 1;
}$$;
RUN CLASS Evolver CALL policy(10);          -- 9，不达标
ROLLBACK;                                  -- 代码与对象状态整体回退
```

Agent 闭环模板见 [`AgentSelfEvolve.java`](../examples/self-evolution/AgentSelfEvolve.java)：

```bash
javac -cp zlang-core/target/z.jar examples/self-evolution/AgentSelfEvolve.java
java -cp "zlang-core/target/z.jar;." AgentSelfEvolve .zrun-agent
```

### 演示效果（真实输出）

```text
CREATED Evolver version=1
ALTERED Evolver version=2
@1 | OK | 11                  <- 第 0 代观测
ALTERED Evolver version=3
ALTERED Evolver version=4
@1 | OK | 20                  <- 第 1 代改写后达标
COMMIT
ALTERED Evolver version=5
ALTERED Evolver version=6
@1 | OK | 9                   <- 第 2 代错误候选
ROLLBACK
Evolver | 4 | [score:int(...), generation:int(...)] | [policy(int)int] | 1   <- 版本回到 4
...
@1 | OK | 30                  <- 重试后达标
COMMIT
```

Agent 闭环运行 3 代后重启恢复：

```text
[第 0 代] 观测 policy(10)=11，目标=20
  -> 候选 public int policy(int x) { return x - 1; } 得到 9，验证失败 ROLLBACK
  -> Agent 观测到当前类: class | version | fields | methods | objects Evolver | 2 | ...
  -> 候选 public int policy(int x) { return x + 10; } 得到 20，验证通过 COMMIT
[第 1 代] 观测 policy(10)=20，目标=30  ... 验证通过 COMMIT
[第 2 代] 观测 policy(10)=30，目标=40  ... 验证通过 COMMIT
[重启恢复] policy(10)=40
```

### 为什么特别

其他语言也有自迭代（Java 热替换、Python `eval`、Lisp 宏），但**代码**和**数据**分属两个世界：改代码要写文件、重编译或热替换，对象堆不受事务保护，出错难以整体回滚。Z 把「程序当作数据 + 代码与数据同事务 + 单一内核静态校验」三件事同时做成了，Agent 因此可以放心地反复试错式进化。完整对比与开发四步见 [examples/self-evolution/README.md](../examples/self-evolution/README.md)。

---

## 2. SQL 实时修改：把类、方法体、对象当数据改

### 能干什么

不用重新编译、不用重启，运行中像操作数据库一样：
- `CREATE CLASS` 建类、`CREATE OR REPLACE CLASS ... FROM SOURCE` 从 Z 源码整类覆盖；
- `ALTER CLASS ADD/DROP METHOD` 增删方法（方法体就是一段 Z 源码，`$$...$$` 原样代码块免转义）；
- `ALTER CLASS ADD/DROP/MODIFY FIELD` 增删字段或改字段类型，**已有对象自动补默认值或迁移值**；
- `INSERT/SELECT/UPDATE/DELETE/CALL/RUN` 操作对象与执行逻辑。

### 程序示例

```sql
CREATE OR REPLACE CLASS Counter (value int DEFAULT 0, step int DEFAULT 2);
INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID;
ALTER CLASS Counter ADD METHOD doubleValue AS
  $$public int doubleValue() { return this.value * 2; }$$;
CALL @1.doubleValue();
ALTER CLASS Counter MODIFY FIELD step FROM int TO long;
ALTER CLASS Counter ADD FIELD tag char DEFAULT 'A';
SELECT OID, value, step, tag FROM Counter;
DESCRIBE CLASS Counter;
```

```bash
java -jar zlang-core/target/z.jar --sql --dir .zrun --file my.sql
```

### 演示效果（真实输出）

```text
CREATED Counter version=1
@1
ALTERED Counter version=2
CALL doubleValue -> 20
result | OID
20 | @1
ALTERED Counter version=3
ALTERED Counter version=4
OID | value | step | tag
@1 | 10 | 2 | A
class | version | fields | methods | objects
Counter | 4 | [value:int(slot=0,default=0), step:long(slot=1,default=2), tag:char(slot=2,default=A)] | [doubleValue()int] | 1
```

注意 `step` 已从 `int` 迁移为 `long`，老对象 `@1` 自动补上 `tag='A'`，新加的方法 `doubleValue()` 立即能被调用。

### 为什么特别

每一次 DDL 都把类定义**重新渲染成 Z 源码，再走同一套 `Parser + Sema` 类型检查**。所以"改类"和"写源码"用的是同一个类型系统，不会出现两套规则漂移；字段类型改错、方法体引用了不存在的字段，都会在生效前被拦下。

---

## 3. 代码级事务：改代码也能 COMMIT / ROLLBACK

### 能干什么

`BEGIN` 会复制**类目录（含方法体源码）+ 对象堆**；事务里的建类、改方法、改字段、改数据与 `RUN` 验证都在副本上进行：
- `ROLLBACK` 让代码定义与对象状态一起回到事务前；
- `COMMIT` 先做全量类型校验，再先写 WAL、后安装新状态并落全量快照；
- `SHOW COMMANDS` 与类 `version` 让每一次代码进化可追溯，重启后自动恢复。

### 程序示例

```sql
CREATE OR REPLACE CLASS TxDemo (v int DEFAULT 1);
INSERT INTO TxDemo (v) VALUES (42);
BEGIN;
ALTER CLASS TxDemo ADD METHOD guess AS $$public int guess() { return 0; }$$;
RUN CLASS TxDemo CALL guess();
ROLLBACK;
BEGIN;
ALTER CLASS TxDemo ADD METHOD guess AS $$public int guess() { return this.v * 2; }$$;
RUN CLASS TxDemo CALL guess();
COMMIT;
DESCRIBE CLASS TxDemo;
SHOW STATUS;
```

### 演示效果（真实输出）

```text
CREATED TxDemo version=1
INSERTED 1
BEGIN
ALTERED TxDemo version=2
@1 | OK | 0          <- 事务内新代码立刻可执行
ROLLBACK
BEGIN
ALTERED TxDemo version=2   <- 回滚后版本回到 1，重试仍是 2
@1 | OK | 84
COMMIT
class | version | fields | methods | objects
TxDemo | 2 | [v:int(slot=0,default=1)] | [guess()int] | 1
dir | classes | objects | logSeq | transaction
... | 1 | 1 | 3 | NONE     <- 回滚事务的命令没有写进 WAL
```

### 为什么特别

常规数据库事务保护的是数据，代码变更在事务外；常规热更新能改代码，却没有事务。Z 让**一次代码变更和一次数据变更处于同一个原子边界**，这正是第 1 章 Agent 自迭代能够安全试错的根本原因。

---

## 4. 切入式 / 嵌入式：Java 宿主一行接入，SQL 与源码共享堆

### 能干什么

Z 是零第三方依赖的 `z.jar`（737 KB，内嵌 212 个标准类），可以嵌入任何 Java 8+ 程序：
- `ZEngine` / `ZEngine.withStandardLibrary()`：把 Z 当脚本引擎嵌进业务系统；
- `ZHost`：同时编排源码引擎和 SQL 数据面板；
- `ZdbDataEngine`：`dataSql()` 跑对象数据面板，`tableSql()` 跑内存关系表；
- **SQL 建的类和源码类互通**：SQL Catalog 里的类被渲染成 Z 源码供程序 `new`；源码里 `new` 出的对象按真实 OID 进入 `ObjectStore`，立刻可被 SQL `SELECT` 查到。

### 程序示例

```java
import z.host.ZHost;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

public class EmbedHost {
    public static void main(String[] args) throws Exception {
        ZHost host = new ZHost(Paths.get(".zrun"));
        host.sql("CREATE OR REPLACE CLASS Acc (total int DEFAULT 0); "
                + "INSERT INTO Acc (total) VALUES (5); "
                + "ALTER CLASS Acc ADD METHOD bump AS $$public int bump(int x) { "
                + "this.total = this.total + x; return this.total; }$$;");
        Map<String, Object> out = host.execute(
                "public static void main() { Acc a = new Acc(2); print(a.bump(4)); }");
        System.out.println("源码执行输出: " + out.get("output"));
        List<Map<String, Object>> rows = host.sql("SELECT OID, total FROM Acc;");
        for (Map<String, Object> row : rows) System.out.println("SQL 结果: " + row.get("rows"));
    }
}
```

```bash
javac -cp zlang-core/target/z.jar EmbedHost.java
java -cp "zlang-core/target/z.jar;." EmbedHost
```

### 演示效果（真实输出）

```text
源码执行输出: [6]
SQL 结果: [{OID=@1, total=5}, {OID=@2, total=6}]
```

`@1` 是 SQL 插入的对象，`@2` 是 Z 源码 `new Acc(2)` 创建的对象——两者在同一张对象表里，`a.bump(4)` 改完后 SQL 立即读到 6。

### 为什么特别

通常"脚本引擎"与"数据库"是两套状态，对象要序列化/反序列化才能互通。Z 里它们是**同一张堆**，不需要 ORM、不需要跨进程、不需要对象拷贝；Web 演示台正是通过 HTTP 边界调用 `ZHost` 门面搭起来的（见 [docs/WEB-DEMO.md](WEB-DEMO.md)）。

---

## 5. 脚本与源码直跑：不编译，改完即跑 + 热重载

### 能干什么

- `z.SourceMain`：直接加载 `.z` 文件，解析 → 类型检查 → 解释执行，无需先产出 `.zbc`；
- `java -jar z.jar` 零参数跑内置示例，`--all` 跑全部 Java 语法示例，`--dir` 按目录加载；
- `--demo`：运行目录热重载演示，改源码重新加载时对象堆、GC、函数表在同一引擎里延续；
- `ZEngine.loadSource()` 可多次调用，`reloadCount()` 记录热重载次数，加载失败时旧版本保持不变。

### 程序示例

```bash
java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z
java -jar zlang-core/target/z.jar --demo
```

### 演示效果（真实输出）

```text
$ java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z
3
6
3.5
A
true
12
14
120
0
1
2
```

### 为什么特别

脚本的灵活性与静态类型语言的安全性兼得：源码直跑同样过完整的 `Sema` 类型检查，且和编译后的 ZBC3 字节码走同一套语义，不会出现"解释跑得通、编译跑不通"的分裂。

---

## 6. 统一交互：Z + SQL 一体 cmd 终端与智能补全

### 能干什么

Web 演示台（`java -jar zlang-web/target/zlang-web-0.9.0-beta.jar`）把源码、SQL、运行态放在一个界面：
- **Z + SQL 交互终端 · 命令交互**：像 cmd 一样输入、回车、结果同窗口混排；查询表格由 zedit 的 `sw-table` 渲染；右侧「全局环境」实时显示 REPL 变量与运行态类；
- **运行态 · 代码**：默认置顶页签，左侧 `sw-tree` 工作目录源码树，右侧无边框 zedit 编辑区，输入 `std.time.` 弹出内嵌标准类库与上下文类型补全；
- **命令交互 / 批量执行双 Tab**：短命令逐条跑，长脚本按顶层分号与 `$$...$$` 块批量跑；
- CLI 侧 `--shell` 提供持久化 Z + SQL 混输 REPL：变量与函数跨输入保留、历史不重放、裸表达式回显、`@OID` 直接引用 SQL 对象。

### 程序示例

```bash
java -jar zlang-web/target/zlang-web-0.9.0-beta.jar     # 打开 http://localhost:8080
printf 'int x = 2;\nx + 3;\nSHOW CLASSES;\n' | java -jar zlang-core/target/z.jar --shell --dir .zrun
```

### 演示效果

CLI shell 输出：

```text
[OK] int x = 2;
5          <- 裸表达式直接回显
OK
```

Web 演示台真实截图：

![命令交互与全局环境](../demos/screenshots/01-repl-command-window.png)

![运行态代码页与源码树](../demos/screenshots/02-runtime-code-tree.png)

![标准类库智能补全](../demos/screenshots/03-code-completions.png)

截图说明见 [demos/screenshots/README.md](../demos/screenshots/README.md)。

### 为什么特别

普通 REPL 把"代码"和"数据查询"分开，变量编辑器与运行态脱节。Z 的终端里 `int x = 2;` 与 `CREATE CLASS ...` / `SELECT ...` 混输共享同一 `ObjectStore`，补全服务同时理解标准类库、包前缀、变量声明类型、运行态类与字段，Agent 或开发者都能在一个窗口里完成"观测 → 改代码 → 看结果"。

---

## 7. 单一内核、三路径一致：编译执行 / 源码直跑 / SQL 热更新

### 能干什么

三条执行路径共用一套 AST、`Sema` 类型系统、对象堆与 GC：

```text
.z 源码 ──▶ Parser ──▶ Sema ──▶ Interpreter（源码直跑 / SQL RUN）
                 └──▶ ZBC3 编译器 ──▶ .zbc ──▶ VM（编译执行）
SQL DDL ──▶ 渲染成 Z 源码 ──▶ 同一个 Parser + Sema
```

同一份程序编译成 `.zbc` 后由 VM 执行，与源码直跑逐字节一致（有双模式一致性测试保证）。

### 程序示例

```bash
java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z
java -cp zlang-core/target/z.jar z.compiler.Main examples/v2/main.z -o out.zbc
java -cp zlang-core/target/z.jar z.vm.Main out.zbc
```

### 演示效果（真实输出）

```text
$ java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z
3
6
3.5
A
true
12
14
120
0
1
2

$ java -cp zlang-core/target/z.jar z.compiler.Main examples/v2/main.z -o /tmp/main.zbc
编译成功: /tmp/main.zbc (类 1, 函数 2, 字节 5789)

$ java -cp zlang-core/target/z.jar z.vm.Main /tmp/main.zbc
3
6
3.5
A
true
12
14
120
0
1
2        <- 与源码直跑逐字节一致
```

### 为什么特别

"能改代码的数据库"最怕规则漂移：SQL 改出来的类在解释器里能用、编译后却报错。Z 从设计上让 DDL 只是"生成 Z 源码再走同一套校验器"，三条路径的语义不可能分叉。

---

## 8. 现代语法 + 内嵌 212 个标准类

### 能干什么

- **类 Java 语法**：继承 / 接口 / `default` 与 `static` 方法、泛型（通配符 / diamond / 有界）、嵌套类与匿名类、`enum`/`switch`、注解与元注解、Lambda 与函数式接口、`Stream`、varargs、multi-catch、受检异常强制检查、`assert`、`try-with-resources`、`synchronized`；八种基础类型 + checked 转换；
- **212 个 Z 源码标准类**：`std.lang` / `std.util` / `std.util.function`（Java 8 全部 43 个函数接口）/ `std.time`（Java 8 日期时间）/ `std.io` / `std.net` / `std.codec` / `std.regex` / `std.json` / `std.concurrent` / `std.reflect` / `std.test`；
- 标准库预编译为单个 `z/stdlib/stdlib.zbc`（ZBC3 v9）内嵌在 `z.jar`，运行时从 classpath 资源流加载，无需外部源码或 `--lib` 目录。

### 程序示例

```java
import std.util.ArrayList;
import std.time.LocalDate;

public static void main() {
    ArrayList<String> list = new ArrayList<String>();
    list.add("Z");
    list.add("SQL");
    print(list.size());
    print(LocalDate.of(2026, 12, 25).toString());
}
```

```bash
java -jar zlang-core/target/z.jar --stdlib my.z
```

### 演示效果（真实输出）

```text
[加载] LoadResult{mode='source', files=1, classes=0, functions=1, reload=0}，内嵌标准类=212
2
2026-12-25
```

> 小提示：`ZEngine.create()` 默认不挂标准库；使用 `std.*` 时请走 `java -jar z.jar --stdlib`、Web 控制台或宿主代码里的 `ZEngine.withStandardLibrary()`，详见 [docs/QUICKSTART.md](QUICKSTART.md)。

### 为什么特别

212 个标准类本身也是 Z 源码写的，跑在 ZBC3 VM 上，与用户源码类共享同一对象堆与原生函数表；因此标准库类型可以无缝出现在 SQL 类与自迭代生成的方法体里，而不是一组外部 Java 类。

---

## 9. 安全边界：默认拒绝文件与网络

### 能干什么

嵌入式引擎最怕脚本越权。Z 的文件、网络能力在运行期默认拒绝，宿主必须显式授权：
- `--fs-root <dir>` 把文件访问限制在指定根目录内；
- `--net` 打开网络能力；
- 宿主 API：`ZEngine.withCapabilities(out, root, cliArgs, allowNet)`；
- 受限反射禁止触达宿主 Java 类。

### 程序示例

```java
// 未授权 root：调用文件原生函数时抛 SecurityException
ZEngine safe = ZEngine.withCapabilities(out::add, null, null);
// 授权 root：仅允许访问 root 目录下的文件
ZEngine granted = ZEngine.withCapabilities(out::add, root, null);
```

### 演示效果（真实测试断言）

```text
assertThrows(SecurityException.class, safe::runMain, "未授权文件系统必须拒绝");
assertThrows(SecurityException.class, safe::runMain, "未授权网络必须拒绝");
```

对应回归测试：`z.test.IoStreamTest`、`z.test.NetworkAndFormatTest`、`z.test.NativeRegistryTest`。

### 为什么特别

自迭代 + Agent 生成代码意味着**运行中的代码来源不再完全可信**。默认拒绝 + 根目录沙箱，让宿主可以放心把 Z 引擎和 Agent 暴露给不可信的补丁生成逻辑，同时仍保留受控的文件与网络能力。

---

## 怎么把九种能力组合起来

一个典型的 **Agent 自迭代系统** 会同时用到其中 6 项：

```text
[切入式] Java Agent 嵌入 z.jar（或走 Web REST）
    │
    ├─[统一交互 / 脚本] 读 DESCRIBE CLASS、RUN CLASS 观测当前程序
    ├─[现代语法 + 标准库] 让 LLM 生成一段带 std.* 的 Z 方法体
    ├─[SQL 实时修改] ALTER CLASS ... ADD/DROP METHOD $$patch$$
    ├─[代码级事务] BEGIN / RUN 验证 / COMMIT 或 ROLLBACK
    └─[程序自迭代] 达标进入下一代，持久化到 .zrun，重启恢复
```

立即上手：

```bash
./mvnw clean verify                                                    # 构建 + 全部测试
java -jar zlang-core/target/z.jar --sql --dir .zrun-evolve \
  --file examples/self-evolution/self-iterate.sql                       # 能力 1/2/3 一次看全
java -jar zlang-web/target/zlang-web-0.9.0-beta.jar                     # 能力 6：Web 交互演示台
```

## 当前边界（诚实说明）

- 替换方法体用事务内 `DROP METHOD + ADD METHOD` 完成，尚无单独的 `REPLACE METHOD` 语法；
- 代码级事务为单引擎串行，多个 Agent 并发写需由宿主侧排队或加锁，暂无冲突检测；
- SQL 对象数据面板的 `WHERE` 支持比较与 `AND/OR`，复杂 `JOIN`/子查询/聚合由关系表引擎提供，二者定位不同；
- Z 提供的是安全、可回滚、可持久化的进化执行环境，AI 决策本身由外部 Agent 负责。

更多细节：[特性全览](FEATURES.md) · [自迭代示例](../examples/self-evolution/README.md) · [架构总览](ARCHITECTURE.md) · [示例清单](../examples/README.md)。
