# Z 语言：当「程序」成为 SQL 数据

> **把代码纳入严格事务与版本控制的静态类型语言内核**
>
> 仓库：<https://gitee.com/zhouzuoli/zlang> · 作者：zhouzuoli · 当前版本 `v0.9.1-beta` · Apache-2.0 · Java 8 实现
>
> 一句话定位：Z 语言，第一门以「程序即数据」为核心的语言：以 SQL 数据库事务为根基，代码与对象同事务校验、提交、回滚，以严谨语义保证程序正确性；它不止是一门语言，更是程序自我迭代、自主演化的方法论。

---

## 一、一个被跳过了七十年的提问

计算机里，程序和数据本来同源——指令与数据同驻内存、同样可被读写。图灵在 1936 年讨论「程序作为数据」的编码，Lisp 在 1958 年把代码与数据统一为 S-表达式；此后反射、`eval`、动态加载、热替换，几乎所有现代语言都在这条路上往前走了一步。

但有一个更根本的问题始终悬着：**「能改」不等于「改完还能正确运行」。**

| 缺什么 | 后果 |
|---|---|
| **没有严格语义事务** | 改到一半出错，代码已变、对象已变，回不到上一个正确状态 |
| **代码与对象状态分离** | 换了类或方法，堆里的老对象、GC、调用链是否还一致，只能靠宿主和开发者赌 |
| **缺少静态校验与版本控制** | 改完能否通过类型检查、改坏了退回哪个版本，没有语言级保证，失败命令还可能留下痕迹 |

于是动态修改在绝大多数工程实践里风险远大于收益，大家宁可走「改文件 → 重新编译 → 重启部署」的保守路径。动态性不是不存在，而是**不敢用**。

## 二、为什么答案来自 SQL

SQL 恰好提供了这套缺失的模型：

- **精确声明改什么**：`CREATE / ALTER / DROP`，变更本身是一条可描述的数据操作；
- **要么全成、要么全不成**：`BEGIN / COMMIT / ROLLBACK` 给出严格原子边界；
- **可追溯、可重放**：版本号与命令日志让每一次变更都有据可查。

既然程序本身也是数据，那么把「程序」纳入 SQL 数据平面，让**代码与对象在同一事务里被静态校验、提交、回滚**，就是顺理成章的推论。

**Z 语言就是为回答这个疑问、并把它做成真实可运行的内核而发明的。** 这不是给语言外挂一个热更新补丁，而是语言内核设计上的一次选择：它要回答的不是「怎么在运行中改代码」，而是——**当程序成为可事务化的数据，语言能长出什么新能力？**

## 三、核心机制：代码与对象，同一个事务平面

Z 把**类定义、方法体源码、对象实例**统一放进同一个 SQL 数据平面：

- 用 SQL 建的 `class`，Z 源码直接可见；
- Z 里 `new` 出来的对象，SQL 的 `SELECT` 立刻能查到；
- 用 `ALTER CLASS ... ADD METHOD` 加上的方法，运行中的对象马上可以调用。

关键在于**只有一套校验规则**。每一次 DDL 都会把类定义重新渲染成 Z 源码，再走与手写 `.z` 完全相同的 `Parser + Sema` 静态类型检查；不会出现「SQL 改类一套规则、源码编译另一套规则」的漂移。字段类型变更时已有对象执行 checked 转换，溢出则整体回滚。

事务边界同时覆盖代码与数据：

```text
BEGIN        复制 Catalog（含类定义与方法体源码）+ ObjectStore（对象堆）快照
  ↓          事务内 RUN 直接执行候选新代码，同一套 Parser + Sema 校验
COMMIT       全量静态校验 → 写 WAL → 安装新状态 → 落全量快照
ROLLBACK     代码、对象、类 version 一并回到 BEGIN 之前；失败命令不写 WAL
```

每次 DDL 递增类 `version`；`SHOW COMMANDS` 记录 `seq / schemaVersion / normalized`，只读与失败命令不写 WAL，重启从 `.zrun` 的 WAL + 快照恢复。这让「改坏了怎么办」从开发者的经验问题，变成了语言内核提供的语义保证。

这与传统热更新、字节码增强有本质区别：后者往往只改代码不管理对象一致性，或只改对象不保证类型安全；Z 让代码变更与对象变更共享同一事务边界，从内核层面消解「改到一半」的中间态。

## 四、三次实跑：从「改一段代码」到「程序改写自己」

以下输出均由 `v0.9.0-beta` 的 `z.jar` 真实执行采集。

### 示例 1 · SQL 实时修改：建类 → 加方法 → 立刻调用

```bash
java -jar zlang-core/target/z.jar --sql --dir .zrun-quickstart \
  "CREATE CLASS Counter (value int DEFAULT 10, step int DEFAULT 2); \
   ALTER CLASS Counter ADD METHOD doubleValue AS \"public int doubleValue() { return this.value * 2; }\"; \
   INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID; \
   CALL @1.doubleValue(); \
   SELECT value, step FROM Counter;"
```

```text
CREATED Counter version=1
ALTERED Counter version=2
@1
OID
@1
CALL doubleValue -> 20
result | OID
20 | @1
value | step
10 | 2
```

没有重新编译，没有重启部署。类定义是一条可执行的 DDL，加方法是一次数据变更，对象 `@1` 当场调用新方法返回 `20`。

### 示例 2 · 改了代码一键回滚，连方法带版本一起退

保存为 `tx.sql`，执行 `java -jar zlang-core/target/z.jar --sql --dir .zrun-tx --file tx.sql`：

```sql
CREATE OR REPLACE CLASS TxDemo (v int DEFAULT 1);
INSERT INTO TxDemo (v) VALUES (42);
BEGIN;
ALTER CLASS TxDemo ADD METHOD guess AS $$public int guess() { return 0; }$$;
RUN CLASS TxDemo CALL guess();
ROLLBACK;
DESCRIBE CLASS TxDemo;
SHOW COMMANDS;
```

关键输出：

```text
CREATED TxDemo version=1
ALTERED TxDemo version=2
@1 | OK | 0
ROLLBACK
class | version | fields | methods | objects
TxDemo | 1 | [v:int(slot=0,default=1)] | [] | 1
seq | schemaVersion | normalized
1 | 1 | CREATE OR REPLACE CLASS TxDemo (v int DEFAULT 1)
2 | 1 | INSERT INTO TxDemo (v) VALUES (42)
```

`ROLLBACK` 后类版本回到 `1`、刚加的 `guess` 方法消失、`SHOW COMMANDS` 里没有任何事务内命令的痕迹——**代码、对象、版本与 WAL 一起回退**。这正是 Java 反射、Python monkey patch、Lisp `eval` 所没有的语义：它们「改了就是改了」，Z 提供了「撤销」。

### 示例 3 · 程序自迭代：观测 → 改写 → 验证 → 提交或回滚

```bash
java -jar zlang-core/target/z.jar --sql --dir .zrun-evolve \
  --file examples/self-evolution/self-iterate.sql
```

程序 `Evolver` 观测自身 `policy(10)` 的返回值，在事务里用 `ALTER CLASS ... REPLACE METHOD` 替换自己的方法体，验证达标才 `COMMIT`，不达标则 `ROLLBACK`：

关键输出（加注）：

```text
@1 | OK | 11       ← 第 0 代：policy(x) = x + 1，未达标
BEGIN; REPLACE METHOD policy ...; RUN CLASS ...; COMMIT;
@1 | OK | 20       ← 第 1 代：x + x，达标提交，generation=1
BEGIN; REPLACE METHOD policy ...; ROLLBACK;
@1 | OK | 9        ← 失败候选，整体回滚，类版本退回 3
BEGIN; REPLACE METHOD policy ...; COMMIT;
@1 | OK | 30       ← 重试达标，generation=2
```

Agent 驱动的闭环见 `examples/self-evolution/AgentSelfEvolve.java`：观测 `DESCRIBE CLASS` 与 `RUN` 反馈 → 生成候选方法体 → 交给同一事务执行验证 → 达标提交、失败回滚。需要说明的是，**自迭代是这套内核能力最自然的应用之一，而不是语言的前提定义**；Z 首先是一门语言，然后才让「程序修改程序」变成了可工程化操作。

## 五、横向看一眼：它和 Lisp / Java / Python 到底差在哪

| 语言 / 机制 | 代码能否像 SQL 数据一样查询与改写 | 代码变更能否与对象状态同事务回滚 | 变更是否带版本与可重放日志 |
|---|---|---|---|
| Lisp 同像性 / `eval` | 代码即列表，元编程极强，无统一类结构数据平面 | 否 | 无 |
| Java / .NET 反射与热替换 | 字节码与堆分离，需宿主自行维护一致性 | 否 | 依赖外部构建与部署系统 |
| Python `eval` / monkey patch | 灵活，但动态类型下正确性主要靠测试覆盖 | 否 | 无 |
| 数据库存储过程 | 是（SQL 管理） | 通常 DDL 自动提交，代码与数据难同事务 | 部分 |
| **Z 语言** | **是：类、方法体源码、对象统一 SQL 数据平面** | **是：严格快照事务 + WAL** | **是：类 `version` + `SHOW COMMANDS` + 快照恢复** |

Lisp 用同像性证明「程序即数据」可以无比优雅；Z 走的不是同像语法，而是**用 SQL 数据平面作为程序与数据的统一表示层，用静态类型和事务语义补上修改的安全性**。三种路径解决的是不同层次的问题，谈不上谁取代谁；但「改完能否保证正确、能否一键回退」这一层，Z 给出了语言级的答案。

## 六、它首先是一门完整的静态类型语言

如果只有事务特性而语言本身是玩具，这套设计就没有说服力。Z 的底座是扎实的：

- **现代静态类型语法**：类 Java 风格，支持 `byte / short / int / long / float / double / char / boolean` 八种基础类型；类、字段、构造器与方法重载、继承、接口、泛型、Lambda、受检异常、`synchronized`、`enum`、注解、`try-with-resources`、自动装箱拆箱。
- **单一内核、三条路径一致**：编译执行、源码直跑、SQL 实时修改共享 AST、`Sema` 类型系统与对象堆；ZBC3 v9 稳定编译产物，解释执行与字节码 VM 双模式逐字节一致。
- **单 jar 开箱即用**：Java 8 实现，212 个 Z 源码标准类（`z.stdlib 3.5.0`）预编译内嵌于约 740 KB 的零第三方依赖 `z.jar`；可作为嵌入式引擎挂进 Java 宿主，源码 `new` 的对象与 SQL 对象共享同一堆。
- **完整工具形态**：Z + SQL 一体的 cmd 风格交互终端（智能补全、全局环境）、Web 项目运行台（独立 JVM 进程执行真实 `main()`：线程结束即自然退出无 PID；常驻服务保留 PID 可向同一进程发交互命令或停止；另有无主类的纯交互模式，全局变量跨命令保留）、源码树编辑器（含 `main()` 类 CodeLens 运行按钮）、重启恢复与安全边界（文件与网络默认拒绝，由宿主按目录和开关显式授权）。

![命令交互与全局环境](https://gitee.com/zhouzuoli/zlang/raw/master/demos/screenshots/01-repl-command-window.png)

![运行态代码页与源码树](https://gitee.com/zhouzuoli/zlang/raw/master/demos/screenshots/02-runtime-code-tree.png)

![标准类库智能补全](https://gitee.com/zhouzuoli/zlang/raw/master/demos/screenshots/03-code-completions.png)

## 七、这套思想可以被谁借用

Z 并不是「为 Agent 自迭代而生」的语言，它把「**程序修改应当具备事务语义**」做成了一种可运行实现。这个思想可以被多个方向借用：

1. **IDE 与热更新系统**：把重构、补丁应用纳入可回滚事务，失败不再留下半改的工程；
2. **插件系统与规则引擎**：规则即数据，热生效、可审计、可一键退回上个版本；
3. **低代码平台**：可视化配置与底层代码共用一套类型检查与事务边界；
4. **自修改系统与 Agent**：让程序像操作数据库一样观测自己、改写自己、验证自己，达标提交、失败回退，把试错成本压到最低；
5. **语言设计研究**：「静态类型 + 事务性代码变更」这条组合路线本身就是一个值得继续验证的坐标系。

## 八、冷静的边界

Z 是一个问题意识明确的探索性项目，而非宣称要取代 Java 或 Python 的通用语言。它目前处于 `v0.9.1-beta`，采用 Apache-2.0 协议；在通用生态、工具链与生产规模上，显然不能与成熟语言相提并论。

但它提出的问题值得整个语言设计领域认真对待：**当程序越来越需要「在运行中被修改」时，语言应该为修改的可靠性提供什么级别的原生保障？** SQL 事务是一个答案，也许不是唯一的答案，但 Z 已经把它做到了可运行、可回滚、可追溯的程度。仅凭这一点，它就在「程序即数据」这条延续近七十年的线索上，留下了一个值得被讨论的坐标。

## 九、快速上手

```bash
git clone https://gitee.com/zhouzuoli/zlang.git
cd zlang
./mvnw clean verify

# 源码直跑（默认加载内嵌标准库）
java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z

# Z + SQL 交互终端；--fresh 清空运行目录从干净状态开始
java -jar zlang-core/target/z.jar --sql --fresh

# Web 演示台，浏览器打开 http://localhost:8080
java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.1-beta.jar
```

**延伸阅读**

- 首页与架构：<https://gitee.com/zhouzuoli/zlang>
- 九项特殊能力逐章演示：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/Z-SUPERPOWERS.md>
- 程序自迭代示例：<https://gitee.com/zhouzuoli/zlang/tree/master/examples/self-evolution>
- Web 演示说明：<https://gitee.com/zhouzuoli/zlang/blob/master/docs/WEB-DEMO.md>

> **Z 语言，第一门以「程序即数据」为核心的语言：以 SQL 数据库事务为根基，代码与对象同事务校验、提交、回滚，以严谨语义保证程序正确性；它不止是一门语言，更是程序自我迭代、自主演化的方法论。**
