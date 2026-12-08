# Z 语言：独立设计的极简面向对象语言

Z 是一门独立设计的静态类型语言，**用 Java 实现编译器（`zc`）与运行时（`zvm`）**。Z 有自己的关键字、文法、类型系统和二进制字节码格式，与 Java 语法没有继承关系。

```
Z 源码 (.z) --zc(Java)--> Z 字节码 (.zbc) --zvm(Java)--> 执行
```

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

# 3. 只跑测试 / 只打包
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

> 兼容保留：旧的 `./build.sh` / `./tests/run-tests.sh` 仍可用，生成 `build/zc.jar` 与 `build/zvm.jar`；`run.sh` 会优先使用 Maven 产物。

---

## 目录结构

```
zlang/
  pom.xml          父 POM：多模块、Java 11、JUnit 5 版本管理
  mvnw / mvnw.cmd  Maven Wrapper（无需安装 Maven）
  .mvn/wrapper/    Wrapper 配置与 jar
  zc/              Maven 模块：编译器（词法 → 语法 → 语义 → 代码生成）
  zvm/             Maven 模块：运行时（类加载 → 内存模型 → 执行引擎 → GC）
  zlang-tests/     Maven 模块：JUnit 5 golden 测试（子进程端到端）
  spec/            语言规格与 .zbc 字节码格式
  examples/        可运行示例（7 个）
  tests/           golden 期望输出（Maven 测试读取）
  DESIGN.md        详细设计文档（架构、内存模型、类加载/函数调用过程、迭代路线）
```

Maven reactor 顺序：`zlang-parent → zc → zvm → zlang-tests`。产物为 `zc/target/zc.jar`、`zvm/target/zvm.jar`。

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

---

## 测试结构

`./mvnw test` 共 12 个用例：

- **zc 模块（4 个）**：`LexerTest` 验证 token 序列、字面量值与行列号；`ParserTest` 验证 `a + b * 3` 优先级链、`&&`/`||` 优先级、`new` 表达式的 AST 形状。
- **zlang-tests 模块（8 个）**：`GoldenTest` 用 `@TestFactory` 动态发现 `examples/*.z`，通过子进程真实调用 `zc.Main` → `zvm.Main`，将输出与 `tests/golden/*.expected` 比对；另含 1 个类型错误负向用例（应编译失败）。

端到端测试走真实进程和 `.zbc` 文件，覆盖模块间契约、退出码与跨平台换行差异。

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

- Maven 多模块构建通过，12 个测试全绿（4 个 zc 前端单元测试 + 8 个 golden/负向端到端测试）。
- 支持规格中 v1 的全部核心功能，含标记-清除 GC 与执行轨迹。
- v1 不实现：继承、接口、多态、构造器、异常、数组、字符串、泛型、包、多线程、反射、JIT。详细迭代计划见 `DESIGN.md` 第 9 节。
