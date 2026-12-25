# 程序自迭代 / Agent 自我进化示例

> Z 的第一能力：**程序就是数据**。类、字段、方法体源码与对象堆都在同一个可查询、可事务化修改的数据平面里，程序（或驱动它的 Agent）可以在运行中观测自己、改写自己、验证自己，达标提交、失败回滚，全程不重启、不重新编译。

## 一、两个可运行示例

### 1. 纯 SQL：程序自己改写自己

```bash
java -jar zlang-core/target/z.jar --sql --dir .zrun-evolve \
  --file examples/self-evolution/self-iterate.sql
```

[`self-iterate.sql`](self-iterate.sql) 演示三代进化：

| 阶段 | 做了什么 | 结果 |
|---|---|---|
| 第 0 代 | `CREATE CLASS` + `ADD METHOD policy` + `RUN CLASS` 观测自己 | `policy(10) = 11`，未达目标 20 |
| 第 1 代 | `BEGIN` → `DROP/ADD METHOD` 改写方法体 → `RUN` 验证 → `COMMIT` | `policy(10) = 20`，`version=4` |
| 第 2 代（试错） | `BEGIN` → 写入错误方法体 → `RUN` 得 9 → `ROLLBACK` | 类版本与对象状态整体回退到 4 |
| 第 2 代（重试） | `BEGIN` → 正确改写 → `RUN` 得 30 → `COMMIT` | `policy(10) = 30`，`generation=2` |

关键事实：`BEGIN` 复制的是**类定义（含方法体源码）+ 对象堆**；`RUN CLASS` 在事务内直接执行尚未提交的新代码；`ROLLBACK` 让代码和数据一起回到事务前；`COMMIT` 先写 WAL 再安装并落快照，重启后进化结果仍在。

### 2. Java：Agent 驱动的自主迭代闭环

```bash
javac -cp zlang-core/target/z.jar examples/self-evolution/AgentSelfEvolve.java
java -cp "zlang-core/target/z.jar;." AgentSelfEvolve .zrun-agent
```

[`AgentSelfEvolve.java`](AgentSelfEvolve.java) 用 `ZdbDataEngine` 演示 Agent 循环：

```text
观测 DESCRIBE CLASS / RUN CLASS ──▶ 生成候选 Z 方法体
        ▲                                    │
        │                                    ▼
   下一轮进化 ◀── COMMIT（达标）/ ROLLBACK（不达标）
                    ▲
                    └── 事务内 RUN 验证真实行为
```

示例中 `propose()` 是确定性候选生成器；接入真实 LLM 时，只需把 `DESCRIBE CLASS` 的当前结构、目标与验证反馈作为 prompt，把返回的方法体源码交给 `attempt()` 即可。示例运行 3 代后在末尾重新打开运行目录，验证进化后的代码已持久化（`policy(10)=40`）。

## 二、怎么开发就能自迭代程序

任何宿主（Java CLI、Web 服务、Agent Worker）只需四步：

```java
try (ZdbDataEngine engine = ZdbDataEngine.open(Paths.get(".zrun"))) {
    // 1. 观测：读自身结构，跑自身行为
    String schema = engine.dataSql("DESCRIBE CLASS Evolver;").get(0).render();
    List<SqlResult> feedback = engine.dataSql("RUN CLASS Evolver CALL policy(10);");

    // 2. 决策：Agent（规则或 LLM）根据 schema + feedback + 目标生成 Z 方法体源码 patch

    // 3. 事务化改写与验证：代码与数据同进退
    engine.dataSql("BEGIN;");
    engine.dataSql("ALTER CLASS Evolver DROP METHOD policy;");
    engine.dataSql("ALTER CLASS Evolver ADD METHOD policy AS $$" + patch + "$$;");
    List<SqlResult> check = engine.dataSql("RUN CLASS Evolver CALL policy(10);");

    // 4. 达标提交，不达标回滚
    engine.dataSql(passed(check) ? "COMMIT;" : "ROLLBACK;");
}
```

Web 演示台同样可以在「命令交互」窗口直接粘贴 `self-iterate.sql` 的语句，或点击内置示例「SQL · 程序自迭代与事务回滚」一键体验。

## 三、为什么 Z 能行：程序当作数据 + 事务

其他语言并非没有自迭代，但多数把**代码**和**数据**放在两个世界：

| 方案 | 运行时改代码 | 代码与数据同事务 | 静态校验 | 失败回滚 |
|---|---|---|---|---|
| Java / .NET 热替换 | 需 ClassLoader / Agent 技巧 | 否，代码与堆分离 | 编译期 | 难，对象状态常残留 |
| Python / Ruby / Lisp `eval` | 灵活 | 否，动态 patch 无事务 | 弱 / 无 | 需手工恢复 |
| C / C++ / Rust 插件 | 重编译 / 重启 | 否 | 编译期 | 进程级 |
| **Z** | **SQL 直接改类与方法体，立即生效** | **是，`BEGIN/COMMIT/ROLLBACK` 同时覆盖 Catalog + ObjectStore** | **每次 DDL 都渲染成 Z 源码过同一 `Parser + Sema`** | **ROLLBACK 一键回退代码与对象，WAL 可追溯** |

Z 的三个结构性优势：

1. **程序即数据**：`ClassDef`（字段、方法体 Z 源码、版本号）与 `ZObject` 同属数据平面，可用 `SHOW CLASSES` / `DESCRIBE CLASS` / `SHOW COMMANDS` 查询，也能像 `INSERT` 一样被 Agent 改写。
2. **代码变更纳入事务**：`SqlEngine.begin()` 复制 `Catalog + ObjectStore`，`commit()` 全量校验后先写 WAL 再安装并落快照，`rollback()` 整体丢弃。Agent 的"试错式进化"天然安全，不会把运行态改坏。
3. **单一内核、同生共死**：DDL 渲染成 Z 源码走同一套类型系统与解释器；`ALTER CLASS ADD/MODIFY FIELD` 自动迁移已有对象，新增方法后老对象立即拥有新行为；源码类与 SQL 类共享对象堆，不会出现两套规则漂移。

## 四、当前边界（诚实说明）

- 替换方法体用事务内的 `ALTER CLASS ... DROP METHOD` + `ADD METHOD` 完成；尚未提供单独的 `REPLACE METHOD` 语法。
- 事务为单引擎串行执行（`SqlEngine.sql` 同步），多个 Agent 并发写需由宿主侧排队或加锁，暂无冲突检测。
- Agent 生成的方法体必须先通过 Z 的静态类型检查；Z 提供的是安全、可回滚、可持久化的进化执行环境，AI 决策本身由外部 Agent 负责。
- 完整命令语法见 [docs/FEATURES.md](../../docs/FEATURES.md)，架构与事务设计见 [docs/ARCHITECTURE.md](../../docs/ARCHITECTURE.md) 与 [spec/Z2-Java-SQL-Design.md](../../spec/Z2-Java-SQL-Design.md)。
