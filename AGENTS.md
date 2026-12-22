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

Z2 = Java 风格静态类型语言内核（八大数据类型 + 编译执行 + 源码直跑） + 统一数据引擎 z.db（SQL 实时数据平面 + 关系表，均可持久化）。Spring Boot 父子多模块：`zlang-core` 内核 + `zlang-web` HTML/JS 演示。

## 模块结构（Spring Boot 父子项目）

```text
pom.xml          父聚合：Spring Boot 2.7.18 依赖管理，modules = zlang-core, zlang-web
zlang-core/      语言内核 + 统一数据引擎；jar = zlang-core/target/z.jar（java -jar 入口 z.Launcher）
zlang-web/       Spring Boot REST API + static/index.html|app.js|style.css 演示界面
stdlib/          标准类库源码（std/**/*.z）与构建工具 build.sh；产物在 build/stdlib/lib
examples/ tests/ demos/  测试资源留在仓库根，core 的 surefire workingDirectory 指向根
```

## 不可违反的边界

```text
lang      不得依赖 runtime / compiler / engine / db
bytecode  不得依赖任何业务包
runtime   不得依赖 compiler / engine / db
compiler  不得依赖 runtime / engine / db
db.data.sql    不得依赖 compiler / db.engine / host / web
db.data.store  不得依赖 db.data.sql / db.engine / host / web
db.data.engine 是数据面板编排层，可依赖 lang / runtime / db.data.*
host       只做宿主编排（源码引擎 + 数据面板），不写语言/SQL/存储规则
web        只做 HTTP 边界，调用 host / db 门面，不写业务逻辑；不得被 core 依赖
shared     不得依赖任何业务包
```

## 工作方式

- 先规格，后接口，后测试，后实现。
- 一次只改一个主要功能边界。
- 跨目录调用只走 `api/` 接口；`host/` 只做宿主编排，不写语言、SQL 或存储规则。
- 禁止通用 `Util/Manager/Helper` 垃圾桶。
- 禁止为了让测试通过而改 golden 期望值。
- 禁止失败命令写入 `commands.log`。
- 禁止绕过 TypeChecker 生成或执行 Z 方法体。
- 禁止删除旧入口：`z.compiler.Main`、`z.runtime.Main`、`z.engine.Main`、`z.Launcher`、`z.sql.Main`（薄适配，转发到 `z.db.data.sql.ZsqlMain`）。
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
