# Z SQL 命令引擎 — 重新设计

> 本文取代 `schema-engine-design.md` 成为新能力的设计基线。
> 核心原则：**原有编译执行与引擎直跑能力一行不改，SQL / 命令交互 / 持久化全部以新增层实现。**

---

## 1. 设计边界（先划清不变与新增）

### 1.1 不变（现有能力原样保留）

| 入口 | 能力 |
|---|---|
| `z.compiler.Main` | `.z` → `.zbc` 编译 |
| `z.runtime.Main` | `.zbc` 字节码执行 |
| `z.engine.Main` | 源码直跑（AST 解释） |
| `z.Launcher` | 零参数启动示例 |

这四个入口、52 个现有源文件、`z.lang` / `z.compiler` / `z.runtime` / `z.engine` 四大包**不改一行**。

### 1.2 新增（本次设计范围）

1. Schema 可修改：类、字段、方法都能在运行中增删改
2. 类与类对象都是"数据"，支持 CRUD
3. SQL 解析器：解析新增的 SQL 方言
4. 命令交互：REPL 控制台，输入命令 → 执行 → 输出
5. 命令持久化：命令日志落盘，重启可重放
6. 类定义存放运行目录，支持覆盖

一句话：**给 Z 加一层"可持久化的 SQL 数据平面"，语言执行内核继续当底座。**

---

## 2. 总体架构

```
                        原有路径（不变）
  .z 源码 ──┬─ z.compiler.Main → .zbc → z.runtime.Main → 执行
            └─ z.engine.Main → AST 解释 → 执行

                        新增路径（本次）
  命令行 / REPL ─→ SqlLexer ─→ SqlParser ─→ Command AST
                                   │
                                   ▼
                            CommandExecutor
                    ┌──────────────┼───────────────┐
                    ▼              ▼               ▼
                 Catalog       ObjectStore     CommandLog
              (类定义 CRUD)   (对象 CRUD)     (命令持久化)
                    │              │               │
                    └──────┬───────┘               │
                           ▼                       │
                  复用 TypeChecker 校验方法体      │
                  复用 AstInterpreter 执行方法     │
                           │                       │
                           ▼                       ▼
                    RuntimeDirectory（运行目录）
                    catalog/*.zclass / data/*.zdata / commands.log
```

关键点：SQL 层是**独立前端**，只调用 Z 的类型检查器与方法执行器。SQL 的字符串不会进入 Z 编译路径，因此原有语言能力完全不受影响。

---

## 3. 运行目录（类与数据的存放位置）

启动引擎时指定目录（默认 `./.zrun`）：

```
.zrun/
  catalog/
    Counter.zclass       类定义（版本化，覆盖即重写）
    Counter.zclass.bak   覆盖前的旧版本（可选保留）
  data/
    Counter.zdata        对象数据（每个对象一行）
  commands.log           命令日志（持久化的命令序列）
  snapshot.zsnap         快照（可选，加速恢复）
```

**覆盖语义**：
- `CREATE OR REPLACE CLASS` 同名类定义直接覆盖 `.zclass` 文件，旧版另存 `.bak`
- 覆盖后已有对象按新 schema 解释：加字段填默认值，删字段逻辑隐藏
- 不兼容变更（改类型且无转换）拒绝覆盖

---

## 4. SQL 方言设计

### 4.1 DDL — 类定义 CRUD

```sql
-- 建类（类型沿用 Z 的 int/bool/类名，另加 SQL 层 string）
CREATE CLASS Counter (
  count: int DEFAULT 0,
  label: string DEFAULT ""
);

-- 同名覆盖
CREATE OR REPLACE CLASS Counter (
  count: int DEFAULT 0,
  label: string DEFAULT "",
  score: int DEFAULT 0
);

-- 修改 schema
ALTER CLASS Counter ADD FIELD score: int DEFAULT 0;
ALTER CLASS Counter DROP FIELD label;
ALTER CLASS Counter ADD METHOD double AS 'fn double() -> int { return this.count * 2; }';
ALTER CLASS Counter DROP METHOD double;

-- 类查询与删除
SHOW CLASSES;
DESCRIBE Counter;
DROP CLASS Counter;
```

### 4.2 DML — 对象 CRUD

```sql
INSERT INTO Counter (count, label) VALUES (0, "a");
INSERT INTO Counter VALUES (5, "b");

SELECT * FROM Counter;
SELECT count, label FROM Counter WHERE count > 3;
SELECT * FROM Counter WHERE label = "a" ORDER BY count DESC LIMIT 10;

UPDATE Counter SET count = count + 1 WHERE count < 5;
DELETE FROM Counter WHERE count = 0;
```

### 4.3 方法调用与引擎控制

```sql
CALL Counter.init(1);                 -- 在 oid=1 的对象上调用方法
SELECT double() FROM Counter WHERE oid = 1;

CHECKPOINT;                           -- 立即快照
SHOW COMMANDS;                        -- 查看命令日志
SHOW STATUS;                          -- 类数/对象数/日志长度
EXIT;                                 -- 保存并退出
```

命令以 `;` 结尾，支持 `--` 行注释。多行语句在 REPL 中累积到 `;` 才执行。

---

## 5. 命令生命周期与持久化

### 5.1 执行流程

```
输入命令
  → SqlLexer / SqlParser → Command AST
  → Validator（类是否存在、字段类型、方法源码能否通过 TypeChecker）
  → Executor（改 Catalog / ObjectStore）
  → 成功后 CommandLog.append(原始命令文本)
  → 输出结果
```

**只有成功的命令才写日志**——这是重放一致性的根本保证。

### 5.2 命令持久化（事件溯源）

`commands.log` 逐条记录规范化后的命令。持久化的既是"命令本身"也是"最终状态"：

- **命令日志**：保留全部操作历史，可审计、可回放
- **状态快照**：`snapshot.zsnap` 记录当前类定义与对象，`CHECKPOINT` 时更新

### 5.3 启动恢复

```
1. 打开运行目录，读 catalog/*.zclass → 建立类定义
2. 读 snapshot.zsnap（若有）→ 恢复对象状态
3. 读 commands.log 中快照之后的部分 → 重放增量命令
4. 校验类版本兼容 → 进入 REPL
```

无快照时从空状态重放全部日志，结果一致，只是慢一些。这满足"指定类路径启动运行"——指定目录即同时指定了类定义、数据和命令历史。

---

## 6. 类与对象作为数据（CRUD 语义）

| 对象 | 创建 | 查询 | 修改 | 删除 |
|---|---|---|---|---|
| 类（schema） | `CREATE CLASS` | `SHOW CLASSES` / `DESCRIBE` | `ALTER CLASS` / `CREATE OR REPLACE` | `DROP CLASS` |
| 对象（instance） | `INSERT INTO` | `SELECT ... FROM ... WHERE` | `UPDATE ... SET ... WHERE` | `DELETE FROM ... WHERE` |

两者统一由 Catalog 与 ObjectStore 管理，都支持"增删查改"，这正是用户要求的"类、类对象就像数据一样"。

### Schema 修改规则

| 变更 | 对象处理 | 安全性 |
|---|---|---|
| 加字段 | 扩展字段数组，填默认值 | 安全 |
| 删字段 | 打 REMOVED 标记，逻辑隐藏 | 安全（数据丢失需确认） |
| 加方法 | 更新方法表 | 安全 |
| 删方法 | 移除表项，运行中帧不受影响 | 安全 |
| 改字段类型 | 需显式转换函数，否则拒绝 | 需确认 |
| 覆盖整个类 | 写新 .zclass，旧版存 .bak | 按兼容性校验 |

对象引用在内存中用 Java 引用，持久化到 `.zdata` 时用 oid（对象编号），重启时重连。

---

## 7. 新增包与入口

| 新增包 | 内容 |
|---|---|
| `z.sql` | `SqlLexer`、`SqlParser`、`SqlAst`（Command 节点体系）、`SqlException` |
| `z.console` | `Repl`、`CommandExecutor`、`CommandResult` |
| `z.store` | `Catalog`、`ObjectStore`、`CommandLog`、`RuntimeDirectory`、`ZclassCodec`、`Snapshot` |

新增入口（不动现有四个）：
- `z.sql.Main` —— SQL 控制台：`java -cp z.jar z.sql.Main --dir .zrun`
- 可选：`z.Launcher --sql` 转发到 SQL 控制台

打包仍是同一个 fat jar，只是多一个 Main-Class 入口。

---

## 8. 分阶段实施

| 阶段 | 交付 | 验收 |
|---|---|---|
| 1 | 运行目录 + Catalog + 类 CRUD（先 Java API） | 建类、覆盖、列目录 |
| 2 | SqlLexer/SqlParser + DDL | SQL 建类、ALTER、DESCRIBE |
| 3 | 对象 CRUD + WHERE 过滤 | INSERT/SELECT/UPDATE/DELETE 正确 |
| 4 | REPL + 命令日志 + 重启恢复 | 交互输入，退出重启数据还在 |
| 5 | CALL 方法 + 复用 TypeChecker/解释器 | SQL 调用 Z 方法并输出结果 |
| 6 | 快照、索引、事务/WAL | 性能与崩溃恢复 |

优先 1 → 4 形成"命令交互 + 持久化"最小闭环，再补方法调用与性能优化。

---

## 9. 关键取舍

1. **SQL 是独立前端**：不复用 Z 词法器，避免污染语言核心；SQL 的 string 类型只在数据层存在。
2. **命令日志是真相**：状态可由日志重放得到，快照只是加速，不是必需——保证"命令持久化"真正可恢复。
3. **成功才记日志**：失败命令不持久化，否则重放会中断。
4. **覆盖要可回退**：`.bak` 保留旧类定义，覆盖出错可恢复。
5. **不追求完整 SQL**：先支持 DDL + 简单 DML，不支持 JOIN、子查询、事务隔离级别；够用即可，避免把项目拖进数据库实现的泥潭。

---

## 10. 最终形态

**Z = 静态类型语言执行内核（不变） + SQL 命令数据平面（新增） + 可持久化运行目录（新增）**。

AI 生成 SQL 或 Z 方法 → REPL 执行 → 类与对象即时 CRUD → 命令落盘 → 重启从目录恢复继续运行。原有编译/直跑能力始终可用，新能力以独立层叠加。
