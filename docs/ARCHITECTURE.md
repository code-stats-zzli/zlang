# Z2 项目重构架构：按目录、最小职责、可扩展

> 本文定义 Z2 重构后的**目标目录结构、职责边界、依赖规则、扩展点与迁移步骤**。
> 它是实现约束，不是风格建议：任何一次改动都应能从本文找到“应该放在哪个目录、允许依赖谁、验收标准是什么”。
>
> 配套文档：
> - `spec/Z2-Java-SQL-Design.md`：语言与 SQL 语义契约
> - `docs/AI-USAGE.md`：AI 如何按本文维护和生成代码
> - `AGENTS.md`：AI 入口规则

---

## 1. 重构目标

当前项目已经是单 Maven 模块，四大功能包 `z.lang / z.compiler / z.runtime / z.engine` 基本可用。下一步不是继续把功能塞进现有大类，而是重构为**目录级边界清晰、接口级可替换、测试可镜像**的结构。

目标是：

1. **按目录实现功能**：一个目录只有一个变化原因。
2. **最小职责**：类、包、接口都只做一件事；禁止“大而全管理器”。
3. **单向依赖**：依赖从上层指向下层，禁止反向依赖和循环依赖。
4. **接口优先**：跨目录只通过 `api/` 中的接口或不可变值对象通信。
5. **可扩展**：新增类型、语句、指令、SQL 命令、存储后端时不需要改上帝类。
6. **可验证**：每次重构都保留可运行状态，golden 与双模式测试不中断。

---

## 2. 五条硬规则

### 2.1 目录即契约

每个一级/二级目录都必须能回答三个问题：

| 问题 | 要求 |
|---|---|
| 我只负责什么？ | 一句话，不能出现“以及其他” |
| 我绝不负责什么？ | 明确写出禁止职责 |
| 谁可以依赖我？ | 在依赖矩阵中固定 |

### 2.2 `api/` 是唯一跨目录入口

每个可被调用的模块都有 `api/` 子目录：

```text
z/lang/api/        Source, Diagnostic, Position, FrontendResult
z/compiler/api/    Compiler, CompileRequest, CompileResult
z/runtime/api/     Vm, OutputSink, RootProvider, RuntimeValue
z/engine/api/      ZEngine, LoadResult, HostContext
z/sql/api/         SqlEngine, SqlCommand, SqlResult
z/store/api/       Catalog, ObjectStore, CommandLog, SnapshotStore, StoreTx
```

实现细节放在同级非 `api` 目录，并尽量包级私有。

### 2.3 禁止通用 `Util` 垃圾桶

允许：

```text
z/shared/text/Escapes.java
z/bytecode/Descriptor.java
```

禁止：

```text
z/Util.java
z/common/Manager.java
z/core/Helper.java
```

判断标准：如果一个“工具类”同时被三个以上业务层使用，说明边界没划对，应把能力提升为明确端口。

### 2.4 不一次性大爆炸

重构按阶段推进，每个阶段都必须：

```bash
./mvnw clean verify
```

全部通过后再进入下一阶段。禁止同时改包路径、语义、测试和文档四类内容。

### 2.5 测试目录镜像源码目录

```text
src/test/java/z/lang/lexer/LexerTest.java
src/test/java/z/lang/parser/ParserTest.java
src/test/java/z/store/log/CommandLogTest.java
src/test/java/z/sql/parser/SqlParserTest.java
```

端到端测试集中在 `z.test`，但不替代单元测试。

---

## 3. 目标目录树

```text
src/main/java/z/
  Launcher.java                         统一的、无业务逻辑的启动入口

  bootstrap/                            参数解析、模式选择、组合根
    CliOptions.java
    ModeRouter.java
    ProjectRoot.java

  bytecode/                             .zbc 二进制契约，唯一事实来源
    Opcode.java
    ConstantTag.java
    ZbcVersion.java
    Descriptor.java
    ZbcReader.java
    ZbcWriter.java

  lang/                                 Z 语言前端
    api/
      Source.java
      Position.java
      Diagnostic.java
      FrontendResult.java
      Frontend.java
    token/
      Token.java
      TokenType.java
      LiteralKind.java
    lexer/
      Lexer.java
      LexerExtension.java
    ast/
      Node.java
      Program.java
      ClassDecl.java
      MethodDecl.java
      ConstructorDecl.java
      FieldDecl.java
      Param.java
      Expr.java
      Stmt.java
      ExprVisitor.java
      StmtVisitor.java
      NodeVisitor.java
    parser/
      Parser.java
      FragmentParser.java
      ParseContext.java
    type/
      Type.java
      TypeRegistry.java
      TypeOps.java
    sema/
      Scope.java
      SymbolTable.java
      TypeChecker.java
      AccessChecker.java
      ReturnChecker.java
      SemanticDiagnostics.java

  compiler/                             源码到 .zbc
    api/
      Compiler.java
      CompileRequest.java
      CompileResult.java
    codegen/
      CodeGenerator.java
      CodeEmitter.java
      StackTracker.java
      Label.java
    image/
      ProgramImage.java
      MethodImage.java
      ClassImage.java
    Main.java

  runtime/                              字节码执行内核
    api/
      Vm.java
      RuntimeValue.java
      OutputSink.java
      RootProvider.java
    classfile/
      ClassFile.java
      ClassInfo.java
      MethodInfo.java
      FieldInfo.java
      ClassLoaderV1.java
      ClassLoaderV2.java
    vm/
      VM.java
      Frame.java
      ZStack.java
      ZClass.java
      ZObject.java
      Heap.java
      Value.java
    instr/
      InstructionHandler.java
      ArithmeticHandlers.java
      ConversionHandlers.java
      FieldHandlers.java
      CallHandlers.java
    gc/
      MarkSweepGC.java
      RootSet.java
      GcStats.java
    natives/
      ZNative.java
      NativeRegistry.java
      PrintNative.java
    Main.java

  engine/                               源码直跑、宿主 API、热重载
    api/
      ZEngine.java
      LoadResult.java
      HostContext.java
      ProgramHandle.java
    loader/
      SourceLoader.java
      DirectoryLoader.java
      FileLoader.java
    program/
      ProgramBuilder.java
      ProgramValidator.java
      ProgramVersion.java
    rt/
      SourceRuntime.java
      MethodTable.java
      GlobalEnv.java
    interp/
      AstInterpreter.java
      Evaluator.java
      InterpFrame.java
      ReturnSignal.java
    hotswap/
      ReloadCoordinator.java
      ReloadResult.java
    Main.java

  sql/                                  SQL 数据平面
    api/
      SqlEngine.java
      SqlCommand.java
      SqlResult.java
      SqlDiagnostic.java
    lexer/
      SqlLexer.java
      SqlToken.java
      SqlTokenType.java
    ast/
      CommandNode.java
      CreateClass.java
      AlterClass.java
      DropClass.java
      Insert.java
      Select.java
      Update.java
      Delete.java
      CallCommand.java
      TransactionCommand.java
    parser/
      SqlParser.java
      MethodFragmentParser.java
    validate/
      SqlValidator.java
      SchemaValidator.java
      ExpressionTypeChecker.java
      MethodSourceValidator.java
    plan/
      CommandPlan.java
      MigrationPlan.java
      QueryPlan.java
    execute/
      CommandExecutor.java
      DdlExecutor.java
    dml/
      InsertExecutor.java
      SelectExecutor.java
      UpdateExecutor.java
      DeleteExecutor.java
    tx/
      TransactionManager.java
      TxWorkingCopy.java
    Main.java

  console/                              命令交互与结果呈现
    repl/
      Repl.java
      LineReader.java
      Prompt.java
    command/
      MetaCommand.java
      MetaCommandRegistry.java
      HelpCommand.java
      ExitCommand.java
    format/
      ResultRenderer.java
      TableRenderer.java
      DiagnosticRenderer.java

  store/                                运行目录持久化
    api/
      Catalog.java
      ObjectStore.java
      CommandLog.java
      SnapshotStore.java
      StoreTx.java
    fs/
      RuntimeDirectory.java
      AtomicFileWriter.java
      FsyncPolicy.java
      FileCodec.java
    catalog/
      CatalogStore.java
      ClassVersion.java
      ZclassCodec.java
    object/
      ObjectStoreImpl.java
      OidIndex.java
      ObjectRecord.java
      ReferenceGraph.java
    log/
      WalRecord.java
      CommandLogWriter.java
      CommandLogReader.java
      CommandReplayer.java
    snapshot/
      Snapshot.java
      SnapshotWriter.java
      SnapshotReader.java
    migrate/
      MigrationStrategy.java
      AddFieldMigration.java
      DropFieldMigration.java
      WidenTypeMigration.java
      NarrowTypeMigration.java

  shared/                               纯值、纯文本，无业务语义
    text/
      Escapes.java
      Indent.java
    result/
      Result.java
```

测试目录：

```text
src/test/java/z/
  lang/...      前端单元测试
  compiler/...  代码生成与 .zbc 写出测试
  runtime/...   VM、GC、natives 测试
  engine/...    直跑、目录加载、热重载测试
  sql/...       SQL 解析、校验、执行测试
  store/...     持久化、重放、迁移测试
  console/...   命令与渲染测试
  test/...      golden 与双模式一致性
  demo/...      宿主示例
```

---

## 4. 目录最小职责表

### 4.1 基础与前端

| 目录 | 只负责 | 不负责 | 主要依赖 |
|---|---|---|---|
| `bootstrap` | 解析参数、选择运行模式、装配对象 | 业务逻辑、语言语义 | `engine.api`, `console`, `sql.api` |
| `bytecode` | `.zbc` 版本、操作码、描述符、读写格式 | 生成策略、执行策略 | 无 |
| `lang.api` | 前端输入输出与诊断值对象 | 解析/检查实现 | `shared` |
| `lang.token` | Token 与 TokenType 定义 | 字符扫描 | `shared` |
| `lang.lexer` | 字符流到 Token | 语法树、类型判断 | `lang.token` |
| `lang.ast` | 语法树节点与访问者 | 解析、类型检查 | `lang.token` |
| `lang.parser` | Token 到 AST | 语义检查 | `lang.ast`, `lang.token` |
| `lang.type` | 类型定义、类型注册表、提升规则 | 表达式求值 | 无业务层依赖 |
| `lang.sema` | 名字解析、类型检查、访问控制、return 检查 | AST 改写、代码生成 | `lang.ast`, `lang.type`, `lang.api` |

### 4.2 编译与运行时

| 目录 | 只负责 | 不负责 | 主要依赖 |
|---|---|---|---|
| `compiler.api` | 编译器端口与请求/结果对象 | 具体实现 | `lang.api`, `bytecode` |
| `compiler.image` | 生成中的类/方法中间镜像 | 最终二进制写出 | `lang.ast`, `lang.type` |
| `compiler.codegen` | AST 到指令序列 | 文件格式、VM 执行 | `bytecode`, `compiler.image` |
| `runtime.api` | VM 端口、输出端口、GC 根端口 | 具体 VM | `shared` |
| `runtime.classfile` | 加载 `.zbc` 为运行时类元数据 | 解释执行 | `bytecode` |
| `runtime.vm` | 栈帧、堆、对象、值表示、指令调度 | SQL、源码解析 | `runtime.api`, `runtime.classfile` |
| `runtime.instr` | 每条/每组指令的执行逻辑 | 调度和帧管理 | `runtime.vm` |
| `runtime.gc` | 根集管理、标记清除、统计 | 对象创建业务 | `runtime.vm` |
| `runtime.natives` | 内建函数实现与注册 | 用户方法调用 | `runtime.api` |

### 4.3 引擎、SQL 与存储

| 目录 | 只负责 | 不负责 | 主要依赖 |
|---|---|---|---|
| `engine.api` | 宿主可见 API | CLI、REPL | `lang.api`, `runtime.api` |
| `engine.loader` | 文件/目录到 Source | 类型检查 | `lang.api` |
| `engine.program` | 多 Source 组合为 ProgramImage | 解释执行 | `lang.api`, `lang.sema`, `compiler.image` |
| `engine.rt` | 源码运行时的类表与全局环境 | AST 求值细节 | `runtime.vm` |
| `engine.interp` | AST 求值与控制流 | 热重载策略 | `engine.rt`, `runtime.api` |
| `engine.hotswap` | 整程序版本替换与失败回退 | SQL 迁移 | `engine.api`, `engine.program` |
| `sql.api` | SQL 命令端口和结果对象 | SQL 语法 | `store.api` |
| `sql.lexer/parser` | SQL 文本到 Command AST | 校验和执行 | `sql.ast` |
| `sql.validate` | 类型、schema、方法源码校验 | 修改状态 | `lang.sema`, `store.api` |
| `sql.plan` | 生成迁移/查询计划 | 执行计划 | `sql.ast`, `store.api` |
| `sql.execute` | DDL 执行 | DML 细节 | `sql.plan`, `store.api` |
| `sql.dml` | 对象增删查改 | 类定义修改 | `store.api`, `runtime.api` |
| `sql.tx` | 事务工作副本与提交/回滚 | 日志落盘 | `store.api` |
| `console.repl` | 输入循环与多行累积 | SQL 语义 | `sql.api` |
| `console.command` | 元命令，如 `help/exit` | SQL 命令 | `console.api` 风格接口 |
| `console.format` | 结果表格与诊断渲染 | 执行命令 | `sql.api`, `lang.api` |
| `store.api` | 存储端口与事务边界 | 文件实现 | `runtime.api` |
| `store.fs` | 文件原子写、目录布局、fsync | schema 语义 | `shared` |
| `store.catalog` | 类定义读写与版本 | 对象数据 | `bytecode`, `lang.type` |
| `store.object` | 对象记录、oid 索引、引用图 | 命令日志 | `runtime.vm` |
| `store.log` | WAL 写入、读取、重放 | schema 迁移 | `store.api` |
| `store.snapshot` | 快照读写 | 命令日志 | `store.api` |
| `store.migrate` | 字段/类型/方法迁移策略 | SQL 解析 | `store.catalog`, `lang.type` |

---

## 5. 依赖矩阵

### 5.1 允许依赖

```text
bootstrap
  → console
  → engine.api
  → sql.api
  → runtime.api

console
  → sql.api
  → lang.api
  → shared

sql
  → lang.api
  → lang.type
  → lang.sema
  → store.api
  → runtime.api
  → shared

engine
  → lang.api
  → lang.ast
  → lang.sema
  → compiler.image
  → bytecode
  → runtime.api
  → runtime.vm

compiler
  → lang.api
  → lang.ast
  → lang.type
  → bytecode
  → shared

runtime
  → bytecode
  → runtime.api
  → shared

store
  → bytecode
  → lang.type
  → runtime.api
  → runtime.classfile
  → shared

lang
  → lang.*
  → shared

bytecode
  → 无业务依赖
```

### 5.2 禁止依赖

```text
lang       → runtime / compiler / engine / sql / store
bytecode   → lang / compiler / runtime / engine / sql / store
runtime    → compiler / engine / sql / console / store
compiler   → runtime / engine / sql / console / store
sql        → compiler / console / bootstrap
store      → sql / console / bootstrap
engine     → sql / console / bootstrap
shared     → 任何业务包
```

### 5.3 允许例外

只有 `bootstrap` 可以组合所有模块。除此之外，任何“我只需要一个小工具类”的跨层依赖都视为设计错误。

---

## 6. 核心端口设计

以下接口是重构后的稳定边界。先定义接口，再迁移实现。

### 6.1 语言前端

```java
public interface Frontend {
    FrontendResult analyze(Source source);
}

public interface Source {
    String name();
    String text();
    Position positionOf(int offset);
}

public final class Diagnostic {
    Severity severity();
    Position position();
    String code();
    String message();
}
```

### 6.2 编译器

```java
public interface Compiler {
    CompileResult compile(CompileRequest request);
}

public final class CompileRequest {
    ProgramImage program();
    ZbcVersion version();
}
```

### 6.3 运行时

```java
public interface Vm {
    RuntimeValue call(MethodRef ref, List<RuntimeValue> args);
}

public interface OutputSink {
    void println(String line);
}

public interface RootProvider {
    void collectRoots(Consumer<Object> visitor);
}
```

### 6.4 引擎

```java
public interface ZEngine {
    LoadResult load(Path sourceOrDir);
    void runMain();
    Object invoke(String name, List<Object> args);
    LoadResult reload();
}
```

### 6.5 SQL 与存储

```java
public interface SqlEngine {
    SqlResult execute(String command);
}

public interface StoreTx {
    Catalog catalog();
    ObjectStore objects();
    void commit();
    void rollback();
}

public interface MigrationStrategy {
    boolean supports(SchemaChange change);
    void apply(StoreTx tx, ClassVersion from, ClassVersion to);
}

public interface CommandHandler {
    boolean supports(CommandNode node);
    SqlResult execute(CommandNode node, StoreTx tx);
}
```

---

## 7. 功能到目录映射

| 新增/修改功能 | 主目录 | 辅助目录 | 必须补的测试 |
|---|---|---|---|
| 新增关键字 | `lang.token`, `lang.lexer` | `docs`, Z2 spec | `LexerTest` |
| 新增八类型字面量 | `lang.token`, `lang.lexer` | `lang.type` | `LexerTest`, `TypeTest` |
| 新增 AST 节点 | `lang.ast` | visitor 全部实现 | `ParserTest` |
| 新增语句 | `lang.parser`, `lang.sema` | `compiler.codegen`, `engine.interp` | Parser + Sema + Golden |
| 新增运算符 | `lang.lexer`, `lang.parser` | `lang.sema`, `bytecode`, `runtime.instr` | 全链路测试 |
| 新增指令 | `bytecode` | `compiler.codegen`, `runtime.instr` | CodegenTest + VmTest |
| 新增 native | `runtime.natives` | `NativeRegistry`、对应宿主服务（如 `FsService`/`CodecService`/`NetService`） | VmTest + 授权边界测试 |
| 标准库新增包/类 | `stdlib/std/<pkg>/<Class>.z` | `stdlib/build.sh`、`stdlib/zlib.json`、`stdlib/tests/*.z` | Z 源码测试 + 双模式一致性 |
| 宿主能力授权 | `runtime` 服务类 + `NativeRegistry` | `engine.EngineKernel`/`ZEngine`、各 CLI `Main` | 未授权拒绝 + 越界拒绝测试 |
| 语法糖降级 | `lang.parser` | `lang.sema`、`compiler.Compiler` | Parser + Sema + 双模式一致性 |
| 新增 SQL 命令 | `sql.ast`, `sql.parser` | `sql.validate`, `sql.execute/dml`, `console.format` | SqlParserTest + SqlExecutorTest |
| 新增 schema 迁移 | `store.migrate` | `sql.validate`, `store.catalog` | MigrationTest |
| 新增持久化格式 | `bytecode` 或 `store.fs` | 对应 codec | 兼容测试 |
| 新增宿主输出格式 | `console.format` | `engine.api` | RendererTest |

---

## 8. 关键数据流

### 8.1 编译路径

```text
Source
 → Lexer
 → Parser
 → TypeChecker
 → ProgramImage
 → CodeGenerator
 → ZbcWriter
 → .zbc
 → ClassLoaderV2
 → VM
 → OutputSink
```

### 8.2 源码直跑路径

```text
Source(s)
 → DirectoryLoader
 → Parser
 → TypeChecker
 → ProgramImage
 → SourceRuntime
 → AstInterpreter
 → OutputSink
```

### 8.3 SQL 命令路径

```text
SQL text
 → SqlLexer
 → SqlParser
 → CommandNode
 → SqlValidator
 → CommandPlan
 → StoreTx 工作副本
 → CommandExecutor / DmlExecutor
 → CommandLogWriter
 → Install
 → ResultRenderer
```

### 8.4 热重载路径

```text
Source(s) 变化
 → ProgramBuilder
 → FrontendResult
 → 成功：new SourceRuntime → new Interpreter → 原子 install
 → 失败：保留旧 ProgramHandle + 返回诊断
```

### 8.5 SQL 实时改 schema 路径

```text
ALTER CLASS
 → MethodSourceValidator（若含方法）
 → SchemaValidator
 → MigrationPlan
 → StoreTx 工作副本
 → MigrationStrategy.apply
 → 写 WAL
 → 原子替换 ClassVersion
 → ObjectStore 按新版本解释
```

---

## 9. 扩展点

### 9.1 扩展新类型

1. `lang.token/TokenType` 加 token。
2. `lang.type/TypeRegistry` 注册类型与零值。
3. `lang.type/TypeOps` 定义提升/转换。
4. `bytecode/ConstantTag` 加常量标签。
5. `runtime.vm/Value` 加表示。
6. `runtime.instr/ConversionHandlers` 加转换。
7. `sql` 类型映射表同步。
8. 测试：Lexer、Type、Codegen、VM、SQL 各一层。

### 9.2 扩展新指令

1. `bytecode/Opcode` 定义。
2. `bytecode/ZbcWriter/ZbcReader` 支持。
3. `compiler.codegen` 生成。
4. `runtime.instr` 注册 handler。
5. 老版本 `.zbc` 加载器保持只读兼容。

### 9.3 扩展新 SQL 命令

1. `sql.ast` 增加 CommandNode 子类。
2. `sql.parser` 增加解析分支。
3. `sql.validate` 增加校验器。
4. `sql.plan` 增加计划类型。
5. `sql.execute` 或 `sql.dml` 增加 handler。
6. `console.format` 增加结果格式。
7. `store.log` 增加重放支持。

### 9.4 扩展新存储后端

实现 `store.api` 的四个端口：

```text
Catalog / ObjectStore / CommandLog / SnapshotStore
```

`bootstrap` 决定用 `FileSystemStore` 还是 `InMemoryStore`。业务层不得感知具体实现。

### 9.5 扩展 AI 集成

AI 宿主只依赖：

```text
engine.api.ZEngine
sql.api.SqlEngine
lang.api.Diagnostic
console.format.ResultRenderer
```

不得直接 new 内部解析器或 VM。

---

## 10. 分阶段重构计划

### P0：冻结基线

- 记录当前 `./mvnw clean verify` 通过状态。
- 保留 v1 golden 与动态渲染 demo。
- 不修改语义。

退出条件：当前测试全绿，输出可复现。

### P1：建立契约层

- 新建所有 `api/` 接口。
- 新建 `docs/ARCHITECTURE.md`、`docs/AI-USAGE.md`、`AGENTS.md`。
- 现有实现先不改行为。

退出条件：编译通过，测试全绿，接口清单评审完成。

### P2：机械迁移目录

- 按目标树移动文件。
- 只改 package/import/class 引用。
- 不改任何算法和输出。

退出条件：golden 与双模式测试逐字节一致。

### P3：抽取端口与组合根

- `Launcher` 只保留 `main`，调用 `bootstrap.ModeRouter`。
- 用构造器注入替换跨模块直接 `new`。
- 引入 `OutputSink`、`RootProvider`、`Frontend` 等端口。

退出条件：没有禁止依赖；新增端口单测通过。

### P4：Z2 前端

- 八类型、Java 风格类、构造器、控制流。
- v1 兼容语法。

退出条件：`examples/v2` 增加并通过 Parser/Sema 测试。

### P5：字节码与 VM

- `.zbc` v2。
- 类型化指令、转换、long/double 双槽。
- v1 `.zbc` 继续加载。

退出条件：v2 示例双模式一致。

### P6：引擎与热重载

- ProgramImage 统一编译和直跑。
- ReloadCoordinator 原子替换。

退出条件：动态渲染 demo + 热重载测试通过。

### P7：SQL 与存储

- `z.store`：目录、catalog、object、log、snapshot。
- `z.sql`：DDL/DML/CALL/事务。
- `z.console`：REPL 与渲染。

退出条件：SQL CRUD、失败不落盘、重启恢复、schema 迁移测试通过。

### P8：收尾

- README 更新。
- 旧包路径清理。
- 示例分层：`examples/v1`、`examples/v2`、`examples/sql`。
- 删除临时桥接代码。

退出条件：`./mvnw clean verify` 全绿，四个原入口 + SQL 入口可运行。

---

## 11. 扩展检查清单

提交任何功能前逐项检查：

- [ ] 改动是否落在目标目录？
- [ ] 是否只改了一个主要功能边界？
- [ ] 是否通过 `api/` 而不是直接访问实现？
- [ ] 是否引入禁止依赖？
- [ ] 是否补了同目录测试？
- [ ] 是否保持 v1 golden 通过？
- [ ] 是否更新了相关文档/spec？
- [ ] 是否没有修改测试期望值来掩盖回归？
- [ ] 是否存在异常被静默吞掉？
- [ ] 是否保证失败路径不写持久化数据？

---

## 12. 与 Z2 规格的关系

`spec/Z2-Java-SQL-Design.md` 定义**语言与 SQL 是什么**。  
本文定义**代码应该放在哪里、谁可以调用谁、怎样扩展不会腐化**。

实现顺序必须是：

```text
规格契约 → 接口契约 → 单元测试 → 实现 → 端到端验证 → 文档更新
```

不允许反过来“先写实现再补规格”。这正是后续 AI 协作的基础。
