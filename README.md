# Z 语言：独立设计的极简面向对象语言

Z 是一门独立设计的静态类型语言，**用 Java 实现编译器（`zc`）与运行时（`zvm`）**，并提供源码运行引擎（`zengine`）。Z 有自己的关键字、文法、类型系统和二进制字节码格式，与 Java 语法没有继承关系。

```
编译模式：Z 源码 (.z) --zc--> Z 字节码 (.zbc) --zvm--> 执行
源码模式：Z 源码 (.z) 或目录 --zengine(解析+类型检查+AST 解释)--> 执行
```

两条路径共享同一份前端语义与同一套堆/对象模型：类型检查、slot 分配、方法归属一次完成，后续可走字节码或 AST 解释。源码模式面向 zbox 浏览器侧脚本宿主、热重载与动态渲染。

核心能力：表达式（算术/比较/逻辑/字段/调用/`new`）、函数（参数/递归/调用栈）、语句控制流（`if/else`、`while`、`return`）、类（字段/方法/`this`/对象引用），以及运行时内存管理与标记-清除 GC。

---

## 快速开始（Maven）

环境：JDK 11+。项目自带 **Maven Wrapper**，无需全局安装 Maven；首次运行会自动下载 Maven 3.9.11。

```bash
cd zlang

# 1. 构建并运行全部测试（推荐入口）
./mvnw clean verify

# 2. 一键编译并运行示例
./run.sh examples/factorial.z

# 3. 源码直跑（无需生成 .zbc）
java -jar zengine/target/zengine.jar examples/factorial.z

# 4. 按目录加载并调用单个函数（动态渲染常用）
java -jar zengine/target/zengine.jar demos/dynamic-render --call render 4

# 5. 只跑测试 / 只打包
./mvnw test
./mvnw package
```

Windows 可用 `mvnw.cmd clean verify`。若已安装 Maven，直接 `mvn clean verify` 亦可。

`factorial.z` 的输出：

```
11
120
1
2
```

分步执行（Maven 产物带 `Main-Class` 清单）：

```bash
java -jar zc/target/zc.jar examples/factorial.z -o factorial.zbc
java -jar zvm/target/zvm.jar factorial.zbc

# 查看逐条指令与 GC 统计（输出到 stderr）
java -jar zvm/target/zvm.jar -v factorial.zbc
```

> `zengine.jar` 是包含 zc/zvm 的 fat jar，可直接 `java -jar`。
> 兼容保留：旧的 `./build.sh` / `./tests/run-tests.sh` 仍可用，生成 `build/zc.jar` 与 `build/zvm.jar`；`run.sh` 会优先使用 Maven 产物。

---

## 在 IntelliJ IDEA 中运行

项目已内置 5 个运行配置（`Settings` 不用改，打开项目后出现在顶部运行下拉框）。**直接选对应配置点运行即可**：

| 配置 | Main class | 作用 |
|---|---|---|
| `Z5 启动器（源码直跑示例）` | `zengine.ZLauncher` | **推荐**：无参数直接加载源码运行示例，零配置 |
| `Z1 编译 factorial (zc.Main)` | `zc.Main` | 把 `examples/factorial.z` 编译为 `out.zbc` |
| `Z2 运行字节码 (zvm.Main)` | `zvm.Main` | 运行上一步生成的 `out.zbc` |
| `Z3 源码直跑 factorial (zengine.Main)` | `zengine.Main` | 不生成字节码，直接解释执行源码 |
| `Z4 动态渲染热重载演示 (DynamicRenderDemo)` | `DynamicRenderDemo` | 按目录加载 + 热重载演示 |

**启动类 `zengine.ZLauncher`** 是专为 IDE 设计的一键入口（`zengine/src/main/java/zengine/ZLauncher.java`）：

- **无参数直接运行**：加载一段内置 Z 源码 + `examples/factorial.z`，输出 `11 / 120 / 1 / 2` 及运行时统计。
- **自动定位项目根**：从当前目录向上找 `pom.xml` + `examples/`，所以无论 IDEA 工作目录设为项目根还是子模块，都能找到示例。
- **Program arguments 可切模式**（在运行配置里填，或命令行传）：
  - （空）—— 内置源码 + factorial.z
  - `factorial.z` —— 运行 examples 下指定示例
  - `--all` —— 依次运行全部 7 个示例
  - `--dir demos/dynamic-render` —— 按目录加载并运行 main
  - `--demo` —— 动态渲染演示（DOM 片段 + `invoke("render", 4)`）
  - `--help` —— 帮助

> **报错 `找不到或无法加载主类 IDEA` / `ClassNotFoundException: IDEA` 的原因**：某个运行配置的「Main class」被填成了字面量 `IDEA`（不是 Java 类）。删掉那个配置，改用上面内置的 Z1–Z5 之一即可。Main class 必须是实际存在的类全限定名，如 `zengine.ZLauncher` / `zc.Main` / `zvm.Main`。

其他 IDEA 注意事项：

1. **打开方式**：`File → Open` 选择项目根目录 `zlang/`，IDEA 会自动识别为 Maven 多模块工程（父 POM + 4 个子模块）。首次打开会触发 Maven 导入，等待完成。
2. **JDK**：`Project SDK` 选 JDK 11+（本机 `jdk-19` 即可）。项目 `maven.compiler.release=11`，用更高版本 JDK 编译也没问题。
3. **Z4 找不到 `DynamicRenderDemo`**：该类位于 `demos/`（默认包），已通过 `zengine/pom.xml` 的 build-helper 挂到测试源码根。若报找不到，先执行一次 `./mvnw test-compile`（或右键根 `pom.xml` → `Maven → Reload Project`），让 IDEA 刷新源码根后再运行。
4. **工作目录**：4 个配置的 working directory 都是 `$PROJECT_DIR$`，所以示例路径写法与命令行一致。

---

## 目录结构

```
zlang/
  pom.xml          父 POM：多模块、Java 11、JUnit 5 版本管理
  mvnw / mvnw.cmd  Maven Wrapper（无需安装 Maven）
  .mvn/wrapper/    Wrapper 配置与 jar
  zc/              Maven 模块：编译器（词法 → 语法 → 语义 → 代码生成）
  zvm/             Maven 模块：字节码运行时（类加载 → 内存模型 → 执行引擎 → GC）
  zengine/         Maven 模块：源码直跑引擎（AST 解释器 + 目录加载 + 热重载 API）
  zlang-tests/     Maven 模块：golden、双模式一致性与 CI 端到端测试
  spec/            语言规格与 .zbc 字节码格式
  examples/        可运行示例（7 个）
  demos/           按目录组织的动态渲染演示（Z 源码 + Java 宿主）
  tests/           golden 期望输出（Maven 测试读取）
  DESIGN.md        详细设计文档（架构、内存模型、类加载/函数调用过程、迭代路线）
```

Maven reactor 顺序：`zlang-parent → zc → zvm → zengine → zlang-tests`。产物为 `zc/target/zc.jar`、`zvm/target/zvm.jar`、`zengine/target/zengine.jar`（fat jar）。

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

`demos/dynamic-render/` 把一个程序拆到三个文件：`model.z`（类）、`render.z`（渲染函数）、`main.z`（入口）。引擎按目录合并、统一做类型检查，再执行：

```bash
bash ./demos/run-demo.sh
```

演示输出：

```
--- 初次加载 ---
LoadResult{mode='source', files=3, classes=1, functions=2, reload=0}
<div class="z-value">11</div>
--- 热重载后 ---
LoadResult{mode='source', files=3, classes=1, functions=2, reload=1}
<div class="z-value">17</div>
```

Java 宿主 `demos/DynamicRenderDemo.java` 演示了 zbox 浏览器侧的典型用法：接管 `print` 输出为 DOM 片段、按目录加载、修改 `render.z` 后热重载、调用 `invoke("render", ...)`。Z 侧保持静态类型，渲染逻辑更新不需要重新编译整个程序。

---

## 测试结构

`./mvnw test` 共 **28 个用例，全部通过**：

- **zc 模块（4 个）**：`LexerTest` 验证 token 序列、字面量值与行列号；`ParserTest` 验证 `a + b * 3` 优先级链、`&&`/`||` 优先级、`new` 表达式的 AST 形状。
- **zengine 模块（9 个）**：7 个示例的源码直跑输出与 golden 一致；按目录加载 + `invoke` + 热重载；`gc_stress` 触发共享堆 GC。
- **zlang-tests 模块（15 个）**：`GoldenTest` 用子进程真实调用 `zc.Main` → `zvm.Main`（8 个，含 1 个类型错误负向用例）；`DualModeParityTest` 对同一源码分别走编译执行与源码直跑并逐字节比对（7 个）。

端到端测试走真实进程和 `.zbc` 文件，覆盖模块间契约、退出码与跨平台换行差异；双模式一致性测试保证两条执行路径不漂移。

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
- `spec/zbc-format.md` — 二进制格式与 43 条指令的契约
- `DESIGN.md` — 详细设计：架构分层、访问者 AST、代码生成策略、**内存模型**、**类加载过程**、**函数调用过程**、GC、当前功能与后续迭代路线

---

## 当前状态

- Maven 多模块构建通过，28 个测试全绿（4 个前端 + 9 个引擎 + 15 个端到端/双模式一致性）。
- 同时支持编译执行与源码直跑，两条路径共享类型系统与内存模型；目录加载、热重载、动态渲染演示可用。
- 支持规格中 v1 的全部核心功能，含标记-清除 GC 与执行轨迹。
- v1 不实现：继承、接口、多态、构造器、异常、数组、字符串、泛型、包、多线程、反射、JIT。详细迭代计划见 `DESIGN.md` 第 9 节。
