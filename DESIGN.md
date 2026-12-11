# Z 语言实现设计文档

## 1. 定位与总体契约

Z 是一门**独立设计**的静态类型、极简面向对象语言。Java 只是实现语言：编译器、字节码运行时与源码引擎都用 Java 编写，但 Z 有自己独立的关键字、文法、类型系统与二进制格式，与 Java 语法无继承关系。

```
编译模式：Z 源码 (.z) --zc--> Z 字节码 (.zbc) --zvm--> 执行
源码模式：Z 源码 / 目录 --zengine(解析 + 类型检查 + AST 解释)--> 执行
                     \------ 共享 zvm Heap / ZObject / GC ------/
```

**编译目录与运行目录的契约仍然只有 `.zbc`**：`z.compiler.format` 与 `z.runtime.classfile` 各自持有一份操作码常量表，通过 `spec/zbc-format.md` 对齐，代码层互不 import 对方格式。`z.engine` 是上层整合层，依赖前端与运行时，把两条路径统一在同一套静态语义与内存模型上。这样既保留编译产物的可分发性，又具备脚本引擎的即时加载/热重载能力。

---

## 2. 项目结构与构建

**单一 Maven 项目**，采用标准 Java 目录布局（`src/main/java` + `src/test/java`），按功能分包。一个 POM、一个产物 `target/z.jar`；不再拆成多个 Maven 模块。

```
z/
  pom.xml                        # 唯一 POM：Java 11 + JUnit 5 + shade fat jar
  mvnw / mvnw.cmd / .mvn/        # Maven Wrapper（首次运行自动下载 Maven 3.9.11）
  src/main/java/z/
    Launcher.java                # 统一启动器：java -jar z.jar（源码直跑示例）
    lang/                        # 【语言开发目录】词法 / AST / 语法 / 语义
      lexer/                     #   Token / TokenType / Lexer
      ast/                       #   Expr / Stmt / Decl 体系 + 访问者接口
      parser/Parser.java         #   递归下降
      sema/                      #   Type / SymbolTable / TypeChecker
    compiler/                    # 【编译目录】AST -> .zbc
      Main.java                  #   编译入口：z.compiler.Main input.z -o out.zbc
      ZCompileException.java     #   编译期异常
      codegen/                   #   ConstantPool / CodeEmitter / Label / CodeGenerator / ClassFileWriter
      format/                    #   Opcode / FieldInfo / MethodInfo / ClassInfo（写出侧）
    runtime/                     # 【运行目录】.zbc -> 执行
      Main.java                  #   运行入口：z.runtime.Main [-v] program.zbc
      classfile/                 #   ClassFile / ConstantPool / MethodInfo / FieldInfo / Opcode（解析侧）
      vm/                        #   ZClass / ZObject / Frame / ZStack / Heap / VM
      gc/MarkSweepGC.java        #   标记-清除（RootProvider 可插拔）
      natives/ZNative.java       #   print 内建（包名用 natives，因 native 是 Java 关键字）
    engine/                      # 【引擎整合目录】源码直跑 + 宿主 API
      Main.java                  #   源码直跑入口：z.engine.Main <source.z|目录> [--call ...]
      ZEngine.java               #   引擎 API：loadFile/loadDirectory/invoke/reload
      api/LoadResult.java        #   加载摘要
      interp/                    #   AstInterpreter / InterpFrame / ReturnSignal
      rt/                        #   SourceRuntime / AstClass
  src/test/java/z/
    lang/lexer/ / lang/parser/   # 前端单元测试
    engine/ZEngineTest.java      # 源码直跑 / 目录 / 热重载 / GC
    test/                        # GoldenTest / DualModeParityTest（端到端）
    demo/DynamicRenderDemo.java  # 动态渲染宿主演示
  examples/                      # 7 个可运行示例
  demos/dynamic-render/          # 按目录拆分 model.z / render.z / main.z
  tests/golden/                  # golden 期望输出
  spec/                          # 语言规格与 .zbc 字节码格式契约
  README.md / DESIGN.md
```

**构建**：父级只有一个 `pom.xml`，`./mvnw clean verify` 一次完成编译、测试与打包。`maven-jar-plugin` + `maven-shade-plugin` 生成带 `Main-Class: z.Launcher` 的 fat jar，所以：

- `java -jar target/z.jar` —— 启动器，直接加载源码示例（零参数）
- `java -cp target/z.jar z.compiler.Main ...` —— 编译入口
- `java -cp target/z.jar z.runtime.Main ...` —— 字节码运行入口
- `java -cp target/z.jar z.engine.Main ...` —— 源码直跑入口

四个入口共用同一份 class 与同一套依赖，通过主类区分，无需多模块或多 jar。

**为什么合并**：v1 把编译、运行、前端拆成多个 Maven 模块，虽然边界清晰，但带来三层 pom、reactor 顺序、跨模块 classpath 与 IDE 配置的额外成本；对一门单实现语言而言收益有限。合并后仍以 **package 分区** 保持同样的功能边界（`lang` / `compiler` / `runtime` / `engine`），目录即文档，新人可从 `src/main/java/z` 一眼看清四大功能块。需要拆回多模块时，按包边界切分即可，成本很低。

### 2.1 双执行模式与运行引擎设计

**共同前端**：两条路径都必须经过 `Lexer → Parser → TypeChecker`。语义分析把 `Expr.type`、`VarRef.kind/slot`、`Call.kind/ownerClass`、`FieldDecl.index`、`FnDecl.maxLocals` 等决策写回 AST，`CodeGenerator` 与 `AstInterpreter` 都只读这些结果，不再各自做名字解析。这是保证两种模式语义一致的关键。

**编译路径**：`z.compiler.Main` 生成 `.zbc` → `ClassFile.read` → 构建 `ZClass` 方法表 → `VM.execute` 按 `MethodInfo.code` 逐条解释。适合发布、独立部署和不需要源码的场景。

**源码路径**：`z.Launcher` / `ZEngine.loadFile/loadDirectory` → 解析并合并为单个 `Program` → `TypeChecker.check()` → `SourceRuntime` 从 AST 构造 `ZClass` 字段布局和方法表 → `AstInterpreter` 以 `ExprVisitor`/`StmtVisitor` 遍历执行。适合 zbox 浏览器侧脚本宿主、动态渲染和热重载。

**按目录加载规则**：递归收集 `*.z`，按路径字典序排序后依次解析；把各文件的 `classes` / `functions` 合并后做一次整体类型检查。跨文件引用（如 `main.z` 使用 `model.z` 的 `Counter` 与 `render.z` 的 `Renderer` 类）因此可直接解析；重复定义、缺少 `main` 等仍由 `TypeChecker` 统一报错。`demos/dynamic-render` 全部使用类 Java 语法，不依赖顶层函数级调用。

**共享内存模型**：`Heap`、`ZObject`、`ZClass` 由两条路径共用。`MarkSweepGC` 新增 `RootProvider`，字节码 VM 注册帧 locals/操作数栈为根，源码解释器注册 `InterpFrame.locals` 与当前语句的中间表达式结果为根；两者都扫描类静态字段。对象零初始化、引用语义、GC 回收行为一致。

**语义对齐要点**：

| 关注点 | 编译路径 | 源码路径 |
|---|---|---|
| 值表示 | `Integer(0/1)` 表示 int/bool，`ZObject` 表示引用，零值引用为 `null` | 相同 |
| 局部变量 | `MethodInfo.maxLocals` + slot | `FnDecl.maxLocals` + slot |
| 方法解析 | `callvirt` 按接收者类的方法表 | `ZObject.cls.name` → `AstClass.method` |
| 求值顺序 | 接收者先于实参 | 相同 |
| 短路求值 | `ifeq` 回填 | `&&`/`||` 分支求值 |
| 输出 | `print_int` / `print_bool` 内建 | `PrintStmt` 按表达式静态类型格式化 |
| GC 根 | 字节码帧 + 操作数栈 | 解释帧 + 临时表达式根 |

**引擎 API 与动态渲染循环**：`ZEngine.withOutput(sink)` 让宿主接管 `print`（例如生成 DOM 节点）；`invoke(name, args)` 等价于 JS 引擎的函数调用；`loadDirectory` 再次调用即热重载——旧运行时整体替换，新源码重新类型检查并构建运行时，宿主继续用同一 API 驱动渲染。热重载不保留旧栈帧状态，适合"重新渲染"语义，不做增量续跑。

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

**源码模式**不走 `.zbc`：`ZEngine` 合并源码 AST 并类型检查后，`SourceRuntime.buildClasses()` 用 `ClassFile.ClassInfo.of(...)` 从 `FieldDecl` / `FnDecl` 构造与字节码模式相同形状的 `ZClass`；方法体保存在 `AstClass.methods`（`FnDecl`），字节码方法表条目只作为签名占位。于是 `ZObject` 的字段布局与零初始化完全复用。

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
| 栈（字节码） | `ZStack`: `Deque<Frame>` | `Frame { pc; Object[] locals; Object[] stack; int sp }` |
| 栈（源码） | `Deque<InterpFrame>` | `InterpFrame { Object[] locals }` + `evalRoots` 临时表达式根 |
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

**源码模式调用**：`AstInterpreter.visitCall` 先求值接收者再求值实参（与 `callvirt` 顺序一致），顶层函数从 `sema.getFunctions()` 取 `FnDecl`，实例方法从 `receiver.cls.name` 对应的 `AstClass.methods` 取 `FnDecl`。`invoke()` 创建 `InterpFrame`，方法调用把接收者放入 `locals[0]`，参数从 `locals[1]` 开始；返回值通过内部 `ReturnSignal` 非局部返回。

**递归**：`factorial(5)` 每层递归产生一个新 `Frame`；v1 用 Java 递归实现调用栈。实测 `factorial.z` 的最大调用栈深度为 **6**（main + 5 层递归），编译与源码直跑一致。

### 5.4 执行引擎主循环

`VM.execute()` 是一个 `while(true)` + `switch(opcode)` 的解释循环：每次取 `code[pc++]`，按操作码修改帧的操作数栈、局部变量或 `pc`。跳转指令读取 i16 偏移并调整 `pc`；`return/ireturn/areturn` 结束当前帧。`-v/--trace` 选项会在 stderr 打印每条指令的帧名、pc、操作码与栈深，便于观察类加载与函数调用过程。

### 5.5 GC：标记-清除

**根集**：`RootProvider` 抽象统一两种模式。字节码模式为所有帧的 `locals`、操作数栈中尚未弹出的值；源码模式为所有 `InterpFrame.locals` 与当前语句的中间表达式结果（`evalRoots`）；两者都扫描所有类的 `staticFields`。

**标记**：从根出发，对 `ZObject` 置 `marked = true`，递归遍历其引用字段。

**清除**：线性扫描堆，未标记对象置 `null` 并把槽位放回 `freeList`；已标记对象清标记位。

**触发**：v1 按分配计数（每 128 次且 free list 为空）触发 stop-the-world GC；正式实现应改为按空闲块不足触发，并加入 OOM 判定。

**实测**：`examples/gc_stress.z` 循环分配 300 个 `Box`，触发 1 次 GC，GC 后 `last` 指向的对象仍可访问，输出 `299`，存活对象 175 个。

---

## 6. 端到端示例与执行整合

三种执行方式共用同一份源码与同一个 jar，输出逐字节一致：

```bash
cd z
./mvnw clean verify                 # 构建 + 28 个测试

# 方式一：统一启动器（IDEA 右键 Run 即等价于 java -jar）
java -jar target/z.jar

# 方式二：编译执行（分离编译与运行，可发布 .zbc）
java -cp target/z.jar z.compiler.Main examples/factorial.z -o out.zbc
java -cp target/z.jar z.runtime.Main out.zbc

# 方式三：源码直跑（无需生成字节码）
java -cp target/z.jar z.engine.Main examples/factorial.z

# 动态渲染：按目录加载 + 热重载
bash ./demos/run-demo.sh
```

`factorial.z` 输出（三种方式一致）：

```
11
120
1
2
```

它同时覆盖：字段声明与 `this` 赋值、实例方法调用、顶层递归函数、算术优先级（`a + b * 2`）、`new` 对象分配与引用语义。

**执行整合要点**：`src/main/java/z` 下四大功能包流水线式协作——`lang` 提供前端与语义决策；`compiler` 把决策固化为 `.zbc`；`runtime` 解释 `.zbc` 并管理堆/GC；`engine` 跳过字节码直接用 AST 解释，但复用 `runtime` 的 `Heap`/`ZObject`/`ZClass`。`Launcher` 位于根包，把最常用的源码直跑路径做成零参数入口。IDEA 运行配置 `Z1`–`Z5` 分别映射这些主类。

详细指令轨迹：

```bash
java -cp target/z.jar z.runtime.Main -v out.zbc 2>&1 | head -40
```

## 7. 语言特点与当前能力

### 7.1 语言特点

- **独立语言，不继承 Java 语法**：自有关键字（`fn` / `var` / `class` / `this` / `new` / `print` 等）、自有 EBNF 与 `.zbc` 二进制格式；返回类型用 `->`，语句必须显式 `;`。
- **静态类型**：只有 `int`、`bool`、类引用三种值类型（`void` 仅作返回类型）；`bool` 运行时用 `0/1` 复用整数指令；类型错误在编译/加载期拦截，不拖到运行期。
- **表达式驱动**：算术、比较、逻辑、字段访问、方法调用、`new` 都是表达式；`&&`/`||` 短路求值；优先级由文法层级保证。
- **函数与调用栈**：`fn` 定义、参数、返回值、递归；槽式局部变量；`call`/`callvirt` 两种调用约定。
- **语句与控制流**：`var` 声明、赋值、`if/else`、`while`、`return`、块与嵌套。
- **极简面向对象**：`class` = 字段 + 方法；`this`；`new C()` 零初始化后由显式 `init` 赋值；对象为引用语义；无继承/接口/构造器/多态。
- **双执行模式**：同一份源码可编译为 `.zbc` 由 VM 执行，也可由引擎直接 AST 解释；两者共享静态语义与内存模型。
- **面向嵌入**：引擎 API 支持按目录加载、宿主接管 `print`、函数调用 `invoke`、整程序热重载——可作为 zbox 浏览器侧的脚本运行内核。

### 7.2 能力清单

| 层次 | 已实现 |
|---|---|
| 词法 | 全部关键字、标识符、32 位整数、行/块注释、全部运算符、行列号 |
| 语法 | 完整 EBNF、优先级链、方法链 `a.f().g()`、`print` 语句、块与嵌套 |
| 语义 | 名字解析链、类型检查、参数匹配、入口检查、return 检查、槽分配 |
| 代码生成 | 全部 43 个操作码、常量池去重、跳转回填、短路、栈深统计、兜底返回 |
| 运行时（字节码） | .zbc 加载、方法区、栈帧、调用约定、对象堆、零初始化、引用语义 |
| 运行时（源码） | AST 解释器、按目录合并、`invoke` API、热重载、共享堆与 GC |
| GC | 标记-清除、可插拔根集、free list 复用、trace 统计 |
| 工具 | 单模块 Maven + Wrapper、统一 fat jar、`Launcher` 启动器、IDEA 运行配置 Z1–Z5、JUnit 5 golden/双模式测试、`-v` 执行轨迹 |

**v1 明确不支持**：继承、接口、多态、构造器、异常、数组、字符串、泛型、包、多线程、反射、JIT。

## 8. 测试验证

`./mvnw verify` 一次运行全部测试（兼容脚本 `tests/run-tests.sh` 也可单独跑 golden 用例）：

- `z.lang` 包：LexerTest（词法与位置）、ParserTest（优先级与 AST 形状）— 4 个用例。
- `z.engine` 包：ZEngineTest 用 `@TestFactory` 让 7 个示例的源码直跑输出与 golden 对齐；另测目录加载、`invoke`、热重载与共享堆 GC — 9 个用例。
- `z.test` 包：GoldenTest 通过 `@TestFactory` 动态发现 `examples/*.z`，用 `ProcessBuilder` 依次启动 `z.compiler.Main`、`z.runtime.Main` 并与 golden 比对（含 1 个类型错误负向用例）；DualModeParityTest 对同一源码分别走编译执行与源码直跑并直接比对输出 — 15 个用例。

当前结果：合计 **28 个用例全绿**（4 + 9 + 15），`FAILURES: 0, ERRORS: 0`，`BUILD SUCCESS`。

覆盖算术与优先级、比较与短路、while 循环、递归、类字段、方法参数、对象分配、GC 压力、语义错误拦截、双模式一致性、目录加载与热重载。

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
| 11 | zbox 宿主桥 | `HostBinding` 注册外部函数；`emit(node)` / `on(event, fn)` 让 Z 代码直接驱动 DOM，Java/JS 宿主提供实现 |
| 12 | 字符串与模板 | 配合阶段 6 增加字符串字面量与模板插值，渲染函数可直接返回 HTML 片段 |
| 13 | 增量重载 | 按文件粒度替换 AST 节点并保留宿主状态；当前实现是整程序重载，不做续跑 |

> 阶段 11-13 面向"浏览器 JS 语言式动态渲染"目标：Z 仍保持静态类型，宿主通过 `ZEngine.invoke` / `HostBinding` 与 DOM 交互；编译模式继续作为发布路径，源码模式作为开发/热更新路径。

---

## 10. 已知限制

- 非 `void` 函数只检查"存在 `return` 语句"，不保证所有路径覆盖；栈底追加兜底返回防止越界。
- 引用零值在字节码层用 `Integer(0)` 表示，在 VM 边界归一为 `null`；这是 v1 为兼容无 `null` 字面量作出的简化。
- GC 触发基于分配计数而非空闲块压力，属于演示实现。
- 方法名在类内唯一，不支持重载；静态字段在文件格式中保留，但 v1 语法不生成静态字段。
- `print_bool` 输出 `true` / `false` 文本，`print_int` 输出十进制整数。
