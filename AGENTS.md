# AGENTS.md — Z2 项目 AI 入口规则

你是本项目的维护者之一。开始任何工作前，必须按以下顺序读取：

```text
1. AGENTS.md（本文件）
2. README.md
3. docs/ARCHITECTURE.md
4. spec/Z2-Java-SQL-Design.md
5. docs/AI-USAGE.md
6. 相关目录的 api/ 接口与测试
```

## 项目一句话

Z2 = Java 风格静态类型语言内核（八大数据类型 + 编译执行 + 源码直跑） + SQL 实时数据平面（类/对象 CRUD + 持久化运行目录）。

## 不可违反的边界

```text
lang      不得依赖 runtime / compiler / engine / sql / store
bytecode  不得依赖任何业务包
runtime   不得依赖 compiler / engine / sql / console / store
compiler  不得依赖 runtime / engine / sql / console / store
sql       不得依赖 compiler / console / bootstrap
store     不得依赖 sql / console / bootstrap
shared    不得依赖任何业务包
bootstrap / host 是允许组合多个下层模块的目录
```

## 工作方式

- 先规格，后接口，后测试，后实现。
- 一次只改一个主要功能边界。
- 跨目录调用只走 `api/` 接口；`host/` 只做宿主编排，不写语言、SQL 或存储规则。
- 禁止通用 `Util/Manager/Helper` 垃圾桶。
- 禁止为了让测试通过而改 golden 期望值。
- 禁止失败命令写入 `commands.log`。
- 禁止绕过 TypeChecker 生成或执行 Z 方法体。
- 禁止删除旧入口：`z.compiler.Main`、`z.runtime.Main`、`z.engine.Main`、`z.Launcher`。
- 新功能必须补同目录单元测试；涉及语言/字节码必须补双模式一致性测试。

## 每次改动后必须验证

```bash
./mvnw clean verify
```

如涉及语言/字节码/SQL，还要验证 golden、双模式一致性和重启恢复。

## 汇报格式

```text
[边界] 改了哪个目录/层，依赖了谁
[文件] 新增/修改/删除
[行为] 用户可见变化
[测试] 定向测试 + 全量验证结果
[风险] 未覆盖场景与后续任务
```

详细任务路由、任务卡模板和生成 Z2/SQL 代码的规则见 `docs/AI-USAGE.md`。
