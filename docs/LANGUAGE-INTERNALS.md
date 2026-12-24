# Z 语言能力与实现原理完整文档

> 本文从源码出发，完整说明 Z 语言的能力边界、执行流程、词法与语法分析、AST 结构、语义检查、AST 解释原理、字节码与虚拟机、SQL 实时修改、多线程与锁、垃圾回收、标准库与宿主集成。
>
> 所有数字与实现细节均对应当前仓库：`zlang-core`、`zlang-web`、`stdlib`（212 个 Z 源码类）、ZBC3 v9、`z.stdlib 3.5.0`。

---

## 目录

1. [项目定位与能力全景](#1-项目定位与能力全景)
2. [整体架构：三条执行路径与共享内核](#2-整体架构三条执行路径与共享内核)
3. [端到端流程](#3-端到端流程)
4. [词法分析：字符流到 Token](#4-词法分析字符流到-token)
5. [语法分析：递归下降与全部文法](#5-语法分析递归下降与全部文法)
6. [AST 节点全集](#6-ast-节点全集)
7. [语法降级 Desugar](#7-语法降级-desugar)
8. [语义分析 Sema](#8-语义分析-sema)
9. [AST 解释原理](#9-ast-解释原理)
10. [编译器、ZBC3 v9 与字节码 VM](#10-编译器zbc3-v9-与字节码-vm)
11. [SQL 实时修改原理](#11-sql-实时修改原理)
12. [多线程与锁的执行机制](#12-多线程与锁的执行机制)
13. [对象堆与垃圾回收](#13-对象堆与垃圾回收)
14. [标准库、宿主 API 与安全边界](#14-标准库宿主-api-与安全边界)
15. [源码速查表](#15-源码速查表)
16. [统一交互 shell 原理](#16-统一交互-shell-原理)

---

## 1. 项目定位与能力全景

Z 是一门用 Java 8 编写的静态类型语言与嵌入式运行环境。核心特征是**同一套 AST、类型系统与对象堆同时支撑源码直跑、字节码执行与 SQL 热更新**：程序在运行期间可以像操作数据库一样新增类、增删字段与方法、修改对象数据，改动立即生效，无需重启或重新构建。

### 1.1 语言能力

| 类别 | 已实现能力 |
|---|---|
| 基础类型 | `byte`、`short`、`int`、`long`、`float`、`double`、`char`、`boolean` 共 8 种，外加内置 `String`、`void` 与数组 |
| 字面量 | 十进制 / 二进制 `0b` / 八进制 `0` / 十六进制 `0x` 整数、数字下划线、浮点、`char`、字符串转义、`null`/`true`/`false` |
| 类型声明 | `class`、`interface`、`enum`、`@interface` 注解、泛型类 / 泛型方法 / 有界泛型 / 通配符 / diamond `<>`、`extends`、`implements` |
| 类成员 | 字段（含 `static`/`final`/`volatile`/`transient`）、方法（含重载、重写、`default`/`static` 接口方法、`throws`、`abstract`）、构造器（`this(...)`/`super(...)`）、静态初始化块 |
| 嵌套与匿名 | 嵌套类 / 接口 / 枚举 / 注解、非静态成员类隐式持有外部实例、匿名类 `new Target(args) { ... }`，支持同嵌套类私有访问 |
| 控制流 | `if/else`、`while`、`for`、`do/while`、`for-each`、`switch/case/default`、`break`、`continue`、`return`、`try/catch(多捕获)/finally`、`throw`、`assert`、`synchronized` |
| Java 8 特性 | Lambda（表达式体 / 块体 / 捕获局部变量）、方法引用 `::`、函数式接口、`Stream`、varargs、静态导入、`try-with-resources` |
| 异常 | 完整异常继承体系，`RuntimeException`/`Error` 不强制，`Exception` 及其子类由 Sema 编译期强制检查（含跨 `.zbc` 的 `throwsTypes` 校验） |
| 元注解 | `@Target`、`@Retention`、`@Documented`、`@Inherited`、`@Repeatable`，`SOURCE` 级注解不写入字节码与运行期 |
| 兼容语法 | 历史 v1 语法（`var`/`fn`/`print`）解析到同一 AST |

### 1.2 数据与工程能力

- **SQL 数据平面**：`CREATE/ALTER/DROP CLASS`、`DESCRIBE`、`SHOW CLASSES/COMMANDS/STATUS`、`INSERT`、`SELECT`、`UPDATE`、`DELETE`、`CALL`、`RUN CLASS/RUN SOURCE`、`BEGIN/COMMIT/ROLLBACK/CHECKPOINT`；支持字段类型迁移、WAL 日志与快照恢复。
- **统一数据引擎**：`ZdbDataEngine` 同时承载对象数据面板与内存关系表。
- **标准库**：212 个 Z 源码类，覆盖 `std.lang`、`std.util`（含 Java 8 全部 43 个函数式接口）、`std.time`（Java 8 日期时间体系）、`std.io`、`std.net`、`std.codec`、`std.regex`、`std.json`、`std.concurrent`（12 个类）、`std.reflect`、`std.test`、`std.log`、`std.math`、`std.text`、`std.annotation`。
- **宿主集成**：`ZEngine`、`ZHost`、`EngineKernel`、`ZdbDataEngine`，Java 宿主可加载 `.z` 源码、`.zbc` 类库与内嵌标准库。
- **Web 演示台**：`zlang-web`（Spring Boot 2.7.18）提供 REST API、源码树、SQL 控制台与对象关系图。
- **独立类库格式**：ZBC3 v9，按类产出 `.zbc`，`Sema` 直接从签名加载符号表，调用方不需要库源码。

### 1.3 验证基线

| 项目 | 数值 |
|---|---|
| JUnit 测试 | 185（184 通过 / 1 跳过） |
| Z 源码级标准库测试 | 61 通过 / 0 失败 |
| Golden 测试 | 7 通过 / 0 失败 |
| 编译产物 | Java 8 class 主版本 52，`--release 8` 全量编译 0 错误 |

---

## 2. 整体架构：三条执行路径与共享内核

```mermaid
flowchart TB
    subgraph Entry["入口层"]
        CLI["z.Launcher / z.compiler.Main / z.vm.Main / z.sql.Main"]
        Host["z.engine.ZEngine / z.host.ZHost"]
        Web["zlang-web REST + HTML/JS"]
        Sql["z.sql.Main / SQL 控制台"]
    end

    subgraph Frontend["共享前端（z.lang）"]
        Lex["Lexer 词法"]
        Par["Parser 递归下降"]
        Des["Desugar 降级"]
        Sem["Sema 语义与类型"]
    end

    subgraph Backends["共享后端"]
        Int["Interpreter AST 解释"]
        Com["Compiler → ZBC3 v9"]
        Vm["Vm 栈帧执行"]
        SqE["SqlEngine → ClassDef 渲染源码"]
    end

    subgraph Runtime["共享运行时（z.runtime）"]
        OT["ObjectTable / OID"]
        Heap["ObjectHeap / GC"]
        SS["StaticStore"]
        Mon["Monitors / ExecutionGate"]
        Nat["NativeRegistry + ZThreads"]
        Ann["AnnotationStore"]
    end

    CLI --> Lex
    Host --> Lex
    Web --> Host
    Sql --> SqE
    SqE -->|"渲染为 Z 源码"| Lex
    Lex --> Par --> Des --> Sem
    Sem --> Int
    Sem --> Com --> Vm
    Int --> Runtime
    Vm --> Runtime
    SqE --> Runtime
```

**核心不变量**：三条路径共用 `Parser + Sema` 与同一套运行时对象表。SQL 创建的类不是"另一种类"，而是把 `ClassDef` 渲染成 Z 源码后交给同一个 `Parser + Sema`，因此语言规则与 SQL 规则不可能漂移。

三条路径：

| 路径 | 链路 | 特点 |
|---|---|---|
| 源码直跑 | `.z` → `Lexer` → `Parser` → `Desugar.before` → `Sema`（含 `Desugar.after`）→ `Interpreter.exec` | 无编译产物，改完源码重新加载即可 |
| 编译执行 | 同上前端 → `Compiler` → `Bytecode` → `Zbc3.write` → `Vm.run` | 产出独立 `.zbc`，可脱离源码分发 |
| SQL 热更新 | SQL 文本 → `SqlParser` → `SqlAst.Command` → `SqlEngine` 渲染 Z 源码 → 同一 `Parser + Sema` → `Interpreter` 校验并落盘 | 运行中改类/改对象，WAL + 快照持久化 |

---

## 3. 端到端流程

### 3.1 源码加载流程（`EngineKernel.installLocked`）

1. **解析**：逐个源码文件调用 `Parser.parse(text)`，合并 `classes`、`functions`、`externs`、`imports`、`packageName`。
2. **展开星号导入**：对 `import pkg.*`，从 `ZbcLibrary` 的类清单中展开为具体全限定名。
3. **语义检查**：`Sema.check(merged, libs.signatures(), NativeRegistry.standard())`，其中 `libs.signatures()` 是从 `.zbc` 还原出的 `Ast.ClassDecl` 签名集合。
4. **装配运行时**：创建 `ObjectHeap`、`StaticStore`、`AnnotationStore`、`LibraryBridge`、`ZThreads`、`NativeRegistry`（注入线程能力、注解表、类型字段表、方法名表）。
5. **执行入口**：`ZEngine.runMain()` 或 `ZEngine.invoke(name, args...)` 在 `ExecutionGate.read` 保护下调用 `Interpreter`。

### 3.2 双模式一致性

`Interpreter` 与 `Vm` 使用同一份 `Ast.Program`、`ObjectTable`、`ObjectHeap`、`StaticStore`、`Monitors`、`NativeRegistry`。双模式测试逐字比对两种执行的输出（含 GC、异常、Lambda、字符串、集合与并发场景），确保语义不漂移。

---

## 4. 词法分析：字符流到 Token

`z/lang/Lexer.java` + `z/lang/TokenType.java`。`TokenType` 共 **111 个枚举值**，由三张静态表驱动切词：

| 表 | 用途 | 示例 |
|---|---|---|
| `SINGLE_OPS` | 单字符运算符与分隔符 | `+ - * / % < > ! & | ^ = ( ) { } [ ] ; , . ? : @` |
| `TWO_OPS` | 双字符运算符 | `->`、`::`、`==`、`!=`、`<=`、`>=`、`&&`、`||`、`<<`、`>>`、全部复合赋值、`++`、`--`、`>>>=` 等多字符处理 |
| `KEYWORDS` | 关键字 | `class interface enum switch case default extends implements extern try catch finally synchronized throw throws new this super null true false if else while for do break continue return print byte short int long float double char boolean void var fn public private protected static final abstract volatile transient assert instanceof package import` |

词法特性：

- 标识符支持 Unicode 字母、数字、下划线与 `$`；
- 整数字面量支持 `0b`（二进制）、`0`（八进制）、`0x`（十六进制）与数字间下划线，按数值范围自动区分 `INT_LIT` / `LONG_LIT`；
- 浮点字面量区分 `FLOAT_LIT` / `DOUBLE_LIT`；字符与字符串支持标准转义序列；
- 注释支持 `//` 与 `/* ... */`；
- 关键字符号 `@` 用于注解，`->` 用于 Lambda，`::` 用于方法引用，`...` 用于 varargs。

输出为 `List<Token>`，每个 `Token` 携带 `type`、`text`、`line`、`column`，供 Parser 构造带位置信息的诊断。

---

## 5. 语法分析：递归下降与全部文法

`z/lang/Parser.java`（约 1400 行）是纯递归下降 + 优先级爬升解析器，不使用生成工具。

### 5.1 顶层文法

```text
Program        := Package? Import* ExternDecl* (ClassDecl | FunctionDecl)*
Package        := 'package' QualifiedName ';'
Import         := 'import' QualifiedName ('.' '*')? ';'
ExternDecl     := 'extern' Type QualifiedName '(' ParamList? ')' ';'
ClassDecl      := Modifiers ('class' | 'interface' | 'enum' | '@interface') IDENT
                  TypeParams? ('extends' Type)? ('implements' TypeList)? '{' Member* '}'
Member         := FieldDecl | ConstructorDecl | MethodDecl | NestedClassDecl | StaticInit
MethodDecl     := Modifiers TypeParams? Type IDENT '(' ParamList? ')' ('throws' TypeList)? (Block | ';')
ConstructorDecl:= Modifiers IDENT '(' ParamList? ')' ('throws' TypeList)? Block
Param          := Modifiers Type '...'? IDENT
```

`parseClass` 同时处理嵌套声明：在类体内遇到 `class`/`interface`/`enum`/`@interface` 时以 `Outer.Inner` 全名递归调用自身，并标记 `isStaticNested`。`parseAnnotationDecl` 与 `parseEnum` 是专用入口。

### 5.2 语句文法

`parseStatement()` 支持以下全部语句，对应 `Ast.Stmt` 的 19 个子类：

| 语句 | AST 节点 | 说明 |
|---|---|---|
| `{ ... }` | `Block` | 创建子作用域 |
| `Type x = expr, y = expr;` | `VarDecl` | 局部变量声明，支持 `var` 类型推断 |
| `expr;` | `ExprStmt` | 表达式语句 |
| `if (c) s else s` | `If` | 条件分支 |
| `while (c) s` | `While` | 前测循环 |
| `for (init; cond; update) s` | `For` | 三段循环 |
| `do s while (c);` | `DoWhile` | 后测循环 |
| `for (Type x : iterable) s` | `ForEach` | 增强循环，支持数组与 `Iterable` |
| `switch (e) { case ...: ... }` | `Switch`（解析期降级为 `If` 链 + 合成 temp 变量） | 支持 `case` 穿透、`default`、字符串/枚举/整数标签 |
| `break` / `continue` | `Break` / `Continue` | 循环控制 |
| `return expr?;` | `Return` | 方法返回 |
| `try (...) ... catch (A | B e) ... finally ...` | `Try` / `Catch` | 多捕获、try-with-resources、finally |
| `throw expr;` | `Throw` | 抛出异常 |
| `assert cond : msg?;` | `Assert` | 由 `z.assertions` 或 `-Dz.assertions=true` 控制开关 |
| `synchronized (lock) { ... }` | `Synchronized` | 对象监视器 |
| `super(args);` | `SuperCall` | 父类构造器调用 |
| `this(args);` | `ThisCall` | 本类构造器调用 |

### 5.3 表达式文法与优先级

```text
Expression := Assign | Ternary
Assign     := Ternary (('=' | '+=' | '-=' | '*=' | '/=' | '%=' | '&=' | '|=' | '^=' | '<<=' | '>>=' | '>>>=') Assign)?
Ternary    := Binary ('?' Expression ':' Ternary)?
Binary     := parseBinary(minPrec)    // 优先级爬升，1 最低 10 最高
Unary      := ('+' | '-' | '!' | '~' | '++' | '--' | '(' Type ')' ) Unary | Postfix
Lambda     := (IDENT | '(' ParamList? ')') '->' (Expression | Block)
Postfix    := Primary ('.' IDENT | '(' Args ')' | '[' Expr ']' | '++' | '--' | '::' IDENT)*
Primary    := Literal | IDENT | 'this' | 'super' | '(' Expression ')' | NewExpr | ArrayNew | ArrayInit | Type '.' 'class'
```

`precedence()` 表（`Parser.java:935`）：

| 优先级 | 运算符 |
|---|---|
| 1 | `\|\|` |
| 2 | `&&` |
| 3 | `\|` |
| 4 | `^` |
| 5 | `&` |
| 6 | `==`、`!=` |
| 7 | `<`、`<=`、`>`、`>=`、`instanceof` |
| 8 | `<<`、`>>`、`>>>` |
| 9 | `+`、`-` |
| 10 | `*`、`/`、`%` |

赋值右结合；`?:` 在 `parseTernary` 内单独处理。

**解析期特殊降级**：

- `instanceof`：`parseBinary` 在遇到 `INSTANCEOF` 时直接改写为原生调用 `object.instanceOf(left, "TypeName")`（`Parser.java:958`），VM 与解释器无需单独指令。
- `switch`：`parseSwitch` 生成比较链与临时变量，避免字节码层引入 tableswitch。
- `new Target(args) { ... }`：`parseNewExpr` + `parseAnonymousBody` 把匿名体包装成临时类源码再递归解析，并标记 `isAnonymous = true`。
- `outer.new Inner(args)`：`Ast.New.enclosingInstance` 记录外部实例，交由 `Desugar` 注入 `this$0`。

---

## 6. AST 节点全集

`z/lang/ast/Ast.java` 共 **46 个静态内部类**，分四组：

### 6.1 顶层与声明（8 个）

| 节点 | 职责 |
|---|---|
| `Program` | `packageName`、`imports`、`classes`、`functions`、`externs` |
| `Annotation` | 注解名与键值对，数组元素以 `ZType.STRING` 占位并按形状校验 |
| `ExternDecl` | 原生函数声明（签名 + 白名单校验） |
| `ClassDecl` | 类名、限定名、修饰符、类型参数与上界、父类、接口、字段、方法、构造器、嵌套类、`isInterface`/`isAnnotation`/`isEnum`/`isStaticNested`/`isAnonymous` |
| `FieldDecl` | 类型、名称、初值、`isStatic`/`isFinal`/`isVolatile`/`isTransient`、注解 |
| `Param` | 类型、名称、`isVarargs`、注解 |
| `MethodDecl` | 返回类型、参数、类型参数、`throwsTypes`、`body`、`isDefault`/`isAbstract`/`isStatic`/`isExtern`、注解 |
| `ConstructorDecl` | 参数、`throwsTypes`、体、注解 |

### 6.2 语句（19 个，均继承 `Ast.Stmt`）

`Block`、`VarDecl`、`ExprStmt`、`If`、`While`、`For`、`DoWhile`、`Break`、`Continue`、`Return`、`Catch`、`Assert`、`Try`、`Throw`、`Synchronized`、`SuperCall`、`ThisCall`、`ForEach`，以及抽象基类 `Stmt`。

`Catch` 持有 `List<String> types` 与 `commonCatchType`，支撑 multi-catch。

### 6.3 表达式（19 个，均继承 `Ast.Expr`）

`Literal`、`Var`、`This`、`Super`、`Binary`、`Unary`、`Assign`、`Call`、`FieldAccess`、`New`、`Cast`、`Ternary`、`Postfix`、`ArrayNew`、`ArrayInit`、`Index`、`ArrayLength`、`Lambda`，以及抽象基类 `Expr`。

其中：
- `Var` / `Call` 携带 `staticImportOwner`（静态导入解析结果）；
- `Call` 携带 `varargsPack`、`varargsElemType`、`varargsFixed`（varargs 打包决策，解释器与编译器共享）；
- `New` 携带 `className`、`enclosingInstance`、`anonymousBody` 与泛型实参；
- `Lambda` 携带参数、体、捕获变量与目标函数式接口签名。

### 6.4 类型系统

`ZType` 独立于 AST，含 `Kind`（`PRIMITIVE`、`REF`、`ARRAY`、`VOID`、`WILDCARD`、`TYPE_VAR`）、`typeArgs`、`bounds` 与 `rename()` 方法；`Generics` 提供 `erase`、`substitute`、`isTypeVariable`。

---

## 7. 语法降级 Desugar

`z/lang/Desugar.java` + `z/lang/AstRewriter.java`，分为两阶段，解释器和 VM 共享降级后的 AST，保证双模式一致。

### 7.1 `Desugar.before(Parser 后)`

1. **展平嵌套类**：`flatten()` 把 `Outer.Inner` 提升为顶层类 `Outer.Inner`，记录 `nestedOwner` 与 `nestedStatic`。接口、注解、枚举的嵌套成员隐式 static。
2. **短名展开**：在类体与函数体中把内部类的短名引用改写为全限定名，同时用 `ZType.rename()` 保留泛型实参。
3. **非静态成员类**：注入 `this$0` 外部实例字段与构造器首参；对外围实例成员的未限定引用改写为 `this$0.member`。
4. **匿名类**：生成 `Outer$1`、`Outer$2` 等合成类，捕获可见局部变量并注入构造器参数；区分 `declaredHere()` 与 `locallyDeclared()`，避免遮蔽本地参数。
5. **顶层函数**：同样执行 `processFunction(...)`，确保函数中的 `outer.new Inner(...)` 与匿名类也被降级。

### 7.2 `Desugar.after(Sema 注册类后)`

此时类继承关系已建立：

1. 确定匿名类目标是接口还是父类；
2. 目标是父类且存在 `superArgs` 时注入 `Ast.SuperCall`（接口目标不注入）；
3. 将匿名体中对外围成员的未限定引用改写为 `this$0.member`；
4. Sema 随后刷新 `parentMap`，供类型检查与重写校验使用。

`Sema.sameNest(a, b)` 允许外层类与任意层级内部类/匿名类互访私有成员，兼容 `$` 合成类名（比较前将 `$` 替换为 `.`）。

---

## 8. 语义分析 Sema

`z/lang/Sema.java`（约 2141 行）是类型与符号检查中心。

### 8.1 符号表与类型检查

- **类注册**：注册全限定名、短名、父链、接口、字段、方法、构造器；从 `ZbcLibrary.signatures()` 合并外部类签名；内置 `String` 与注解类型。
- **类型解析**：`resolve()` 按当前包、显式导入、星号导入、全限定名顺序查找；`parentMap` 记录直接父类型。
- **方法解析**：`typeCall()` 按实参类型匹配重载，处理自动装箱/拆箱、向上转型、泛型替换（`Sema.lastReceiverSubst` 与 `substitute()`）、通配符接收者捕获转换；`thisType(owner)` 让泛型类的 `this` 保留类型实参。
- **函数式接口**：`functionalMethod(target)` 沿接口继承链传播类型实参替换，收集非静态、非默认、非 extern 且无方法体的抽象方法，恰有一个时方可作为 Lambda 目标；`resolveLambda()` 结合类级与方法级类型变量做替换与 SAM 擦除。
- **重写约束**：参数签名一致、返回类型协变、可见性不得收窄、受检异常不得放宽。
- **私有访问**：字段/方法属于当前类或 `sameNest()` 为真时允许。

### 8.2 受检异常流分析

`thrownFrames`（`Deque<Set<String>>`）维护当前可抛出的受检异常集合：

- `throw new IOException(...)` → `noteThrownType()`；
- 调用带 `throws` 的方法/构造器 → `noteThrows()`；
- `try/catch` → 弹出帧、按捕获类型移除、合并未捕获部分回上层；
- 方法/构造器出口 → `verifyCheckedThrows()` 校验所有剩余受检异常是否已在 `throws` 中声明；
- `isCheckedException(full)`：`RuntimeException` 与 `Error` 子树不强制，其余 `Exception`/`Throwable` 子类强制；
- 跨 `.zbc` 依赖 ZBC3 v9 持久化的 `throwsTypes` 恢复签名。

### 8.3 注解校验

注解元素按值形状校验（`isAnnotationStringValue()`），支持 String、引用标量与数组，避免枚举常量数组误报；`@Retention("SOURCE")` 注解不写入 `.zbc` 与运行期 `AnnotationStore`。

---

## 9. AST 解释原理

`z/runtime/Interpreter.java` 是源码直跑的执行器。核心是两个互相递归的方法：

```text
exec(Ast.Stmt stmt, Env env)  → 执行语句
eval(Ast.Expr expr, Env env)  → 求值并返回运行时对象
```

### 9.1 作用域 `Env`

`Interpreter.Env`（`Interpreter.java:1188`）是链式作用域，持有 `values`（局部变量名 → 值）与 `types`（局部变量类型），并有父指针。`Block`、`For`、`ForEach`、`Try` 等创建子 `Env`；查找变量沿父链向上；字段访问则需 `this` 或对象引用。

### 9.2 控制流信号

`Interpreter` 用专用异常实现非局部控制流：

| 信号 | 用途 |
|---|---|
| `ReturnSignal` | 从方法/构造函数返回，穿透 `finally` |
| `BreakSignal` | 跳出最近循环或 `switch` |
| `ContinueSignal` | 进入下次循环迭代 |
| `ZThrowSignal` | 抛出 Z 异常，由 `catch` 捕获或穿透 `finally` |

`exec(Try)` 用 `try/catch/finally` 保证所有信号路径下 `finally` 均执行；`exec(Synchronized)` 用 `try/finally` 保证 `Monitors.exit` 在异常、`return`、`break` 下都释放。

### 9.3 运行时值表示

| Z 类型 | Java 运行时表示 |
|---|---|
| 8 种基础类型 | 对应 Java 包装对象（`Byte`/`Short`/`Integer`/...） |
| `String` | `ZString` / `ZObject`，按内容驻留进 `ObjectTable` |
| 对象 | `ZObject`：`oid`、类名、字段 Map、绑定的 `monitor` |
| 数组 | `ZArray`：元素数组 + 绑定的 `monitor` |
| Lambda | `ZClosure`：捕获变量列表 + 函数体 + 目标 SAM |

### 9.4 调用与对象创建

`evalCall` 统一分派：

1. 实例方法（按接收者动态类型查找，接口与父类链上溯）；
2. 静态方法与 `static import` 导入的方法；
3. 接口 `default` 方法（沿继承链查找具体实现）；
4. 构造器与 `this(...)`/`super(...)`；
5. Lambda 闭包调用（`ZClosure`）；
6. `NativeRegistry` 白名单原生函数；
7. `.zbc` 库桥接 `LibraryBridge`（编译模式下由 VM 调用库方法）。

调用前按签名匹配重载，Sema 标注的 `varargsPack` 决定是否在解释器/编译器把末尾实参打包为数组。

`new` 经 `ObjectHeap.alloc` 分配 OID、按字段声明初始化默认值、执行实例字段初值，再沿 `this(...)`/`super(...)` 链执行构造器。

---

## 10. 编译器、ZBC3 v9 与字节码 VM

### 10.1 编译流程

`z/compiler/Compiler.java` 把同一棵 AST 编译为 `Bytecode.ClassCode`：

- 类型擦除（泛型参数擦除为上界或 `Object`），同时保留未擦除的 `genericReturnType`/`genericParamTypes` 供签名恢复；
- 注解元数据写入（过滤 `SOURCE` 级）；
- `throwsTypes` 写入方法、构造器与顶层函数；
- `isDefault` 标记接口默认方法；
- 捕获型 Lambda 通过 `CLOSURE` 指令 + `TAG_LIST` 操作数持久化捕获变量列表。

### 10.2 ZBC3 v9 二进制格式

`z/compiler/Zbc3.java`：`VERSION = 9`。magic + 版本 + 常量池 + 类/方法/字段签名 + 指令 + 异常表 + 注解 + 泛型签名 + `throwsTypes` + `isDefault`。

版本演进：

| 版本 | 新增能力 |
|---|---|
| v5 | abstract 与多构造器 |
| v6 | 类级/方法级泛型类型参数与上界 |
| v7 | 持久化未擦除的方法泛型签名 |
| v8 | 持久化接口 `default` 方法标记 |
| v9 | 持久化 `throwsTypes`；`TAG_LIST` 操作数支持捕获型 Lambda |

`Zbc3.signature(ClassCode)` 从 `.zbc` 还原完整 `Ast.ClassDecl`（含 `@interface` 元素方法、`throwsTypes`、构造器 `throwsTypes`），供无源码调用方做类型检查。`stdlib/zlib.json` 的 `minZbcVersion = 9`。

### 10.3 指令集

`Bytecode.Op` 共 **60 条指令**，分组如下：

| 组 | 指令 |
|---|---|
| 常量与局部 | `PUSH_CONST`、`LDC_STRING`、`LOAD`、`STORE`、`POP`、`DUP`、`DUP2`、`SWAP`、`NOP` |
| 字段与静态 | `LOAD_FIELD`、`STORE_FIELD`、`GET_STATIC`、`PUT_STATIC` |
| 算术与位 | `ADD`、`SUB`、`MUL`、`DIV`、`REM`、`NEG`、`BIT_NOT`、`BANG`、`BIT_AND`、`BIT_OR`、`BIT_XOR`、`SHL`、`SHR`、`USHR` |
| 比较 | `EQ`、`NE`、`LT`、`LE`、`GT`、`GE` |
| 跳转 | `JMP`、`JMP_IF_FALSE`、`JMP_IF_TRUE` |
| 调用与创建 | `CALL`、`CALL_VIRTUAL`、`CALL_STATIC`、`CALL_SUPER`、`INVOKE_SUPER`、`INVOKE_THIS`、`NEW`、`NEW_ARRAY`、`CONVERT`、`EXTERN`、`CLOSURE` |
| 数组 | `ARRAY_LOAD`、`ARRAY_STORE`、`ARRAY_LENGTH`、`ARRAY_INC` |
| 异常与监视器 | `THROW`、`RETHROW`、`MONITOR_ENTER`、`MONITOR_EXIT`、`ASSERT` |
| 结束 | `PRINT`、`RETURN`、`HALT`、`INSTANCES` |

### 10.4 VM 执行

`z/vm/Vm.java` 以栈帧（操作数栈 + 局部变量表 + `monitors` 栈 + 异常处理器）循环取指执行。`MONITOR_ENTER` 调用 `Monitors.enter(lock)` 并把 `MonitorScope` 压入 `frame.monitors`；`RETURN` 与异常展开时统一释放未退出的监视器。接口 `default` 方法按递归收集的分派表查找。对捕获源码的 `ZClosure`，VM 回派解释器执行，保证语义一致。

---

## 11. SQL 实时修改原理

`z/db/data/sql/SqlParser.java` 将 SQL 文本解析为 `SqlAst.Command`（18 个命令节点），`z/db/data/engine/SqlEngine.java` 负责执行与持久化。

### 11.1 命令清单

| 类别 | 命令 |
|---|---|
| 类定义 | `CREATE CLASS`、`ALTER CLASS`（ADD/DROP/MODIFY FIELD、ADD/DROP METHOD）、`DROP CLASS`、`DESCRIBE CLASS`、`SHOW CLASSES` |
| 对象操作 | `INSERT`、`SELECT`（WHERE 比较与逻辑表达式）、`UPDATE`、`DELETE`、`CALL`、`RUN CLASS`、`RUN SOURCE` |
| 事务 | `BEGIN`、`COMMIT`、`ROLLBACK`、`CHECKPOINT` |
| 元命令 | `SHOW COMMANDS`、`SHOW STATUS`、`EXIT` |

### 11.2 为什么改类能"立即生效"

`SqlEngine.buildFromSource()` 把 `ClassDef` 渲染为 Z 源码，再包一层 `public static void main() {}` 交给 `Parser.parse` + `Sema.check` 做类型与受检异常校验；`alterClass` 在变更字段类型时，先生成探针类源码检查既有对象值是否可迁移，再重建 `ClassDef` 并递增 `version`。随后：

1. 更新 `Catalog`（类定义与版本）；
2. 更新 `ObjectStore`（对象字段与 OID 映射）；
3. 非事务状态下追加 WAL 日志（`RuntimeDirectory`）；
4. `CHECKPOINT` 写入快照，`BEGIN/COMMIT/ROLLBACK` 通过 `txCatalog`/`txStore` 副本实现原子性；
5. 下次调用 `CALL`/`RUN` 时用新 `ClassDef` 渲染的程序创建 `Interpreter`，因此新字段、新方法对已有对象立即生效。

---

## 12. 多线程与锁的执行机制

### 12.1 设计定位

Z 语言不实现自己的操作系统线程或调度算法，而是把宿主 JDK 的 `java.lang.Thread`、`ReentrantLock` 与 `ReentrantReadWriteLock` 封装为受控入口：每个 Z 线程拥有**独立的解释器调用帧**，共享**同一套内核状态**。跨线程共享的 `ZObject` 必须由 `synchronized` 或 `Mutex` 保护。

### 12.2 线程启动链路

```text
new Thread("worker").start()              // stdlib/std/concurrent/Thread.z
  → extern concurrent.threadStart(target) // NativeRegistry.registerConcurrent
  → ThreadLauncher.start(target)          // z.runtime 契约，runtime 不依赖 engine
  → ZThreads.start(target)                // z.engine.ZThreads，AtomicLong 分配 id
  → new java.lang.Thread(..., "z-thread-N")
  → gate.read(() -> {
       Interpreter child = new Interpreter(同一 program/heap/staticStore/natives...);
       child.callTarget(target);          // 独立 Env 与调用栈
     })
```

关键实现细节：

- `Thread(String target)` 只保存 target 字符串，支持**无参顶层函数**和 `ClassName.staticMethod` 两种形式。`Interpreter.callTarget` 对含 `.` 的目标先 `ensureInitialized(cls)` 再 `selectMethod(..., staticOnly=true)`，否则 `callFunction(target, [])`。
- `ZThreads` 用 `ConcurrentHashMap<Long, java.lang.Thread>` 维护线程表，`join` / `isAlive` / `activeCount` 直接委托 `java.lang.Thread.join()/isAlive()`。
- `NativeRegistry.registerConcurrent` 注册 7 个原生函数：`threadStart`、`threadJoin`、`threadAlive`、`threadActiveCount`、`threadId`（返回 `Thread.currentThread().getId()`）、`sleep`（`Thread.sleep`）、`yield`（`Thread.yield`）。
- 子线程内未捕获的 `ZThrowSignal` / `RuntimeException` 被就地捕获并输出到宿主输出流（`"z-thread-N 未捕获异常: ..."`），不会终止宿主 JVM；`finally` 中注销 `child.rootSource()`。

### 12.3 线程私有与全线程共享

| 归属 | 状态 | 并发依据 |
|---|---|---|
| 线程私有 | `Interpreter` 实例、`activeEnvs`（`ArrayDeque`）、`Env` 链、调用栈、`rootSource` | 局部作用域天然线程私有；不复用父解释器避免非线程安全队列竞争 |
| 全线程共享 | `Ast.Program` 类表、`ObjectTable`/`ObjectStore`、`ObjectHeap`、`StaticStore`、`Monitors`、`NativeRegistry`、`LibraryBridge`、`ExecutionGate` | `ObjectStore` 用 `ConcurrentSkipListMap` + `ConcurrentHashMap` + `AtomicLong`；`ObjectHeap.rootSources` 用 `CopyOnWriteArrayList`，`alloc/collect` 为 `synchronized`；`ZObject.fields` 为 `Collections.synchronizedMap` |

`Interpreter` 构造时把 `rootSource` 注册进 `ObjectHeap`，使 GC 根集覆盖所有活跃子线程的局部引用；线程退出时注销，避免已结束线程的栈继续钉住对象。

### 12.4 三层锁

| 层次 | 实现 | 语义 |
|---|---|---|
| 对象监视器 | `ZObject.monitor` / `ZArray.monitor` 各持一把 `new ReentrantLock(true)`（公平、可重入）；`Monitors.enter/exit` 按对象取锁，`exit` 校验 `isHeldByCurrentThread()` | 锁与对象运行时身份一一绑定；`Sema` 拒绝基本类型作为锁 |
| 语言级 `synchronized (obj)` | 源码直跑：`Interpreter.exec(Synchronized)` 用 `try/finally` 包住 `Monitors.enter/exit`；编译执行：`Compiler` 生成 `MONITOR_ENTER(done)` + body + `MONITOR_EXIT` + 异常处理器 `MONITOR_EXIT; RETHROW`，`Vm` 用 `frame.monitors` 栈记录 `MonitorScope`，在 `RETURN`/`HALT`/跳转/异常展开时统一释放 | `return`、`break`、`continue`、抛异常均不泄漏监视器；同对象嵌套可重入 |
| 标准库同步原语 | `Mutex.lock/tryLock/unlock` 经 `concurrent.mutex*` 直调 `Monitors.enter/exit/tryLock`；`AtomicInt` 的读-改-写包在 `synchronized (this)` 内 | `synchronized (m)` 与 `m.lock()` 用的是同一把锁；`CountDownLatch.await` 通过 `yield` 协作等待 |
| 宿主执行门 | `ExecutionGate` 的 `ReentrantReadWriteLock(true)` | `runMain`/`invoke`/`liveObjects` 与各 Z 子线程取读锁，可真正并行；`install`（热重载）与 `atSafepoint`（GC）取写锁独占，等待所有在途帧退出 |

`stdlib/std/concurrent/` 共 12 个类：`Thread`、`Mutex`、`AtomicInt`、`AtomicLong`、`ReentrantLock`、`CountDownLatch`、`Semaphore`、`ExecutorService`、`Callable`、`Future`、`BlockingQueue`、`ThreadLocal`。

### 12.5 完整并发执行轨迹

```text
main: for i in 0..3 → new Thread("worker").start()
  每个 worker 子线程：
    gate.read → 新 Interpreter → callTarget("worker")
      → Shared.counter.incrementAndGet()（200 次）
        → synchronized (this) → Monitors.enter(counter.monitor)
          → this.value = this.value + 1
        → finally / MONITOR_EXIT → Monitors.exit(counter.monitor)
main: 4 次 join() → 等待所有 java.lang.Thread 结束
  打印 Shared.counter.get() → 800
```

这对应 `ConcurrencyTest.stdlibThreadsShareAtomicIntAndMutex`：4 个子线程各累加 200 次，结果确定性地为 `800`；主线程随后 `Shared.gate.lock()`（可重入，故同一线程再 `tryLock()` 返回 `true`），而子线程 `probe` 的 `tryLock()` 返回 `false`。

### 12.6 双模式并发一致性

源码直跑与字节码 VM 共享 `ObjectHeap` 与 `Monitors`，锁挂在同一个 `ZObject.monitor` 上。因此即使一个线程解释执行源码、另一个线程执行 `.zbc` 字节码，同一对象的 `synchronized` 依然互斥，不会各自持锁导致竞态或死锁。

### 12.7 能力边界

- `Thread` 的 target 只能是**无参**顶层函数或 `ClassName.staticMethod`，不能传 Lambda/Runnable；Z 线程没有返回值通道，结果需经共享对象或静态字段交换。
- 仅支持 `synchronized (obj)` 块语句，没有方法级 `synchronized` 修饰符；`volatile` 仅作为修饰符标志解析保留，未提供独立内存屏障语义，可见性依赖显式同步。
- `ExecutorService` 为协作式执行器（在当前调用线程执行 `Callable`，`threads` 参数仅作 API 兼容）；`CountDownLatch.await` 为 `yield` 自旋；未提供 `wait/notify/notifyAll`。

---

## 13. 对象堆与垃圾回收

`z/runtime/ObjectTable.java` + `z/runtime/ObjectHeap.java`：

- 每个对象分配唯一 `OID`，按类名索引；`ZString` 按内容驻留，相同字符串共享同一 OID。
- `alloc()` 与 `collect()` 均为 `synchronized`；每 **128 次分配**（`GC_INTERVAL = 128`）触发一次标记-清除。
- **根集** = 所有活跃解释器的 `rootSource`（含子线程的 `rootSource`，`CopyOnWriteArrayList`）+ `ObjectTable.roots()`（静态字段与注册表根）。
- **标记**：递归遍历 `ZObject.fields` 与 `ZArray.references()`。
- **清除**：未标记对象从 `ObjectTable` 与堆索引移除，槽位进入 `freeList` 复用。
- `EngineKernel` 的 `gcCount()` / `liveCount()` / `maxCallDepth()` 与 `ExecutionGate.atSafepoint` 配合，提供可观测的运行时指标。

---

## 14. 标准库、宿主 API 与安全边界

### 14.1 标准库组织

`stdlib/std/**/*.z` 共 212 个类，由 `stdlib/build.sh` 编译为 `build/stdlib/lib/**/*.zbc` 并打包成内嵌 `z/stdlib/stdlib.zbc`，`zlang-core/target/z.jar` 开箱即用。`stdlib/zlib.json` 声明 `z.stdlib 3.5.0`、`minZbcVersion = 9` 与原生白名单。标准库通过 `extern` 声明调用 `NativeRegistry` 中的原生函数。

主要包：

| 包 | 内容 |
|---|---|
| `std.lang` | 异常/错误体系、8 包装类、`StringBuilder`、`System`、`Runnable`、`annotation.*` 元注解 |
| `std.util` | `List/ArrayList/LinkedList`、`Map/HashMap/LinkedHashMap/TreeMap`、`Set/HashSet/TreeSet`、`Queue/Deque/ArrayDeque`、`Optional`、`Objects`、`Arrays`、`Comparator`、`Collections`、`Stream`、`function.*`（Java 8 全部 43 个函数式接口） |
| `std.time` | `LocalDate/LocalTime/LocalDateTime/Instant/Duration/Period/ZoneId/ZoneOffset/OffsetTime/OffsetDateTime/Year/YearMonth/MonthDay/Month/DayOfWeek/ChronoUnit/ZonedDateTime/Clock/DateTimeFormatter/DateTimeException` |
| `std.io` / `std.net` / `std.codec` / `std.regex` | 流继承体系、文件与序列化、资源加载、Socket 与 HTTP、Base64/Hex/URL、正则 |
| `std.concurrent` | 12 个并发类 |
| `std.reflect` / `std.test` / `std.json` / `std.log` / `std.math` / `std.text` | 反射、断言工具、JSON、日志、数学、字符串工具 |

### 14.2 宿主 API

| 入口 | 定位 |
|---|---|
| `z.engine.ZEngine` | 源码/类库加载、执行 `runMain()` / `invoke()`、能力配置、GC 指标 |
| `z.host.ZHost` | 宿主编排门面，统一源码引擎与数据面板 |
| `z.db.data.engine.ZdbDataEngine` | 对象数据面板 + 关系表统一门面 |
| `z.lang.Sema` / `z.compiler.Compiler` / `z.vm.Vm` | 语言内核前端、编译器与虚拟机 |

成熟度和语义化版本策略见 [公共 API 稳定性政策](API-STABILITY.md)。

### 14.3 安全边界

- 文件与网络能力默认拒绝，宿主须通过 `--fs-root` / `--net` 或 `ZEngine.withCapabilities` 显式授权；`FsService` 将路径限制在授权根目录内。
- `NativeRegistry` 采用白名单机制，源码只能调用已注册的 `extern` 原生函数。
- 受限反射不得触达宿主 Java 类。

---

## 15. 源码速查表

| 文件 | 关键内容 |
|---|---|
| `z/lang/TokenType.java` · `Lexer.java` | 111 个 Token 类型、三张词法表、字面量解析 |
| `z/lang/Parser.java` | `parseProgram` / `parseClass` / `parseStatement` / `parseBinary` / `parseNewExpr` / `parseSwitch`，末尾 `Desugar.before` |
| `z/lang/Desugar.java` · `AstRewriter.java` | 嵌套类/匿名类展平、`this$0` 注入、外部成员改写、`Desugar.after` |
| `z/lang/ast/Ast.java` | 46 个 AST 节点 |
| `z/lang/Sema.java` | `checkAll`、符号表、类型/泛型/受检异常检查、函数式接口解析、`Desugar.after` |
| `z/lang/ZType.java` · `Generics.java` | 类型表示与泛型替换 |
| `z/runtime/Interpreter.java` | `exec` / `eval` / `evalCall` / `Env` / 控制流信号 |
| `z/compiler/Compiler.java` · `Bytecode.java` · `Zbc3.java` | AST → 60 条指令 → ZBC3 v9 二进制与签名恢复 |
| `z/vm/Vm.java` | 栈帧指令循环、`MONITOR_ENTER/EXIT`、异常展开 |
| `z/runtime/ObjectTable.java` · `ObjectHeap.java` · `StaticStore.java` | OID、GC、静态字段 |
| `z/runtime/Monitors.java` · `ExecutionGate.java` | 对象监视器、读写执行门 |
| `z/engine/ZThreads.java` · `NativeRegistry.java` | 线程启动、`concurrent.*` 与全部原生函数 |
| `z/engine/ZEngine.java` · `EngineKernel.java` | 宿主入口与安装流程 |
| `z/db/data/sql/SqlParser.java` · `SqlAst.java` · `z/db/data/engine/SqlEngine.java` · `z/db/data/store/*` | SQL 解析、命令执行、WAL 与快照 |
| `stdlib/std/**/*.z` | 212 个 Z 源码标准类 |

---

## 16. 统一交互 shell 原理

`--shell`（`z.shell.ZShellMain`）把 Z 脚本交互与 SQL 控制台合成一条会话，两者共享同一张 `ObjectStore`，Z 创建的对象可由 SQL `SELECT` 查询，SQL 建的类与对象在 Z 侧可见。

### 16.1 组件链路

```text
逐行输入 / --file / --sql
  → ShellRouter.classify        // 首标识符分流：SQL / Z / EXIT / EMPTY / COMMENT
  → SQL：SqlEngine.sql(command) // Catalog 变更时由 ZShell 重新渲染类定义
    Z ：SessionBuffer.appendLine（括号/花括号配平 + 字符串/注释忽略）
      → @OID 改写为会话绑定变量（从 sql.store().get(oid) 取对象）
      → 声明：ZEngine.ReplSession.declare → Parser.parse → Sema.Session.checkDeclarations
                                                  → Interpreter.installDeclarations
      → 语句：ZEngine.ReplSession.eval    → Parser.parse(main 包装)
                                                  → Sema.Session.checkStatements（试检）
                                                  → Interpreter.evalRepl（持久 globalEnv）
                                                  → Sema.Session.commitStatements
      → 裸表达式回显 Values.print(value)
```

### 16.2 持久会话的关键机制

- **运行时持久环境**：`Interpreter.globalEnv` 在构造时常驻 `activeEnvs` 与 GC 根集，语句执行不再每次 `new Env(null)`；`evalRepl` 逐条执行当前输入，历史语句不重放，因此 `new` 与方法调用只产生一次副作用。
- **类型检查持久会话**：`Sema.Session` 跨输入保留类表、函数表与 `TypeEnv globalEnv`。`checkStatements` 在 `new TypeEnv(globalEnv)` 试检作用域中检查，只有运行时成功后 `commitStatements` 才把新变量纳入全局符号表；`checkDeclarations` / `replaceClasses` 失败时回滚类表。
- **Catalog 热同步**：`ZShell.ensureRepl()` 比较 `SchemaSource.renderClass` 渲染结果，变化时调用 `ReplSession.syncClasses` → `Sema.Session.replaceClasses` + `Interpreter.installDeclarations`，替换类定义而不清空 `globalEnv`。
- **OID 对象绑定**：Z 输入中的 `@<数字>` 被改写为 `_sql_oid_<n>`，由 `ReplSession.bind` 同时向 `Interpreter.globalEnv` 写入对象值、向 `Sema.Session.defineGlobal` 写入 `ZType.ref(className)`，从而可直接读写 SQL 已插入对象的字段与方法。
- **裸表达式回显**：`isBareExpression` 区分裸表达式与语句，返回 `evalRepl` 的值并用 `Values.print` 输出；`print(...)` 直接走引擎输出，不重复回显。

### 16.3 状态与边界

- `ShellRouter` 的 16 个 SQL 动词与 `SqlAst.Command` 一一对应；只做路由，不写 SQL 或语言解析规则。
- `SessionBuffer` 只负责多行续行判断与片段累积；声明与语句的符号表由 `Sema.Session` / `Interpreter` 维护。
- 增量 REPL 涉及 `z.lang.Sema.Session`、`z.runtime.Interpreter` 持久环境与 `z.engine.ZEngine.ReplSession`；`z.shell` 仍是宿主编排层，不定义语言/SQL/存储规则。
- 单进程内 Z 与 SQL 串行交替、共享 `ObjectStore`；多进程并行须各用独立 `--dir`（`RuntimeDirectory` 无文件锁）。
- `ALTER CLASS` 生成全参构造器，新增字段后需用新参数表 `new` 对象；Web 端 `/api/shell` 复用同一会话实例，按 `sessionId` 隔离。

源码速查：`z/shell/ShellRouter.java` · `SessionBuffer.java` · `ZShell.java` · `ZShellMain.java` · `z/lang/Sema.java`（`Session`）· `z/runtime/Interpreter.java`（`evalRepl`）· `z/engine/ZEngine.java`（`ReplSession`）。

---

## 相关文档

- [快速开始](QUICKSTART.md) · [语言与 SQL 特性全览](FEATURES.md) · [CLI 参考](CLI-REFERENCE.md)
- [项目结构与边界](PROJECT-STRUCTURE.md) · [架构目标与扩展点](ARCHITECTURE.md)
- [公共 API 稳定性政策](API-STABILITY.md) · [文档索引](README.md)
