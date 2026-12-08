# Z 语言规格（v1）

## 0. 定位

Z 是一门**独立设计**的静态类型、极简面向对象语言。Java 只是实现语言：编译器 `zc` 与运行时 `zvm` 均用 Java 编写。Z 拥有自己的关键字、文法、类型系统与二进制字节码格式，与 Java 语法无继承关系。

```
Z 源码 (.z) --zc(Java)--> Z 字节码 (.zbc) --zvm(Java)--> 执行
```

保留四个核心特征：

| 特征 | 体现 |
|---|---|
| 表达式 | 算术、比较、逻辑、字段访问、方法调用、`new` |
| 函数 | `fn` 定义、参数、返回值、递归、调用栈 |
| 多步组织 | 语句、块、`if/else`、`while`、`return` |
| 类 | 字段 + 方法、`this`、对象分配、引用语义 |

## 1. 设计取舍

- 用 `fn` 而非 `static void`；用 `var` 声明局部变量。
- 返回类型用 `->`，无返回值时省略。
- 语句结尾必须有 `;`，不做自动分号插入。
- 基本类型只有 `int`、`bool` 和类引用；`bool` 运行时用 `0/1` 表示。
- 无继承、接口、泛型、异常、数组、字符串（v1）。
- 类无构造器：`new C()` 后字段零初始化，由显式 `init()` 方法初始化。

## 2. 词法

| 类别 | 内容 |
|---|---|
| 关键字 | `fn var class if else while return true false this new int bool void print` |
| 标识符 | 字母/下划线开头，后接字母数字下划线 |
| 整数字面量 | 十进制，32 位有符号 |
| 运算符 | `+ - * / % == != < <= > >= && || ! = -> .` |
| 分隔符 | `( ) { } ; , :` |
| 注释 | `//` 行注释，`/* */` 块注释 |

## 3. 文法（EBNF）

```ebnf
Program     := TopDecl*
TopDecl     := ClassDecl | FnDecl

ClassDecl   := 'class' Ident '{' Member* '}'
Member      := FieldDecl | FnDecl
FieldDecl   := 'var' Ident ':' Type ';'

FnDecl      := 'fn' Ident '(' ParamList? ')' ('->' Type)? Block
ParamList   := Param (',' Param)*
Param       := Ident ':' Type
Type        := 'int' | 'bool' | 'void' | Ident

Block       := '{' Stmt* '}'
Stmt        := VarDecl ';'
             | LValue '=' Expr ';'
             | 'if' '(' Expr ')' Stmt ('else' Stmt)?
             | 'while' '(' Expr ')' Stmt
             | 'return' Expr? ';'
             | ExprStmt ';'
             | Block

VarDecl     := 'var' Ident ':' Type ('=' Expr)?
LValue      := Ident | Expr '.' Ident
ExprStmt    := Expr          // 语义上只允许方法调用 / print

Expr        := LogicOr
LogicOr     := LogicAnd ('||' LogicAnd)*
LogicAnd    := Equality ('&&' Equality)*
Equality    := Relational (('==' | '!=') Relational)*
Relational  := Additive (('<' | '<=' | '>' | '>=') Additive)*
Additive    := Multiplicative (('+' | '-') Multiplicative)*
Multiplicative := Unary (('*' | '/' | '%') Unary)*
Unary       := ('!' | '-') Unary | Postfix
Postfix     := Primary ('.' Ident | '(' Args? ')')*
Primary     := IntLit | 'true' | 'false' | Ident | 'this'
             | '(' Expr ')' | 'new' Ident '(' ')'
Args        := Expr (',' Expr)*
```

优先级由文法层级保证：`a + b * 2` 解析为 `a + (b * 2)`。方法链 `a.f().g()` 由 `Postfix` 左递归支持。

## 4. 语义规则

1. **名字解析顺序**：局部变量 → 当前类字段 → 当前类方法 → 顶层函数 → 报错。`this` 仅在类方法内合法。
2. **类型规则**：`int` 只能与 `int` 运算；`bool` 仅用于条件、`!`、`&&`、`||`、`==/!=`；类引用只能同类型赋值或与 `null` 比较（v1 无 `null` 字面量，引用默认零值视为空）。
3. **调用**：实参数量与类型必须与形参完全一致。
4. **入口**：必须存在顶层 `fn main() { ... }`。
5. **字段访问**：`expr.f` 中 `expr` 必须是含字段 `f` 的类类型。
6. **返回**：非 `void` 函数所有路径必须 `return`（v1 做简化路径检查）。
7. **短路**：`&&`、`||` 短路求值。
8. **赋值**：只作语句，不作表达式。
9. **`print`**：内建语句级调用，由编译器特殊处理，生成 `print_int` / `print_bool` 指令。

## 5. 示例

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

## 6. v1 明确不实现

继承、接口、多态、构造器、异常、数组、字符串、泛型、包、多线程、反射、JIT。
