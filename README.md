# Z 语言：独立设计的极简面向对象语言

Z 是一门独立设计的**静态类型**语言，**用 Java 实现**：编译器、字节码运行时与源码直跑引擎全部在同一个 Java 项目里，但 Z 有自己独立的关键字、文法、类型系统和二进制字节码格式，与 Java 语法无继承关系。

```
编译模式：Z 源码 (.z) --z.compiler.Main--> Z 字节码 (.zbc) --z.runtime.Main--> 执行
源码模式：Z 源码 (.z) 或目录 --z.engine.Main / Launcher(解析+类型检查+AST 解释)--> 执行
                              \-------- 共享同一套 Heap / ZObject / GC --------/
```

两条路径共享同一份前端语义与内存模型：类型检查、slot 分配、方法归属一次完成，后续可走字节码或 AST 解释。源码模式面向 zbox 浏览器侧脚本宿主、热重载与动态渲染。

---

## 快速开始（单模块 Maven）

环境：JDK 11+。项目自带 **Maven Wrapper**，无需全局安装 Maven；首次运行自动下载 Maven 3.9.11。

```bash
cd z

# 1. 构建并运行全部测试（推荐入口）
./mvnw clean verify

# 2. 一键启动（零参数，直接加载源码运行示例）
java -jar target/z.jar

# 3. 编译执行：源码 -> 字节码 -> 运行
java -cp target/z.jar z.compiler.Main examples/factorial.z -o out.zbc
java -cp target/z.jar z.runtime.Main out.zbc

# 4. 源码直跑（无需生成 .zbc）
java -cp target/z.jar z.engine.Main examples/factorial.z

# 5. 按目录加载并调用单个函数（动态渲染常用）
java -cp target/z.jar z.engine.Main demos/dynamic-render --call render 4

# 6. 只跑测试 / 只打包
./mvnw test
./mvnw package
```

Windows 可用 `mvnw.cmd`。`factorial.z` 的输出：

```
11
120
1
2
```

> **一个 jar，四个入口**：`target/z.jar` 是包含全部代码的 fat jar，`Main-Class` 为 `z.Launcher`；其余入口用 `java -cp` 指定主类即可，无需多模块或多 jar。

---

## 在 IntelliJ IDEA 中运行

项目已内置 5 个运行配置（打开项目后出现在顶部运行下拉框）：

| 配置 | Main class | 作用 |
|---|---|---|
| `Z5 启动器（源码直跑示例）` | `z.Launcher` | **推荐**：无参数直接加载源码运行示例 |
| `Z1 编译 factorial` | `z.compiler.Main` | 把 `examples/factorial.z` 编译为 `out.zbc` |
| `Z2 运行字节码` | `z.runtime.Main` | 运行上一步生成的 `out.zbc` |
| `Z3 源码直跑 factorial` | `z.engine.Main` | 不生成字节码，直接解释执行源码 |
| `Z4 动态渲染热重载演示` | `z.demo.DynamicRenderDemo` | 按目录加载 + 热重载演示 |

**启动类 `z.Launcher`**（`src/main/java/z/Launcher.java`）是专为 IDE 设计的一键入口：

- 无参数运行：加载内置源码 + `examples/factorial.z`；自动定位项目根（向上找 `pom.xml` + `examples/`），不依赖工作目录。
- Program arguments 可切模式：`<示例名.z>` / `--all` / `--dir demos/dynamic-render` / `--demo` / `--help`。

> 若报 `找不到或无法加载主类 IDEA`：那是某个旧运行配置的「Main class」被填成了字面量 `IDEA`。删掉它，改用上面内置的 Z1–Z5 配置。

其他 IDEA 注意事项：

1. `File → Open` 选择项目根目录 `z/`，IDEA 识别为**单模块** Maven 项目（只有一个 `pom.xml`）。
2. `Project SDK` 选 JDK 11+。
3. 4 个 Z 配置的 working directory 为 `$PROJECT_DIR$`。

---

## 语言特点与能力

### 语言特点

- **独立语言**：自有关键字（`fn` / `var` / `class` / `this` / `new` / `print`）、自有 EBNF 与 `.zbc` 格式；返回类型用 `->`，语句显式分号结尾。
- **静态类型**：`int` / `bool` / 类引用三种类型（`void` 仅作返回类型）；`bool` 用 `0/1` 复用整数指令；类型错误在编译/加载期拦截。
- **表达式驱动**：算术、比较、逻辑、字段访问、方法调用、`new` 均为表达式；`&&`/`||` 短路；优先级由文法层级保证。
- **函数与调用栈**：`fn` 定义、参数、返回值、递归；槽式局部变量；`call` / `callvirt` 两种调用约定。
- **控制流**：`var` 声明、赋值、`if/else`、`while`、`return`、块与嵌套。
- **极简 OOP**：`class` = 字段 + 方法；`this`；`new C()` 零初始化后显式 `init`；引用语义；无继承/接口/构造器/多态。
- **双执行模式**：同一源码可编译为 `.zbc` 执行，也可 AST 直接解释；共享静态语义与内存模型。
- **面向嵌入**：按目录加载、宿主接管 `print`、`invoke` 调用函数、整程序热重载，可作 zbox 浏览器侧脚本内核。

### 能力清单

| 层次 | 已实现 |
|---|---|
| 词法 | 全部关键字、标识符、32 位整数、行/块注释、全部运算符、行列号 |
| 语法 | 完整 EBNF、优先级链、方法链 `a.f().g()`、`print` 语句、块与嵌套 |
| 语义 | 名字解析链、类型检查、参数匹配、入口检查、return 检查、槽分配 |
| 代码生成 | 43 个操作码、常量池去重、跳转回填、短路、栈深统计、兜底返回 |
| 运行时（字节码） | .zbc 加载、方法区、栈帧、调用约定、对象堆、零初始化、引用语义 |
| 运行时（源码） | AST 解释器、按目录合并、`invoke` API、热重载、共享堆与 GC |
| GC | 标记-清除、可插拔根集、free list 复用、trace 统计 |
| 工具 | 单模块 Maven + Wrapper、统一 fat jar、`Launcher` 启动器、IDEA 配置 Z1–Z5、JUnit 5 golden/双模式测试、`-v` 执行轨迹 |

**v1 不实现**：继承、接口、多态、构造器、异常、数组、字符串、泛型、包、多线程、反射、JIT。详细迭代计划见 `DESIGN.md` 第 9 节。

---

## 目录结构

```
z/
  pom.xml                   唯一 POM（单模块：Java 11 + JUnit 5 + shade fat jar）
  mvnw / mvnw.cmd           Maven Wrapper
  src/main/java/z/
    Launcher.java           统一启动器（java -jar 入口）
    lang/                   语言开发目录：lexer / ast / parser / sema
    compiler/               编译目录：Main / codegen / format（.zbc 写出）
    runtime/                运行目录：Main / classfile / vm / gc / natives
    engine/                 引擎整合目录：ZEngine / interp / rt / api / Main
  src/test/java/z/
    lang/ ... / engine/ ... / test/ ... / demo/ ...
  examples/                 7 个可运行示例
  demos/dynamic-render/     按目录组织的动态渲染演示（Z 源码 + Java 宿主）
  tests/golden/             golden 期望输出
  spec/                     语言规格与 .zbc 字节码格式契约
  README.md / DESIGN.md
```

四大功能包即功能分区：`lang`（语言开发）、`compiler`（编译）、`runtime`（运行）、`engine`（引擎整合），目录即文档。

---

## 示例

| 文件 | 覆盖内容 |
|---|---|
| `examples/hello.z` | 最小入口与 `print` |
| `examples/arith.z` | 算术、优先级、常量池 `ldc` |
| `examples/logic.z` | 比较、逻辑运算、短路求值 |
| `examples/loop.z` | `while` 循环与跳转回填 |
| `examples/factorial.z` | 递归函数 + 类 + 对象 + 字段 + 实例方法 |
| `examples/class_field.z` | 多参数方法、方法链、字段读写 |
| `examples/gc_stress.z` | 大量对象分配与 GC 验证 |

### 按目录加载与动态渲染演示

`demos/dynamic-render/` 把程序拆到三个文件：`model.z`（类）、`render.z`（渲染函数）、`main.z`（入口）。引擎按目录合并、统一类型检查，再执行：

```bash
bash ./demos/run-demo.sh
```

演示输出：

```
--- 初次加载 ---
<div class="z-value">11</div>
--- 热重载后 ---
<div class="z-value">17</div>
```

Java 宿主 `z.demo.DynamicRenderDemo`（`src/test/java/z/demo/`）演示 zbox 浏览器侧典型用法：接管 `print` 为 DOM 片段、按目录加载、修改 `render.z` 后热重载。Z 侧保持静态类型，渲染逻辑更新无需重编译整个程序。

---

## 测试结构

`./mvnw test` 共 **28 个用例，全部通过**：

- `z.lang`（4）：`LexerTest` 验证 token 与行列号；`ParserTest` 验证优先级链与 AST 形状。
- `z.engine`（9）：7 个示例源码直跑与 golden 一致；目录加载 + `invoke` + 热重载；`gc_stress` 共享堆 GC。
- `z.test`（15）：`GoldenTest` 子进程调用 `z.compiler.Main` → `z.runtime.Main`（8）；`DualModeParityTest` 同一源码编译执行与源码直跑逐字节比对（7）。

端到端测试走真实进程和 `.zbc` 文件，覆盖模块间契约、退出码与跨平台换行差异；双模式一致性测试防止两条路径漂移。

---

## 代码一览

```z
class Counter {
    var count: int;

    fn init() {
        this.count = 0;
    }

    fn inc() -> int {
        this.count = this.count + 1;
        return this.count;
    }
}

fn factorial(n: int) -> int {
    if (n <= 1) {
        return 1;
    }
    return n * factorial(n - 1);
}

fn main() {
    var a: int = 3;
    var b: int = 4;
    var c: int = a + b * 2;
    print(c);              // 11
    print(factorial(5));   // 120

    var counter: Counter = new Counter();
    counter.init();
    print(counter.inc());  // 1
    print(counter.inc());  // 2
}
```

---

## 文档

- `spec/Z-Language.md` — 完整语言规格（词法、EBNF、语义规则）
- `spec/zbc-format.md` — 二进制格式与 43 条指令契约
- `DESIGN.md` — 详细设计：单模块架构、四大功能包、语言特点与能力、内存模型、类加载/函数调用过程、GC、执行整合、迭代路线

---

## 当前状态

- 单 Maven 项目构建通过，28 个测试全绿（4 前端 + 9 引擎 + 15 端到端/双模式一致性）。
- 一个 `target/z.jar` 提供四个入口，统一启动器零参数可直接运行源码示例。
- 同时支持编译执行与源码直跑，共享类型系统与内存模型；目录加载、热重载、动态渲染演示可用。
- 详细语言特点、能力清单与迭代路线见上文及 `DESIGN.md`。
