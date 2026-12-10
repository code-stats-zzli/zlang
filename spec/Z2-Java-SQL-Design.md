# Z2 完整设计方案：Java 风格静态语言 + SQL 实时数据平面

> 版本：设计稿 v0.1  
> 日期：2026-12-10  
> 目标：把当前 Z v1 升级为「类 Java 语法、八大数据类型、完整可运行」的 Z2，并在不破坏原有编译/直跑能力的前提下，新增 SQL 实时修改类与对象的能力。
>
> 本文是后续实现的统一基线。旧的 `spec/Z-Language.md` 保留为 v1 归档；`spec/sql-command-engine-design.md` 中“原内核不改一行”的表述在 Z2 中需要调整为：**入口与双执行模式保持不变，语言内核为 Java 风格语法做受控扩展，SQL 层继续作为新增数据平面**。

---

## 0. 我对需求的理解（先对齐）

我理解的这次需求不是一个“小语法糖”，而是两件事合成一个完整系统：

### 0.1 语言层面：Z2 = 类 Java 语法的静态类型语言

- Z 源码要写成大家熟悉的 Java 风格：
  - `public class Counter { ... }`
  - `private int value;`
  - `public Counter(int value) { ... }`
  - `public int inc() { ... }`
  - `public static void main(String[] args)` 这类入口形态可以支持，但 `String` 是否进核心见第 12 节待确认项。
- 基本数据类型扩展为 Java 的八大原始类型：
  - `byte short int long float double char boolean`
- `void` 只作为方法/函数返回类型，不算第八种以外的数据值类型。
- 类型系统必须是静态的：类型错误在编译/加载期拦截，不能退化成动态脚本。
- 语言内核仍然是完整可运行的：词法、语法、语义、代码生成、`.zbc`、VM、AST 解释器、GC、输出都要同步扩展。
- 原来的 `fn/var/: Type/-> Type` 语法应尽量保留为兼容模式，老示例继续能跑。

### 0.2 数据层面：SQL = 运行态管理与修改类/对象的外部平面

- 类（schema）本身是数据：可以 `CREATE CLASS`、`ALTER CLASS`、`DESCRIBE`、`DROP CLASS`、`CREATE OR REPLACE CLASS`。
- 对象（instance）也是数据：可以 `INSERT`、`SELECT`、`UPDATE`、`DELETE`。
- 修改不是只改内存：命令要持久化到运行目录，重启后能恢复。
- “运行中实时修改”指引擎正在运行或可交互时，外部通过 SQL/API 即时创建类、改字段/方法、改对象数据、查询数据。
- 指定一个运行目录，就等于指定了这一轮运行使用的类定义、对象数据和命令历史。
- SQL 是新增层，不是把 Z 变成数据库，也不是用 SQL 替代 Z 源码执行；原编译运行与源码直跑能力不能消失。

### 0.3 最重要的边界

我理解你要的最终形态是：

```text
Z2 = 静态类型语言执行内核（Java 风格语法 + 八类型 + 双执行模式）
   + SQL 实时数据平面（类/对象 CRUD + 命令交互）
   + 可持久化运行目录（.zrun 覆盖类定义、数据、历史）
```

并且这几层要共用同一套类型系统和类模型，不能各写一套导致语义漂移。

---

## 1. 设计目标与不变量

### 1.1 五个目标

| 目标 | 含义 |
|---|---|
| Java 风格 | 语法接近 Java，降低 AI 生成与人类阅读成本 |
| 静态可验证 | 类型、字段、方法、访问控制在加载期检查 |
| 双执行一致 | 编译执行 `.zbc` 与源码直跑 AST 共用语义 |
| 实时可改 | 运行中可通过 SQL/API 创建类、改 schema、改对象 |
| 可持久化 | 命令成功即落盘，重启可从运行目录恢复 |

### 1.2 六个不变量

1. **Z 源码执行内核不被 SQL 反向污染**：SQL 文本不进入 Z 编译器词法路径。
2. **SQL 产生的类定义必须通过 Z 的类型检查器**：不能出现“SQL 建了一个 Z 引擎解释不了的类”。
3. **只有成功命令才写命令日志**：失败命令不入重放日志。
4. **schema 变更是原子操作**：迁移失败则旧类版本继续有效。
5. **oid 稳定**：对象在 schema 变更后身份不变。
6. **原入口名称不变**：`z.compiler.Main`、`z.runtime.Main`、`z.engine.Main`、`z.Launcher` 继续存在；内部能力可扩展。

### 1.3 非目标（v2.0 不做）

- 继承、接口、多态、泛型、异常、注解。
- 真正的 `java.lang.String` 互操作；`String` 作为标准库类放到 P1 讨论。
- 完整 SQL：不做 JOIN、子查询、视图、触发器、复杂事务隔离级别。
- MVCC 多版本并发读；v2.0 使用单写者锁 + 安全点执行。
- 浏览器/UI 渲染本身；Z 只输出结构化结果，宿主负责渲染。

---

## 2. 总体架构

```text
                        Z2 语言执行路径（扩展）
  .z 源码 ──┬─ z.compiler.Main ─→ .zbc v2 ─→ z.runtime.Main ─→ VM 执行
            └─ z.engine.Main / Launcher ─→ Parser → TypeChecker → AstInterpreter

                        共享底座（扩展）
  Token / AST / Type / SymbolTable / CodeEmitter / ZObject / Heap / MarkSweepGC

                        SQL 实时数据平面（新增）
  REPL / Host API ─→ SqlLexer ─→ SqlParser ─→ Command AST
                                      │
                                      ▼
                              CommandExecutor
                     ┌────────────────┼────────────────┐
                     ▼                ▼                ▼
                 Catalog        ObjectStore        CommandLog
              (类定义 CRUD)     (对象 CRUD)      (命令持久化)
                     │                │                │
                     └────────┬───────┘                │
                              ▼                        │
                 复用 Z TypeChecker / MethodCompiler    │
                 复用 AstInterpreter / VM 调用语义      │
                              │                        │
                              ▼                        ▼
                     RuntimeDirectory(.zrun)  ── 重启恢复
```

### 2.1 两层之间的关系

- **语言层**负责“程序怎么算”。
- **SQL 层**负责“类和对象怎么被管理、修改、保存”。
- SQL 层调用语言层，但语言层不依赖 SQL 层。
- SQL 的 DDL 最终必须生成一个合法的 Z 类定义；DML 最终必须落到 ZObject 字段上。

---

## 3. Z2 语言规格

### 3.1 词法扩展

关键字新增：

```text
public private protected static final
byte short int long float double char boolean
void null
for do break continue
new this return if else while
true false
switch case default    // 保留，v2.0 不实现
class
```

字面量：

| 类型 | 示例 | 说明 |
|---|---|---|
| `byte` | `(byte) 12` | 无专用后缀，靠转换或赋值上下文 |
| `short` | `(short) 12` | 同上 |
| `int` | `12`、`0xFF`、`0b1010` | 十进制/十六进制/二进制 |
| `long` | `12L` | 必须带 `L/l` |
| `float` | `1.5f` | 必须带 `f/F` |
| `double` | `1.5d`、`1.5` | 默认浮点字面量 |
| `char` | `'A'`、`'\n'`、`'\u0041'` | 单引号 |
| `boolean` | `true`、`false` | 独立类型 |
| `null` | `null` | 仅引用类型可用 |

运算符新增：

```text
+ - * / %
< <= > >=
== !=
&& || !
& | ^ ~
<< >> >>>
= += -= *= /= %= &= |= ^= <<= >>= >>>=
++ --
? :
. ( ) { } [ ] ; ,
```

`[ ]` 在 v2.0 仅保留 token，不实现数组。

### 3.2 类型系统

#### 3.2.1 八大数据类型

| 类型 | 位宽 | VM 表示 | 默认零值 |
|---|---:|---|---|
| `byte` | 8 | Java `Byte` | `0` |
| `short` | 16 | Java `Short` | `0` |
| `int` | 32 | Java `Integer` | `0` |
| `long` | 64 | Java `Long` | `0L` |
| `float` | 32 | Java `Float` | `0.0f` |
| `double` | 64 | Java `Double` | `0.0d` |
| `char` | 16 | Java `Character` | `'\u0000'` |
| `boolean` | 1 | Java `Boolean` | `false` |

额外类型：

| 类型 | 说明 |
|---|---|
| `void` | 仅方法/函数返回类型 |
| `ClassName` | 对象引用类型 |
| `null` | 仅引用类型字面量 |

#### 3.2.2 数值提升

遵循 Java 风格的宽化顺序：

```text
byte  ─┐
short ─┼─→ int ─→ long ─→ float ─→ double
char  ─┘
```

规则：

1. `byte/short/char` 参与运算先提升为 `int`。
2. `int` 与 `long` → `long`。
3. 任一操作数为 `float` → `float`。
4. 任一操作数为 `double` → `double`。
5. `boolean` 不参与算术，只能用于条件、逻辑、`==/!=`。
6. 赋值窄化必须显式强转：`int x = (int) 3L;`。
7. 复合赋值隐含强转：`x += 1` 等价于 `x = (T)(x + 1)`。
8. 方法重载匹配顺序：精确匹配 → 宽化匹配 →  ambiguity 报错。

#### 3.2.3 溢出与除零

- Z 表达式层：整数按固定宽度二进制补码回绕，行为确定。
- SQL 层：字段迁移和字面量赋值使用 checked 转换，溢出则整个命令失败并回滚。
- 整数除以零、取模零：运行时抛 ZRuntimeError；SQL 命令中则回滚该命令。

### 3.3 文法（EBNF，核心子集）

```ebnf
CompilationUnit := TopDecl*

TopDecl        := ClassDecl | FunctionDecl

ClassDecl      := Modifiers 'class' Ident '{' ClassMember* '}'
ClassMember    := FieldDecl | MethodDecl | ConstructorDecl

Modifiers      := ('public' | 'private' | 'protected' | 'static' | 'final')*

FieldDecl      := Modifiers Type Ident ('=' Expr)?
                  (',' Ident ('=' Expr)?)* ';'

MethodDecl     := Modifiers Type Ident '(' ParamList? ')' Block
ConstructorDecl:= Modifiers Ident '(' ParamList? ')' Block

FunctionDecl   := Modifiers Type Ident '(' ParamList? ')' Block
ParamList      := Param (',' Param)*
Param          := Modifiers Type Ident

Type           := 'byte' | 'short' | 'int' | 'long'
                 | 'float' | 'double' | 'char' | 'boolean'
                 | 'void' | Ident

Block          := '{' Stmt* '}'

Stmt           := LocalVarDecl
                 | ExprStmt
                 | IfStmt
                 | WhileStmt
                 | ForStmt
                 | DoWhileStmt
                 | BreakStmt
                 | ContinueStmt
                 | ReturnStmt
                 | Block
                 | ';'

LocalVarDecl   := Type Ident ('=' Expr)? (',' Ident ('=' Expr)?)* ';'
IfStmt         := 'if' '(' Expr ')' Stmt ('else' Stmt)?
WhileStmt      := 'while' '(' Expr ')' Stmt
ForStmt        := 'for' '(' ForInit? ';' Expr? ';' ForUpdate? ')' Stmt
ForInit        := LocalVarDecl | Expr (',' Expr)*
ForUpdate      := Expr (',' Expr)*
DoWhileStmt    := 'do' Stmt 'while' '(' Expr ')' ';'
BreakStmt      := 'break' ';'
ContinueStmt   := 'continue' ';'
ReturnStmt     := 'return' Expr? ';'
ExprStmt       := Expr ';'

Expr           := Assignment
Assignment     := Ternary (AssignOp Assignment)?
AssignOp       := '=' | '+=' | '-=' | '*=' | '/=' | '%='
                 | '&=' | '|=' | '^=' | '<<=' | '>>=' | '>>>='
Ternary        := LogicOr ('?' Expr ':' Assignment)?
LogicOr        := LogicAnd ('||' LogicAnd)*
LogicAnd       := BitOr ('&&' BitOr)*
BitOr          := BitXor ('|' BitXor)*
BitXor         := BitAnd ('^' BitAnd)*
BitAnd         := Equality ('&' Equality)*
Equality       := Relational (('==' | '!=') Relational)*
Relational     := Shift (('<' | '<=' | '>' | '>=') Shift)*
Shift          := Additive (('<<' | '>>' | '>>>') Additive)*
Additive       := Multiplicative (('+' | '-') Multiplicative)*
Multiplicative := Unary (('*' | '/' | '%') Unary)*
Unary          := ('+' | '-' | '!' | '~' | '++' | '--') Unary
                 | '(' Type ')' Unary
                 | Postfix
Postfix        := Primary ('.' Ident | '(' Args? ')' | '++' | '--')*
Primary        := IntLit | FloatLit | CharLit | BoolLit | 'null'
                 | Ident | 'this' | '(' Expr ')' | 'new' Ident '(' Args? ')'
Args           := Expr (',' Expr)*
```

### 3.4 语义规则

1. **名字解析顺序**：局部变量 → 当前类字段 → 当前类方法 → 顶层函数 → 报错。
2. **`this`**：仅在实例方法/构造器内合法。
3. **字段默认值**：八类型按零值；引用类型默认 `null`。
4. **构造器**：名字必须与类名一致；无显式构造器时生成无参默认构造器，仅做字段零初始化。
5. **字段初始化器**：按声明顺序执行，在构造器主体之前。
6. **方法入口**：支持两种：
   - v1：`fn main() { ... }`
   - v2：`public static void main()`（参数列表可为空；`String[]` 待 P1）
   两者同时存在时报错，避免入口歧义。
7. **访问控制**：
   - `private`：仅本类可见。
   - `public`：跨类可见。
   - `protected/static/final`：v2.0 解析并可记录，`protected` 与 `final` 暂不做完整语义。
8. **顶层函数**：保持 v1 兼容，编译为静态函数；与类中的 `static` 方法统一到静态调用约定。
9. **返回检查**：非 `void` 方法所有路径必须返回；`void` 方法允许无返回。
10. **赋值**：v2 中赋值仍是语句，不是表达式，避免与三元/重载混淆。
11. **短路**：`&&`、`||` 短路；`&`、`|` 对 boolean 为非短路逻辑，对整数为位运算。
12. **目录加载**：文件名不参与类型解析；类名全局唯一；同名类重复定义报错。

### 3.5 示例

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

    public long totalAsLong() {
        long result = this.value;
        return result;
    }
}

public static int factorial(int n) {
    if (n <= 1) {
        return 1;
    }
    return n * factorial(n - 1);
}

public static void main() {
    byte b = 1;
    short s = 2;
    int i = b + s;
    long l = i + 3L;
    float f = 1.5f;
    double d = f + 2.0d;
    char c = 'A';
    boolean ok = true;

    print(i);       // 3
    print(l);       // 6
    print(d);       // 3.5
    print(c);       // A
    print(ok);      // true

    Counter counter = new Counter(10, 2);
    print(counter.inc());       // 12
    print(counter.inc());       // 14
    print(factorial(5));        // 120

    for (int k = 0; k < 3; k++) {
        print(k);               // 0 1 2
    }
}
```

### 3.6 v1 兼容策略

Parser 采用自动识别：

| 看到 | 走 |
|---|---|
| `fn` / `var` / `Ident : Type` | v1 兼容语法 |
| `class C { private int x; ... }` | v2 Java 风格语法 |
| 混合 | 允许，但同一声明不能用两套写法 |

长期目标：旧示例全部保留为回归测试；新示例放 `examples/v2/`。

---

## 4. 编译器、字节码与 VM 扩展

### 4.1 字节码版本

- `.zbc` 主版本从 v1 升到 v2。
- VM 加载器继续支持 v1，保证旧 `.zbc` 可运行。
- v2 常量池新增加工类型：

```text
CONSTANT_Byte
CONSTANT_Short
CONSTANT_Int
CONSTANT_Long
CONSTANT_Float
CONSTANT_Double
CONSTANT_Char
CONSTANT_Boolean
```

### 4.2 方法描述符

统一使用可读描述符，避免与 Java 描述符混淆：

```text
(int,long)boolean
()void
(Counter,int)Counter
```

描述符参与：

- 方法重载解析
- `call/callvirt` 签名校验
- `.zclass` 方法版本比较
- SQL `DESCRIBE` 输出

### 4.3 新增指令

#### 常量加载

```text
ldc_byte, ldc_short, ldc_int, ldc_long
ldc_float, ldc_double, ldc_char, ldc_bool
```

#### 类型转换

```text
i2b i2s i2c i2l i2f i2d
l2i l2f l2d
f2i f2l f2d
d2i d2l d2f
```

#### 类型化算术

```text
iadd isub imul idiv irem ineg
ladd lsub lmul ldiv lrem lneg
fadd fsub fmul fdiv fneg
dadd dsub dmul ddiv dneg
```

`byte/short/char` 运算前提升为 `int`，存储时按需 `i2b/i2s/i2c`。

#### 比较与逻辑

```text
icmp_eq icmp_ne icmp_lt icmp_le icmp_gt icmp_ge
lcmp_eq ...
fcmp_eq ...
dcmp_eq ...
iand ior ixor ish lsh rsh ursh
bool_and bool_or bool_not
```

### 4.4 栈与局部变量槽

- `long/double` 占两个槽，符合 Java 风格执行模型。
- `max_stack/max_locals` 计算需按宽类型计 2。
- bool 在栈上用独立 `Boolean` 值，不再复用整数 0/1，避免 SQL 与 VM 值混淆。

### 4.5 输出规则

`print` 改为按静态类型分派：

| 类型 | 输出 |
|---|---|
| `byte/short/int/long` | 十进制整数 |
| `float/double` | 十进制浮点，避免科学计数除非必要 |
| `char` | 字符本身 |
| `boolean` | `true` / `false` |
| 引用 | 禁止直接 print，除非后续实现 `String` |

宿主输出接口保持不变，仍由 `ZEngine.withOutput(Consumer<String>)` 接管。

---

## 5. SQL 命令层设计

### 5.1 命令分类

```text
DDL  : 类定义 CRUD
DML  : 对象 CRUD
CALL : 调用 Z 方法
CTRL : 事务、快照、状态查询、退出
```

### 5.2 DDL：类定义 CRUD

```sql
-- 创建一个数据类
CREATE CLASS Counter (
    value int DEFAULT 0,
    step  int DEFAULT 1
);

-- 从 Z 源码创建完整类（含字段、构造器、方法）
CREATE CLASS Counter FROM SOURCE "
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
";

-- 同名覆盖，旧定义备份到 .zclass.bak
CREATE OR REPLACE CLASS Counter FROM SOURCE "...";

-- 改字段
ALTER CLASS Counter ADD FIELD score int DEFAULT 0;
ALTER CLASS Counter DROP FIELD score;
ALTER CLASS Counter MODIFY FIELD step FROM int TO long USING "long(v)";

-- 改方法
ALTER CLASS Counter ADD METHOD doubleValue AS "
public long doubleValue() {
    return (long) this.value * 2L;
}
";
ALTER CLASS Counter DROP METHOD doubleValue;

-- 查询与删除
SHOW CLASSES;
DESCRIBE CLASS Counter;
DROP CLASS Counter;
DROP CLASS Counter CASCADE;   -- 允许级联删除引用它的对象，v2.1
```

说明：

- `FROM SOURCE "..."` 中的双引号字符串是 SQL 命令层字符串，不是 Z 的 `String` 类型。
- 方法片段会被包装进一个临时类，交由 Z Parser + TypeChecker 验证。
- 类型只允许八类型与 `REF(ClassName)`；`oid` 是系统列，不参与用户字段声明。

### 5.3 DML：对象 CRUD

```sql
-- 创建
INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID;

-- 查询
SELECT OID, value, step FROM Counter;
SELECT OID, value FROM Counter WHERE value >= 10 ORDER BY value DESC LIMIT 5;

-- 修改
UPDATE Counter SET value = value + step WHERE OID = @1;
UPDATE Counter SET step = 3 WHERE value < 0;

-- 删除
DELETE FROM Counter WHERE OID = @1;
DELETE FROM Counter WHERE step = 0;
```

WHERE 支持：

```text
= != < <= > >=
IS NULL / IS NOT NULL    -- 仅引用字段
AND / OR / NOT
OID = @123
```

v2.0 不支持 JOIN、子查询、聚合、GROUP BY、HAVING。

### 5.4 CALL：调用 Z 方法

```sql
CALL @1.inc();
CALL Counter.inc(@1);
CALL @1.setStep(5);
```

语义：

- `@1` 是 oid 引用。
- 实例方法使用调用对象的当前 classVersion 解析方法表。
- 方法内部对字段的修改直接作用于对象。
- 方法抛错时，整个 SQL 命令回滚。

### 5.5 CTRL：事务与控制

```sql
BEGIN;
UPDATE Counter SET value = value + 1 WHERE value < 100;
INSERT INTO Counter (value, step) VALUES (0, 1);
COMMIT;

BEGIN;
DELETE FROM Counter;
ROLLBACK;

CHECKPOINT;
SHOW COMMANDS;
SHOW STATUS;
EXIT;
```

规则：

- 无 `BEGIN` 时每条命令自动提交。
- `BEGIN` 后的所有变更先写入事务工作副本。
- `COMMIT` 成功才写日志并发布新版本。
- `ROLLBACK` 丢弃工作副本。
- `CHECKPOINT` 生成 `snapshot.zsnap`，日志中早于快照 seq 的记录可归档。

### 5.6 SQL 类型映射

| SQL/Z 类型 | 说明 | 字面量示例 |
|---|---|---|
| `byte` | 8 位整数 | `12`，checked 范围 |
| `short` | 16 位整数 | `12` |
| `int` | 32 位整数 | `12` |
| `long` | 64 位整数 | `12L` |
| `float` | 32 位浮点 | `1.5f` |
| `double` | 64 位浮点 | `1.5d` |
| `char` | 单字符 | `'A'` |
| `boolean` | 布尔 | `true` / `false` |
| `REF(C)` | 对象引用 | `@1` / `NULL` |
| `OID` | 系统对象编号 | `@1`，只查询 |

---

## 6. 运行目录与持久化

### 6.1 目录结构

```text
.zrun/
  catalog/
    Counter.zclass
    Counter.zclass.bak
    Player.zclass
  data/
    Counter.zdata
    Player.zdata
  commands.log
  snapshot.zsnap
  meta.properties
```

### 6.2 文件职责

| 文件 | 作用 | 是否权威 |
|---|---|---|
| `catalog/*.zclass` | 类定义、字段、方法、源码、版本号 | 是（schema） |
| `data/*.zdata` | 对象数据物化视图，便于调试 | 否（可由快照/日志恢复） |
| `commands.log` | 成功命令序列，事件溯源真相 | 是 |
| `snapshot.zsnap` | 状态快照，加速恢复 | 是（带 logSeq） |
| `meta.properties` | 格式版本、创建时间、最后 seq、校验开关 | 是 |

### 6.3 `.zclass` 格式（v2.0 文本化）

```json
{
  "format": "zclass/2",
  "name": "Counter",
  "version": 7,
  "source": "public class Counter { ... }",
  "fields": [
    { "name": "value", "type": "int", "default": "0", "slot": 0 },
    { "name": "step",  "type": "int", "default": "1", "slot": 1 }
  ],
  "methods": [
    { "name": "inc", "descriptor": "()int", "source": "..." }
  ]
}
```

v2.0 采用文本格式，便于评审、diff、AI 生成；后续可加二进制格式。

### 6.4 `commands.log` 格式（JSONL）

```json
{"seq":12,"schemaVersion":7,"command":"ALTER CLASS Counter ADD FIELD score int DEFAULT 0;","normalized":"ALTER CLASS Counter ADD FIELD score int DEFAULT 0","ts":"2026-12-10T17:00:00+08:00","checksum":"..."}
```

- `command`：用户输入原文。
- `normalized`：解析器规范化后的命令，用于确定性重放。
- `seq`：单调递增。
- `schemaVersion`：命令处理后的版本。
- `checksum`：检测日志损坏。
- 失败命令不写入此文件。

### 6.5 启动恢复流程

```text
1. 打开 .zrun，读 meta.properties 校验格式版本
2. 读 snapshot.zsnap，恢复类版本、对象、oidCounter、logSeq
3. 从 commands.log 读取 seq > snapshot.logSeq 的命令
4. 用当前解析器规范化并重放
5. 校验 catalog 与内存状态一致
6. 进入 REPL 或由宿主接管
```

一致性策略：快照与日志不一致时，以 `commands.log` 重放结果为准。

---

## 7. 实时修改语义

### 7.1 命令生命周期

```text
输入命令
  → SqlLexer / SqlParser
  → Validator
      · 类是否存在
      · 字段类型是否合法
      · WHERE 表达式类型是否正确
      · 方法源码能否通过 Z Parser + TypeChecker
      · 迁移是否兼容
  → Transaction（复制要改的类/对象）
  → Executor（修改工作副本）
  → WAL append（成功后）
  → Install（原子替换 Catalog/ObjectStore 引用）
  → Output 结果
```

失败路径：

```text
任一步失败 → 丢弃事务工作副本 → 返回结构化诊断 → 不写 commands.log
```

### 7.2 安全点模型

实时修改不能随便打断 Z 调用栈，否则字段布局和字节码版本会错位。v2.0 定义三种执行上下文：

| 上下文 | 行为 |
|---|---|
| REPL 空闲 | 立即执行，Z 调用栈为空 |
| 宿主在 Z 运行期间调用 `engine.sql()` | 默认排队，等下一个语句边界执行 |
| Z 方法内部请求 SQL | 拒绝，防止重入 |

“安全点”定义：

- 顶层语句之间。
- 函数/方法调用返回后、下一条语句前。
- `while/for` 每轮迭代结束处。
- 显式 `engine.checkpoint()` / `engine.yieldForCommands()`。

### 7.3 Schema 迁移规则

| 变更 | 处理 | 结果 |
|---|---|---|
| 加字段 | 给每个对象填默认值 | 安全 |
| 删字段 | 逻辑隐藏，写 tombstone | 安全；`CHECKPOINT` 后可物理清理 |
| 加方法 | 编译校验后加入方法表 | 安全 |
| 删方法 | 从方法表移除；已结束帧不受影响 | 安全 |
| 类型宽化 `int→long` | 逐对象转换 | 安全 |
| 类型窄化 `long→int` | 必须有 `USING`，checked，溢出回滚 | 有条件 |
| `int→boolean` 等不兼容 | 拒绝 | 报错 |
| 覆盖整个类 | 对比字段/方法描述符，按上方规则逐项迁移 | 有条件 |
| 删除类 | 删除该类对象；被其他 `REF(C)` 引用时默认拒绝 | 安全 |

### 7.4 类版本与对象身份

- 每个类有 `version`，每次成功 DDL +1。
- 每个对象记录 `oid` + `classVersion`。
- 对象字段按 classVersion 的 slot 布局解释。
- SQL 修改 schema 后，oid 不变，classVersion 更新。
- 已存在的调用帧不会跨命令存活，因此不需要在帧中混用两个版本。

### 7.5 与 GC 的关系

- `ObjectStore` 中的 oid 索引必须注册为 GC 根。
- `DELETE FROM` 从 oid 索引移除，对象若无其他引用即可被 GC。
- 类字段中的 `REF(C)` 按对象引用参与标记。
- `DROP CLASS` 前必须处理引用完整性，否则会留下悬空引用。

### 7.6 事务与 WAL 顺序

```text
BEGIN
  → 修改事务副本（不对外可见）
COMMIT
  → 最终校验
  → 写 WAL 记录
  → fsync（策略可配置）
  → 原子安装新状态
  → 返回成功
```

若 WAL 写成功但安装失败：下次启动重放该命令后状态一致。  
若安装成功但返回前进程崩溃：WAL 已存在，重放幂等。

---

## 8. 宿主 API 与入口

### 8.1 Java API

```java
ZEngine engine = ZEngine.open(Path.of(".zrun"));

engine.loadDirectory(Path.of("examples/v2"));
engine.runMain();

SqlResult r1 = engine.sql("CREATE CLASS Counter (value int DEFAULT 0, step int DEFAULT 1);");
SqlResult r2 = engine.sql("INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID;");
SqlResult r3 = engine.sql("SELECT value FROM Counter WHERE value >= 10;");
SqlResult r4 = engine.sql("CALL @1.inc();");

engine.checkpoint();
```

新增类：

| 类 | 职责 |
|---|---|
| `z.sql.SqlLexer` | SQL 词法 |
| `z.sql.SqlParser` | SQL AST |
| `z.console.Repl` | 交互读命令、多行累积、输出结果 |
| `z.console.CommandExecutor` | 调度 Validator / Executor / Log |
| `z.store.RuntimeDirectory` | 运行目录读写与恢复 |
| `z.store.Catalog` | 类定义目录 |
| `z.store.ObjectStore` | 对象表与 oid 索引 |
| `z.store.CommandLog` | WAL 与重放 |

### 8.2 命令行入口

```bash
# 原入口保持
java -cp target/z.jar z.compiler.Main examples/v2/main.z -o out.zbc
java -cp target/z.jar z.runtime.Main out.zbc
java -cp target/z.jar z.engine.Main examples/v2/main.z

# 新增 SQL 控制台
java -cp target/z.jar z.sql.Main --dir .zrun

# 启动器转发
java -jar target/z.jar --sql --dir .zrun
```

---

## 9. 目录与代码组织

```text
src/main/java/z/
  Launcher.java
  lang/
    lexer/        Token, TokenType, Lexer             // 扩展八类型与 Java 关键字
    ast/          Expr, Stmt, ClassDecl, MethodDecl, ConstructorDecl ...
    parser/       Parser                              // v1 + v2
    sema/         TypeChecker, SymbolTable, Type, Diagnostics
  compiler/
    Main.java
    codegen/      CodeEmitter, CodeGenerator, ConstantPool, ClassFileWriter
    format/       Descriptor, ZbcCodec
  runtime/
    Main.java
    classfile/    ClassFile, MethodInfo, FieldInfo
    vm/           VM, Frame, Heap, Value
    gc/           MarkSweepGC, RootProvider
    natives/      ZNative
  engine/
    Main.java
    ZEngine.java
    interp/       AstInterpreter
    rt/           SourceRuntime
  sql/                                                // 新增
    SqlLexer.java
    SqlParser.java
    SqlAst.java
    SqlException.java
  console/                                            // 新增
    Repl.java
    CommandExecutor.java
    CommandResult.java
    Diagnostics.java
  store/                                              // 新增
    RuntimeDirectory.java
    Catalog.java
    ObjectStore.java
    CommandLog.java
    Snapshot.java
    ZclassCodec.java
```

包边界：

- `z.lang` 不依赖 `z.sql`。
- `z.sql` 可依赖 `z.lang`，用于校验方法源码。
- `z.store` 可依赖 `z.runtime`，用于对象与类元数据。
- `z.console` 是编排层，依赖上面所有层。

---

## 10. 测试与验收

### 10.1 语言层测试

- Lexer：八类型关键字、字面量后缀、char 转义、位运算 token。
- Parser：Java 风格类、构造器、字段初始化、`for`、`break/continue`、三元、复合赋值。
- TypeChecker：
  - 数值提升链
  - 窄化必须强转
  - boolean 不参与算术
  - private 访问
  - 重载歧义
  - 入口唯一性
- Codegen/VM：类型化指令、long/double 双槽、转换指令、栈深统计。
- 双模式一致性：同一 v2 示例，编译执行与源码直跑输出逐字节一致。

### 10.2 SQL 层测试

| 用例 | 验收 |
|---|---|
| CREATE/DESCRIBE/DROP CLASS | schema 正确落盘 |
| CREATE OR REPLACE | 旧版本保存为 `.bak`，新版本生效 |
| INSERT/SELECT/UPDATE/DELETE | 结果与 WHERE 条件一致 |
| 失败命令 | 不写 `commands.log` |
| ALTER ADD FIELD | 老对象自动填默认值 |
| ALTER MODIFY 溢出 | 整命令回滚，旧 schema 保留 |
| CALL 方法 | 方法修改字段后可查询 |
| BEGIN/COMMIT/ROLLBACK | 原子性正确 |
| 重启恢复 | 从 `.zrun` 恢复类与对象 |
| 安全点排队 | Z 运行中不出现半迁移状态 |

### 10.3 回归测试

- 原 7 个 v1 golden 示例继续通过。
- 原动态渲染 demo 继续通过。
- 原四个入口继续可用。
- `.zbc` v1 文件继续可加载。

### 10.4 最终验收命令

```bash
./mvnw clean verify
java -jar target/z.jar
java -cp target/z.jar z.compiler.Main examples/v2/main.z -o out.zbc
java -cp target/z.jar z.runtime.Main out.zbc
java -cp target/z.jar z.engine.Main examples/v2/main.z
java -cp target/z.jar z.sql.Main --dir .zrun
```

---

## 11. 实施路线

| 阶段 | 内容 | 产出 |
|---|---|---|
| P0 | 本文方案确认，冻结 v2 语法与 SQL 方言边界 | 本设计文档定稿 |
| P1 | Lexer/AST/Parser 支持八类型与 Java 风格类 | 前端单测通过 |
| P2 | TypeChecker 与描述符系统扩展 | 类型诊断测试通过 |
| P3 | CodeEmitter/CodeGenerator/`.zbc` v2 | 编译产物可生成 |
| P4 | VM/AST 解释器值模型与指令扩展 | v2 示例双模式一致 |
| P5 | `z.store`：运行目录、Catalog、ObjectStore、CommandLog | 类/对象可持久化 |
| P6 | `z.sql`：SQL 解析、Validator、Executor、事务 | DDL/DML 可运行 |
| P7 | `z.console`：REPL、结构化输出、错误诊断 | 交互式实时修改闭环 |
| P8 | 快照、恢复、迁移、GC 根集成、安全点 | 可重启、可回滚、可验收 |

对应当前任务列表：

- `#20` 设计规格（本文）
- `#21` 类型与词法
- `#22` Parser
- `#23` 语义与代码生成
- `#24` VM 与输出
- `#25` 示例、测试、全量验证
- SQL 层建议在 `#25` 之后新增独立任务组，避免把语言内核和数据库层混在一次提交里。

---

## 12. 需要你确认的关键取舍

下面这些点会显著影响实现，我建议按“推荐值”推进：

| 问题 | 推荐选择 | 原因 |
|---|---|---|
| v1 语法是否保留 | 保留为兼容模式 | 老示例与双模式回归不中断 |
| `String` 是否进核心 | 不进八类型；P1 作为标准库类 | 保持八类型边界清晰 |
| 入口方法 | 支持 `public static void main()`，无参 | 不急着引入 `String[]` |
| 整数溢出 | Z 表达式回绕；SQL 迁移 checked | 语言行为像 Java，数据修改更安全 |
| `null` | 引入，但仅引用类型可用 | Java 风格必需，且不影响八类型 |
| SQL 字符串 | 命令层支持双引号字符串，不是 Z 类型 | 只用于方法源码/命令文本 |
| 实时修改时机 | 默认安全点执行，REPL 空闲立即执行 | 避免调用栈与字段布局错位 |
| 删除字段 | 默认逻辑删除，检查点后物理清理 | 可回退、可审计 |
| 删除类 | 默认拒绝被引用时删除，`CASCADE` 显式开启 | 防止悬空引用 |
| 继承/接口 | v2.0 不做，P1 再评估 | 先保证八类型 + 类 + SQL 闭环稳定 |

---

## 13. 一句话总结

Z2 不是“给 Z 加几个关键字”，也不是“把 Z 做成数据库”。它是：

> **用 Java 风格静态类型重写 Z 的表面语法与运行时值模型，同时给这个执行内核外挂一层可持久化、可重放、可在运行中修改类与对象的 SQL 数据平面。**

这样才能同时满足你说的三件事：语法像 Java、八大数据类型完整可运行、SQL 实时修改类与对象且重启后仍然有效。

---

## 14. 配套工程文档

- `docs/ARCHITECTURE.md`：定义目标目录树、最小职责、依赖矩阵、扩展点和分阶段重构计划。
- `docs/AI-USAGE.md`：定义 AI 维护项目的任务路由、任务卡模板，以及 AI 生成 Z2 源码/SQL 的规则。
- `AGENTS.md`：AI 入口规则与不可违反的依赖边界。
