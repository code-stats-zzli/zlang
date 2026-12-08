# Z 语言实现设计文档

## 1. 定位与总体契约

Z 是一门**独立设计**的静态类型、极简面向对象语言。Java 只是实现语言：编译器 `zc` 与运行时 `zvm` 都用 Java 编写，但 Z 有自己独立的关键字、文法、类型系统与二进制格式，与 Java 语法无继承关系。

```
Z 源码 (.z)  --zc(Java 实现)-->  Z 字节码 (.zbc)  --zvm(Java 实现)-->  执行
```

**两项目契约只有 `.zbc`**：`zc` 不依赖 `zvm` 源码，`zvm` 不依赖 `zc` 源码。双方各自持有一份操作码常量表（`zc.classfile.Opcode` / `zvm.classfile.Opcode`），通过 `spec/zbc-format.md` 对齐。边界清晰，可独立编译、独立测试。

---

## 2. 项目结构与构建

```
zlang/
  spec/
    Z-Language.md          # 语言规格（词法/文法/语义）
    zbc-format.md          # 字节码格式与指令集契约
  zc/src/main/java/zc/
    Main.java              # 入口：zc input.z -o output.zbc
    lexer/                 # Token / TokenType / Lexer
    ast/                   # Expr / Stmt / Decl 体系 + 访问者接口
    parser/Parser.java     # 递归下降
    sema/                  # Type / SymbolTable / TypeChecker
    codegen/               # ConstantPool / CodeEmitter / Label / CodeGenerator / ClassFileWriter
    classfile/             # Opcode / FieldInfo / MethodInfo / ClassInfo
  zvm/src/main/java/zvm/
    Main.java              # 入口：zvm [-v] program.zbc
    classfile/             # ClassFile / ConstantPool / MethodInfo / FieldInfo / Opcode（解析侧）
    runtime/               # ZClass / ZObject / Frame / ZStack / Heap / VM
    gc/MarkSweepGC.java    # 标记-清除
    natives/ZNative.java   # print 内建（包名用 natives，因 native 是 Java 关键字）
  examples/                # 7 个可运行示例
  tests/golden/            # golden 期望输出
  zlang-tests/src/test/... # JUnit 5 golden 测试（端到端子进程）
  pom.xml / zc/pom.xml / zvm/pom.xml / zlang-tests/pom.xml
  mvnw / mvnw.cmd / .mvn/wrapper/
```

**构建采用 Maven 多模块（推荐）**：父 POM 统一 Java 11 与 JUnit 5 版本，`zc` / `zvm` 各自打包为带 `Main-Class` 的可执行 jar，`zlang-tests` 在 `test` 阶段启动子进程完成端到端比对。项目自带 Maven Wrapper，首次运行 `./mvnw` 自动下载 Maven 3.9.11，无需全局安装。旧的 `build.sh` / `tests/run-tests.sh` 作为无 Maven 环境的兼容路径保留。

---

## 3. 编译器前端设计

### 3.1 词法层

`Lexer` 将字符流转换为 `List<Token>`，每个 Token 记录类型、原文、整数字面量值以及行列号。支持 `//` 行注释与 `/* */` 块注释，多字符运算符（`== != <= >= && || ->`）优先于单字符匹配。关键字通过静态 Map 识别，整数字面量用 `Integer.parseInt` 校验 32 位有符号范围。

### 3.2 AST 与访问者模式（借鉴 omni-dev 表达式框架）

omni-dev 的 `com.omni.framework.expression` 采用 `ExpressionNode.accept(Evaluator, Context)` + `StandardExpressionParser` 递归下降的分层设计。Z 的表达式体系直接沿用这一思路：

- `Expr` 抽象基类持有 `accept(ExprVisitor<R>)`，子类为 `IntLit / BoolLit / VarRef / FieldAccess / Call / New / This / Binary / Unary`。
- `Stmt` 抽象基类持有 `accept(StmtVisitor<R>)`，子类为 `VarDecl / Assign / If / While / Return / ExprStmt / PrintStmt / Block`。
- 语法树只描述结构；**语义检查**与**代码生成**是两个独立的访问者实现，互不耦合。

节点上预留了语义标注字段（`type / kind / slot / ownerClass`），语义分析阶段写回，代码生成阶段直接读取，避免重复查表。

### 3.3 递归下降与优先级链

`Parser` 的表达式层级与 omni 框架完全同构：

```
Expr -> LogicOr -> LogicAnd -> Equality -> Relational
     -> Additive -> Multiplicative -> Unary -> Postfix -> Primary
```

优先级由文法层级天然保证：`a + b * 2` 生成 `Binary(a, +, Binary(b, *, 2))`。`Postfix` 循环同时处理 `.field`、`.method(args)` 与 `f(args)`，支持 `a.f().g()` 形式的调用链。`print(expr)` 在语句层识别，生成专用的 `PrintStmt`。

### 3.4 语义分析

`TypeChecker.check()` 分三步：

1. **声明收集**：建立类表、字段表、方法表、函数表；检查重复定义与非法类型；为字段分配对象内偏移 `index`。
2. **函数体检查**：遍历每个函数/方法，执行名字解析与类型检查，同时分配局部变量槽。
3. **入口检查**：必须存在顶层 `fn main()`，无参数、无返回值。

**名字解析顺序**：局部变量（作用域链）→ 当前类字段 → 当前类方法 → 顶层函数 → 报错。裸字段名在方法内被标注为 `VarRef.Kind.FIELD`，代码生成时自动补 `aload 0`（this）。

**类型规则**：算术与关系运算要求两边 `int`；`&&/||/!` 要求 `bool`；`==/!=` 要求两边同类型且非 `void`；赋值与实参要求精确类型匹配；`print` 只接受 `int/bool`。

**槽分配**：顶层函数参数从 `slot 0` 开始；类方法 `slot 0` 固定为 `this`，参数从 `slot 1` 开始；局部变量按声明顺序递增。结果写入 `Param.slot` / `VarDecl.slot` 与 `FnDecl.maxLocals`。

---

## 4. 编译器后端设计

### 4.1 常量池

`ConstantPool` 构建器索引从 1 开始（0 保留），按 `(tag, 内容)` 去重。支持 6 类条目：UTF8、INT、CLASS、FIELDREF、METHODREF、FUNCREF。类型用 UTF8 字符串表示（`"int" / "bool" / "void"` 或类名），不做描述符压缩。

### 4.2 指令发射与跳转回填

`CodeEmitter` 负责三件事：

1. 写字节码到 `ByteArrayOutputStream`。
2. 对 `if/goto` 记录 `Patch(operandPos, Label)`，`finish()` 时按 `offset = target - (operandPos + 2)` 回填 i16 相对偏移（基准为下一条指令地址）。
3. 按操作码表统计栈深度，得到 `max_stack`。语句边界处调用 `setStackDepth(0)` 校准分支合并后的线性高估。

### 4.3 关键代码生成模式

**表达式**（后序，结果留在栈顶）：`a + b * 2` → `iload a; iload b; iconst_2; imul; iadd`。

**比较**：生成布尔结果。例如 `a <= b`：

```
iload a
iload b
if_icmpgt L_false   // 取反跳转
iconst_1
goto L_end
L_false: iconst_0
L_end:
```

**短路**：`a && b` 在两个 `ifeq` 失败路径上汇聚到 `L_false`；`||` 对称使用 `ifne`。这保证 `false && expr` 不会求值 `expr`。

**控制流**：`if/else` 用 `IFEQ + GOTO` 双跳转；`while` 先 bind 循环头，末尾 `GOTO` 回填。

**调用**：顶层函数生成 `call #FUNCREF`；实例方法先压接收者再压实参，生成 `callvirt #METHODREF`；类方法内省略接收者时补 `aload 0`。非 void 调用才把返回值压回调用者栈。

**字段**：`getfield / putfield` 操作数为 FIELDREF 常量池索引；`putfield` 的栈顺序是先对象后值，与源码求值顺序一致。

### 4.4 序列化

`ClassFileWriter` 按规范写入：magic `0x5A424331`、version 1、常量池、类表、函数表、`entry_idx`，全部大端。

---

## 5. 运行时设计

### 5.1 类加载过程

`ClassFile.read(path)` 严格按格式顺序解析：`magic → version → 常量池 → 类表 → 函数表 → entry_idx`。`VM.load()` 将元数据装入方法区：

1. 为每个类创建 `ZClass`：计算字段偏移表 `fieldIndex`、方法表 `methods`、分配并零初始化 `staticFields`。
2. 将顶层函数登记到 `functions` 表（`ownerClass = "<top-level>"`）。
3. `VM.run()` 通过 `entry_idx` 找到 `FUNCREF`，取 `name_idx` 得到 `"main"`，定位 `MethodInfo` 并建帧执行。

**以 `examples/factorial.z` 为例**（编译输出：`类 1, 函数 2, 常量 14`）：

```
.zbc 头部：5a42 4331 0001 000f 0100 0563... → "ZBC1", v1, 15 个常量槽
首条常量：tag=1 UTF8, len=5, "count"  → 字段 count 的名字

加载结果：
  ZClass "Counter"
    fieldIndex = { count -> 0 }          // 对象内偏移 0
    methods    = { init -> MethodInfo, inc -> MethodInfo }
    staticFields = [ Integer(0) ]
  functions  = { factorial -> MethodInfo, main -> MethodInfo }
  entry      = FUNCREF("main", ret="void", params=[])
  main 帧：locals[0] 空闲，max_stack / max_locals 来自 .zbc
```

### 5.2 内存模型

| 区域 | 实现 | 内容 |
|---|---|---|
| 方法区 | `Map<String, ZClass>` + `Map<String, MethodInfo>` | 字段布局、方法表、静态字段区、字节码 |
| 堆 | `Heap`: `List<ZObject>` + `freeList` | `ZObject { ZClass cls; Object[] fields; boolean marked }` |
| 栈 | `ZStack`: `Deque<Frame>` | `Frame { pc; Object[] locals; Object[] stack; int sp }` |
| 值表示 | Java 对象统一承载 | `int/bool` → `Integer`（bool 为 0/1）；引用 → `ZObject`；零值引用 → `null` |

对象字段按声明顺序分配偏移，`new` 时按字段类型零初始化：`int/bool` 填 `Integer(0)`，引用字段填 `null`。字节码中引用零值可能以 `Integer(0)` 形式出现（`iconst_0 + astore`），VM 在 `astore / getfield / putfield / areturn / call` 边界统一归一化为 `null`。

**引用语义**：Z 引用就是 `ZObject` 的 Java 引用；赋值不复制对象，只复制引用。

### 5.3 函数调用过程

`call`（顶层函数）：

1. 读 FUNCREF → 得到函数名与参数数量。
2. 从调用者操作数栈弹出 N 个实参（逆序入参数组）。
3. 新建 `Frame`：`locals[0..N-1]` 放参数，其余槽为 `null`。
4. 递归调用 `execute(callee, args)`，用 `finally` 保证出栈。
5. 若 callee 返回类型非 `void`，把返回值压回调用者栈。

`callvirt`（实例方法）：

1. 读 METHODREF → 类名、方法名、参数数量。
2. 先弹实参，再弹接收者（因此 codegen 必须先压接收者）。
3. `receiver.cls.method(name)` 解析方法（用对象自身的类查表，为将来动态分派留接口）。
4. 构造 `fullArgs`：`fullArgs[0] = receiver`（即 `this`），参数从下标 1 开始。
5. 建帧执行，非 void 才压回返回值。

**示例**：`counter.inc()` 的字节码与执行

```
aload 1                  // counter（局部变量 slot 1）→ 栈: [ZObject]
callvirt #METHODREF      // Counter.inc() -> int，0 个实参 → 弹接收者
                         // 新帧 locals[0] = counter, pc = 0
print_int                // 返回值压回调用者栈后被打印
```

类方法内部的裸调用 `inc()` 由语义分析标注为 `Call.Kind.METHOD + ownerClass=当前类`，codegen 自动补 `aload 0`，因此与 `this.inc()` 生成相同代码。

**递归**：`factorial(5)` 每层递归产生一个新 `Frame`；v1 用 Java 递归实现调用栈。实测 `factorial.z` 的最大调用栈深度为 **6**（main + 5 层递归）。

### 5.4 执行引擎主循环

`VM.execute()` 是一个 `while(true)` + `switch(opcode)` 的解释循环：每次取 `code[pc++]`，按操作码修改帧的操作数栈、局部变量或 `pc`。跳转指令读取 i16 偏移并调整 `pc`；`return/ireturn/areturn` 结束当前帧。`-v/--trace` 选项会在 stderr 打印每条指令的帧名、pc、操作码与栈深，便于观察类加载与函数调用过程。

### 5.5 GC：标记-清除

**根集**：所有帧的 `locals`、操作数栈中尚未弹出的值，以及所有类的 `staticFields`。

**标记**：从根出发，对 `ZObject` 置 `marked = true`，递归遍历其引用字段。

**清除**：线性扫描堆，未标记对象置 `null` 并把槽位放回 `freeList`；已标记对象清标记位。

**触发**：v1 按分配计数（每 128 次且 free list 为空）触发 stop-the-world GC；正式实现应改为按空闲块不足触发，并加入 OOM 判定。

**实测**：`examples/gc_stress.z` 循环分配 300 个 `Box`，触发 1 次 GC，GC 后 `last` 指向的对象仍可访问，输出 `299`，存活对象 175 个。

---

## 6. 端到端示例

```bash
cd zlang
./mvnw clean verify
./run.sh examples/factorial.z
```

输出（真实运行结果）：

```
--- 编译 examples/factorial.z ---
编译成功: build/out.zbc (类 1, 函数 2, 常量 14)
--- 运行 build/out.zbc ---
11
120
1
2
```

`factorial.z` 同时覆盖：字段声明与 `this` 赋值、实例方法调用、顶层递归函数、算术优先级（`a + b * 2`）、`new` 对象分配与引用语义。

观察详细过程：

```bash
java -jar zvm/target/zvm.jar -v build/out.zbc 2>&1 | head -40
```

---

## 7. 当前功能清单

| 层次 | 已实现 |
|---|---|
| 词法 | 全部关键字、标识符、32 位整数、行/块注释、全部运算符、行列号 |
| 语法 | 完整 EBNF、优先级链、方法链 `a.f().g()`、`print` 语句、块与嵌套 |
| 语义 | 名字解析链、类型检查、参数匹配、入口检查、return 检查、槽分配 |
| 代码生成 | 全部 43 个操作码、常量池去重、跳转回填、短路、栈深统计、兜底返回 |
| 运行时 | .zbc 加载、方法区、栈帧、调用约定、对象堆、零初始化、引用语义 |
| GC | 标记-清除、根集扫描、free list 复用、trace 统计 |
| 工具 | Maven 多模块 + Wrapper、`run.sh`、JUnit 5 golden 测试、`-v` 执行轨迹 |

**v1 明确不支持**：继承、接口、多态、构造器、异常、数组、字符串、泛型、包、多线程、反射、JIT。

---

## 8. 测试验证

`./mvnw test` 运行全部测试（兼容脚本 `tests/run-tests.sh` 也可单独跑 golden 用例）：

- `zc` 模块：LexerTest（词法与位置）、ParserTest（优先级与 AST 形状）— 4 个用例。
- `zlang-tests` 模块：GoldenTest 通过 `@TestFactory` 动态发现 `examples/*.z`，用 `ProcessBuilder` 依次启动 `zc.Main`、`zvm.Main`，把真实输出与 `tests/golden/*.expected` 归一化换行后比对；另含 1 个类型错误负向用例 — 8 个用例。

当前结果：`Tests run: 12, Failures: 0, Errors: 0, Skipped: 0`，`BUILD SUCCESS`。

覆盖算术与优先级、比较与短路、while 循环、递归、类字段、方法参数、对象分配、GC 压力、语义错误拦截。

---

## 9. 后续迭代路线

| 阶段 | 内容 | 关键改动 |
|---|---|---|
| 1 | 构造器与 `new C(args)` | 语法允许参数；codegen 在 `new` 后自动 `callvirt init` |
| 2 | `null` 字面量与空指针检查 | 新增 `ACONST_NULL`；统一零值表示；显式 NPE 错误 |
| 3 | 异常机制 | `try/catch/throw`、异常表、栈展开、`athrow` 指令 |
| 4 | 数组 | `newarray / iaload / iastore / arraylength`，堆对象扩展为数组类型 |
| 5 | 继承与动态分派 | `extends`、方法表复制、`callvirt` 按 receiver 实际类查表 |
| 6 | 字符串与内建 String | 常量池 STRING 条目、字符串堆对象、内建方法 |
| 7 | 显式帧栈 | 用 `Deque<Frame>` 循环替代 Java 递归 `execute()`，避免宿主栈溢出 |
| 8 | GC 增强 | 分代、压缩、写屏障；按空闲块不足触发与 OOM 精确判定 |
| 9 | 调试支持 | 行号表、局部变量表、断点与单步、反汇编器 |
| 10 | 性能 | 热点方法 JIT（生成 Java 字节码或 MethodHandle）、内联缓存 |

---

## 10. 已知限制

- 非 `void` 函数只检查"存在 `return` 语句"，不保证所有路径覆盖；栈底追加兜底返回防止越界。
- 引用零值在字节码层用 `Integer(0)` 表示，在 VM 边界归一为 `null`；这是 v1 为兼容无 `null` 字面量作出的简化。
- GC 触发基于分配计数而非空闲块压力，属于演示实现。
- 方法名在类内唯一，不支持重载；静态字段在文件格式中保留，但 v1 语法不生成静态字段。
- `print_bool` 输出 `true` / `false` 文本，`print_int` 输出十进制整数。
