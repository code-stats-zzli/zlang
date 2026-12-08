# Z 语言：独立设计的极简面向对象语言

Z 是一门独立设计的静态类型语言，**用 Java 实现编译器（`zc`）与运行时（`zvm`）**。Z 有自己的关键字、文法、类型系统和二进制字节码格式，与 Java 语法没有继承关系。

```
Z 源码 (.z) --zc(Java)--> Z 字节码 (.zbc) --zvm(Java)--> 执行
```

核心能力：表达式（算术/比较/逻辑/字段/调用/`new`）、函数（参数/递归/调用栈）、语句控制流（`if/else`、`while`、`return`）、类（字段/方法/`this`/对象引用），以及运行时内存管理与标记-清除 GC。

---

## 快速开始

环境：JDK 9+（只需 `javac` 与 `jar`，无需 Maven/Gradle）。

```bash
cd zlang

# 1. 构建（生成 build/zc.jar 与 build/zvm.jar）
./build.sh

# 2. 一键编译并运行示例
./run.sh examples/factorial.z

# 3. 运行全部 golden 测试
./tests/run-tests.sh
```

`factorial.z` 的输出：

```
11
120
1
2
```

也可以分步执行：

```bash
java -jar build/zc.jar examples/factorial.z -o factorial.zbc
java -jar build/zvm.jar factorial.zbc

# 查看逐条指令与 GC 统计（输出到 stderr）
java -jar build/zvm.jar -v factorial.zbc
```

---

## 目录结构

```
zlang/
  spec/       语言规格与 .zbc 字节码格式
  zc/         Java 编译器：词法 → 语法 → 语义 → 代码生成
  zvm/        Java 运行时：类加载 → 内存模型 → 执行引擎 → GC
  examples/   可运行示例（7 个）
  tests/      golden 测试与期望输出
  DESIGN.md   详细设计文档（架构、内存模型、类加载/函数调用过程、迭代路线）
```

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

- 编译链路与运行时全链路可运行，7 个 golden 测试全绿。
- 支持规格中 v1 的全部核心功能，含标记-清除 GC 与执行轨迹。
- v1 不实现：继承、接口、多态、构造器、异常、数组、字符串、泛型、包、多线程、反射、JIT。详细迭代计划见 `DESIGN.md` 第 9 节。
