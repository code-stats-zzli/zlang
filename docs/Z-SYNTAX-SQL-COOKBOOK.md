# Z 语言语法、操作与 SQL 操作完整示例手册

> 适用版本：`v0.9.1-beta`（组织 `dev.zlang`，ZBC3 v9，`z.stdlib 3.5.0`，214 个 Z 源码标准类内嵌于内核 jar）。
>
> 本文以**可直接运行的完整示例**为主线，覆盖 Z 语言语法与操作、SQL 数据平面全部命令、Z + SQL 混用与嵌入式调用。所有示例均位于 [`examples/cookbook/`](../examples/cookbook/)，输出由 `dev.zlang-zlang-core-0.9.1-beta.jar` 真实执行采集。
>
> 先构建或下载发行包：
>
> ```bash
> ./mvnw clean verify
> # 发行包内核：zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar（兼容别名 z.jar）
> # 发行包 Web：zlang-web/target/dev.zlang-zlang-web-demo-0.9.1-beta.jar
> ```

## 目录

- [一、四种运行入口](#一四种运行入口)
- [二、Z 语言语法与操作完整示例](#二z-语言语法与操作完整示例)
  - [2.1 基础类型、字面量、运算符与转换](#21-基础类型字面量运算符与转换)
  - [2.2 分支与循环](#22-分支与循环)
  - [2.3 类、对象、继承、接口、泛型与数组](#23-类对象继承接口泛型与数组)
  - [2.4 异常、枚举、注解与标准库](#24-异常枚举注解与标准库)
  - [2.5 函数重载、递归、静态块、同步与 Lambda](#25-函数重载递归静态块同步与-lambda)
  - [2.6 Z 语言语法速查表](#26-z-语言语法速查表)
- [三、SQL 操作完整示例](#三sql-操作完整示例)
  - [3.1 启动 SQL 控制台](#31-启动-sql-控制台)
  - [3.2 全流程脚本：建类 → DML → 改 schema → 改方法 → 事务 → 元数据](#32-全流程脚本建类--dml--改-schema--改方法--事务--元数据)
  - [3.3 用 Z 源码定义类：`CREATE OR REPLACE CLASS ... FROM SOURCE`](#33-用-z-源码定义类create-or-replace-class--from-source)
  - [3.4 SQL 命令全集速查表](#34-sql-命令全集速查表)
  - [3.5 持久化目录与重启恢复](#35-持久化目录与重启恢复)
- [四、Z + SQL 统一交互会话](#四z--sql-统一交互会话)
- [五、嵌入式与 Spring 调用](#五嵌入式与-spring-调用)
- [六、已知语法与 SQL 边界（实测）](#六已知语法与-sql-边界实测)

---

## 一、四种运行入口

| 入口 | 命令 | 用途 |
|---|---|---|
| 源码直跑 | `java -cp zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar z.SourceMain examples/cookbook/01-types-ops.z` | 解析 + `Sema` 类型检查 + AST 解释，默认加载内嵌标准库 |
| 编译执行 | `java -cp zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar z.compiler.Main examples/cookbook/01-types-ops.z -o out.zbc2`<br>`java -cp zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar z.runtime.Main out.zbc2` | `.z` → ZBC3 v9 → 解释器 / VM，双模式结果一致 |
| SQL 控制台 | `java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar --sql --dir .zrun --fresh --file examples/cookbook/sql-cookbook.sql` | 建类、改类、对象 CRUD、`CALL/RUN`、事务与 WAL |
| Z + SQL 混输 shell | `java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar --shell --dir .zrun-shell --file examples/cookbook/shell-session.zsh` | 同一终端按首标识符自动分流，共享对象堆 |

> 下文 Z 示例输出中首行 `[加载] LoadResult{...}` 为引擎加载信息，其后才是程序 `print` 输出。

---

## 二、Z 语言语法与操作完整示例

### 2.1 基础类型、字面量、运算符与转换

源文件：[`examples/cookbook/01-types-ops.z`](../examples/cookbook/01-types-ops.z)

```z
// 01 · 八种基础类型、变量、字面量、运算符与 checked 类型转换
public static void main() {
    byte b = 1;
    short s = 2;
    int i = b + s;             // 小类型自动提升为 int
    long l = i + 3L;
    float f = 1.5f;
    double d = f + 2.0d;
    char c = 'A';
    boolean ok = true;
    String text = "Z" + "SQL";
    int inferred = 42;         // 显式类型声明（推荐）

    print("byte=" + b + " short=" + s + " int=" + i + " long=" + l);
    print("float=" + f + " double=" + d + " char=" + c + " bool=" + ok);
    print("string=" + text + " value=" + inferred);

    int sum = 10 + 3 * 2 - 4 / 2;
    int mod = 10 % 3;
    int ternary = (sum > 10) ? 1 : 0;
    int bit = (6 & 3) | (1 << 2) ^ 1;
    sum += 2;
    print("sum=" + sum + " mod=" + mod + " ternary=" + ternary + " bit=" + bit);
    print("cmp=" + (sum >= 12) + " logic=" + (ok && sum > 0 || false));
}
```

运行与真实输出：

```bash
java -cp zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar z.SourceMain examples/cookbook/01-types-ops.z
```

```text
[加载] LoadResult{mode='source', files=1, classes=0, functions=1, reload=0}，内嵌标准类=215
byte=1 short=2 int=3 long=6
float=1.5 double=3.5 char=A bool=true
string=ZSQL value=42
sum=16 mod=1 ternary=1 bit=7
cmp=true logic=true
```

要点：
- 八种基础类型：`byte short int long float double char boolean`，字面量后缀 `L` / `f` / `d`，字符用单引号，字符串支持 `+` 拼接。
- 小类型参与算术自动提升为 `int`；在 SQL 改字段类型与 `SchemaSource.coerce()` 中执行 checked 转换，溢出直接失败回滚（见 3.2）。
- 复合赋值：`= += -= *= /= %= &= |= ^= <<= >>= >>>=`；支持前缀/后缀 `++` `--`。

### 2.2 分支与循环

源文件：[`examples/cookbook/02-control-flow.z`](../examples/cookbook/02-control-flow.z)

```z
public static void main() {
    int n = 0;
    if (n > 0) {
        print("positive");
    } else if (n < 0) {
        print("negative");
    } else {
        print("zero");
    }

    int i = 0;
    while (i < 3) {
        print("while " + i);
        i++;
    }

    for (int k = 0; k < 4; k++) {
        if (k == 2) {
            continue;
        }
        print("for " + k);
    }

    int j = 0;
    do {
        print("do " + j);
        j++;
    } while (j < 2);

    int[] arr = new int[3];
    arr[0] = 10;
    arr[1] = 20;
    arr[2] = 30;
    for (int v : arr) {
        print("arr " + v);
    }

    switch (arr[1]) {
        case 10:
            print("ten");
            break;
        case 20:
            print("twenty");
            break;
        default:
            print("other");
    }
}
```

真实输出：

```text
zero
while 0
while 1
while 2
for 0
for 1
for 3
do 0
do 1
arr 10
arr 20
arr 30
twenty
```

要点：支持 `if/else if/else`、`while`、`for(;;)`、`do-while`、增强 `for (T x : array | iterable)`、`switch`（支持穿透与 `default`，解析期降级为比较链）、`break`、`continue`、`return`。

### 2.3 类、对象、继承、接口、泛型与数组

源文件：[`examples/cookbook/03-classes.z`](../examples/cookbook/03-classes.z)

```z
interface Named {
    String name();
}

abstract class Animal implements Named {
    protected String name;
    public Animal(String name) { this.name = name; }
    public String name() { return this.name; }
    public abstract String speak();
}

class Dog extends Animal {
    private int age;
    public Dog(String name) { this(name, 1); }             // this(...) 委托
    public Dog(String name, int age) {
        super(name);
        this.age = age;
    }
    public String speak() { return "wang " + this.name + " " + this.age; }
}

final class Box<T> {
    private T value;
    public Box(T value) { this.value = value; }
    public T get() { return this.value; }
}

public static void main() {
    Animal a = new Dog("Rex", 3);
    print(a.name() + " -> " + a.speak());

    Box<String> box = new Box<String>("Z");
    print("generic=" + box.get());

    int[] nums = new int[3];
    nums[0] = 7;
    print("array=" + nums[0] + " len=" + nums.length);
}
```

真实输出：

```text
Rex -> wang Rex 3
generic=Z
array=7 len=3
```

要点：
- 访问修饰符 `public / protected / private`，`static / final / abstract`，构造器重载与 `this(...)` / `super(...)` 委托，多态与 `extends` / `implements`。
- 类级泛型 `<T>`（类型擦除）、`T[]` 数组与 `.length`、下标访问。
- 支持嵌套类、`interface default` 方法与 `@interface` 注解（见 2.4 / 2.5）。

### 2.4 异常、枚举、注解与标准库

源文件：[`examples/cookbook/04-exceptions-lib.z`](../examples/cookbook/04-exceptions-lib.z)

```z
import std.util.ArrayList;
import std.util.HashMap;
import std.time.LocalDate;

enum Level { LOW, HIGH }

@interface Tag { String value() default "x"; }

@Tag(value = "demo")
class Demo {
    public int parse(String s) throws Exception {
        if (s == null) {
            throw new Exception("null input");
        }
        return s.length();
    }
}

public static void main() {
    ArrayList<String> list = new ArrayList<String>();
    list.add("a");
    list.add("b");
    HashMap<String, Integer> map = new HashMap<String, Integer>();
    map.put("k", 7);
    print("list=" + list.size() + " first=" + list.get(0) + " map=" + map.get("k"));
    LocalDate day = LocalDate.of(2026, 12, 27);
    print("date=" + day.getYear() + "-" + day.getMonth() + "-" + day.getDayOfMonth());

    try {
        Demo d = new Demo();
        print("len=" + d.parse("ZLang"));
        throw new Exception("boom");
    } catch (Exception e) {
        print("caught=" + e.getMessage());
    } finally {
        print("finally");
    }
    print("level=" + Level.HIGH.ordinal());
}
```

真实输出：

```text
list=2 first=a map=7
date=2026-12-27
len=5
caught=boom
finally
level=1
```

要点：
- `try / catch (A | B e) / finally / throw / throws`，支持受检异常流分析；另支持 `try (AutoCloseable r = ...)`。
- `enum` 枚举（`.ordinal()`）与 `@interface` 注解；标准库 `std.util.ArrayList` / `HashMap` / `std.time.LocalDate` 等 214 个类已内嵌，无需 `--lib`。

### 2.5 函数重载、递归、静态块、同步与 Lambda

源文件：[`examples/cookbook/05-functions-advanced.z`](../examples/cookbook/05-functions-advanced.z)

```z
import std.util.function.Function;
import std.reflect.Annotations;

@interface Label { String value() default "none"; }

@Label(value = "accumulator")
class Accumulator {
    private static int total = 0;
    static { total = 10; }

    public static int add(int a) {
        total += a;
        return total;
    }

    public static int add(int a, int b) { return add(a + b); }   // 重载
    public static int sumTo(int n) { return n <= 1 ? 1 : n + sumTo(n - 1); } // 递归
    public int current() {
        synchronized (this) { return total; }                   // 同步块
    }
}

public static void main() {
    print("overload=" + Accumulator.add(2, 3));
    print("static=" + new Accumulator().current());
    print("recursion=" + Accumulator.sumTo(5));

    Function<String, Integer> len = (String s) -> s.length();
    print("lambda=" + len.apply("ZLang"));
    print("annotation=" + Annotations.value("Accumulator", "Label", "value"));
}
```

真实输出：

```text
overload=15
static=15
recursion=15
lambda=5
annotation=accumulator
```

要点：顶层函数与类方法均可重载、递归；`static {}` 初始化块；`synchronized (lock) {}` 语句块（完整锁示例与两线程竞争实测见 [`06-locks-and-threads.z`](../examples/cookbook/06-locks-and-threads.z) 与 [锁示例与完整类执行流程原理](Z-LOCK-AND-EXECUTION-PRINCIPLE.md)）；Lambda `(T x) -> expr` 对接 `std.util.function.*`（Java 8 全部 43 个函数式接口）；`std.reflect.Annotations` 在运行时读取类/方法/字段注解。

### 2.6 Z 语言语法速查表

```text
Program        := Package? Import* ExternDecl* (ClassDecl | FunctionDecl)*
ClassDecl      := Modifiers ('class' | 'interface' | 'enum' | '@interface') IDENT
                  TypeParams? ('extends' Type)? ('implements' TypeList)? '{' Member* '}'
Member         := FieldDecl | ConstructorDecl | MethodDecl | NestedClassDecl | StaticInit
MethodDecl     := Modifiers TypeParams? Type IDENT '(' ParamList? ')' ('throws' TypeList)? (Block | ';')
```

| 类别 | 支持内容 |
|---|---|
| 类型 | `byte short int long float double char boolean`、类/接口/数组 `T[]`、泛型 `<T>`、`void`、`var`（仅部分场景，见第六节） |
| 语句 | `{}`、`Type x = expr;`、`expr;`、`if/else`、`while`、`for(;;)`、`do-while`、`for-each`、`switch`、`break/continue`、`return`、`try/catch/finally`、`throw`、`assert`、`synchronized (lock) {}、`super(...)`、`this(...)` |
| 运算符优先级 | `\|\|` < `&&` < `\|` < `^` < `&` < `== !=` < `< <= > >= instanceof` < `<< >> >>>` < `+ -` < `* / %`；一元 `+ - ! ~ ++ -- (Type)`；三元 `?:`；Lambda `->` |
| 包与库 | `package` / `import` / `import ...*` / 全限定名；内嵌标准库 `std.lang` `std.util` `std.time` `std.io` `std.net` `std.json` `std.concurrent` `std.reflect` 等 |
| 原生扩展 | `extern Type name(...);` 走 `NativeRegistry` 白名单，文件与网络运行期默认拒绝 |

---

## 三、SQL 操作完整示例

### 3.1 启动 SQL 控制台

```bash
# 批处理执行完整脚本（--fresh 清空运行目录，从干净世界开始）
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar \
  --sql --dir .zrun-cookbook --fresh --file examples/cookbook/sql-cookbook.sql

# 行内单条 / 多条命令
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar \
  --sql --dir .zrun "SHOW CLASSES; DESCRIBE CLASS Counter;"

# 交互式 REPL（SQL 分号结束）
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar --sql --dir .zrun
```

> `$$...$$` 是原样代码块：方法体中的换行、引号与分号都无需转义；`SqlStatements.split` 只在顶层 `;` 切分。

### 3.2 全流程脚本：建类 → DML → 改 schema → 改方法 → 事务 → 元数据

源文件：[`examples/cookbook/sql-cookbook.sql`](../examples/cookbook/sql-cookbook.sql)

**① 建类与元数据**

```sql
CREATE CLASS Book (title char DEFAULT 'A', pages int DEFAULT 100, price int DEFAULT 10);
CREATE CLASS Member (name char DEFAULT 'M', age int DEFAULT 20, points int DEFAULT 0);
SHOW CLASSES;
```

```text
CREATED Book version=1
CREATED Member version=1
class | version | fields | methods
Book | 1 | 3 | 0
Member | 1 | 3 | 0
```

**② 插入与查询（WHERE 支持比较、AND/OR/IS NULL）**

```sql
INSERT INTO Book (title, pages, price) VALUES ('A', 120, 20) RETURN OID;
INSERT INTO Book (title, pages, price) VALUES ('B', 300, 45) RETURN OID;
INSERT INTO Member (name, age, points) VALUES ('M', 28, 0) RETURN OID;
SELECT OID, title, pages, price FROM Book;
SELECT OID, pages, price FROM Book WHERE pages >= 200 AND price > 30;
SELECT OID, title FROM Book WHERE OID = @1 OR price > 40;
```

```text
@1          @2          @3
OID | title | pages | price
@1 | A | 120 | 20
@2 | B | 300 | 45
OID | pages | price
@2 | 300 | 45
OID | title
@1 | A
@2 | B
```

**③ 更新对象字段**

```sql
UPDATE Book SET price = 25 WHERE OID = @1;
SELECT OID, title, price FROM Book;
```

```text
UPDATED 1
OID | title | price
@1 | A | 25
@2 | B | 45
```

**④ 运行中改 schema（加字段 / 改字段类型 checked 转换 / 删字段）**

```sql
ALTER CLASS Book ADD FIELD tag char DEFAULT 'N';
SELECT OID, tag FROM Book;
ALTER CLASS Book MODIFY FIELD pages FROM int TO long;
DESCRIBE CLASS Book;
ALTER CLASS Book DROP FIELD tag;
SELECT OID, pages FROM Book;
```

```text
ALTERED Book version=2
OID | tag
@1 | N
@2 | N
ALTERED Book version=3
class | version | fields | methods | objects
Book | 3 | [title:char(slot=0,default=A), pages:long(slot=1,default=100), price:int(slot=2,default=10), tag:char(slot=3,default=N)] | [] | 2
ALTERED Book version=4
OID | pages
@1 | 120
@2 | 300
```

老对象自动补默认值，字段类型变更执行 checked 转换；溢出或类型不兼容则整条命令失败，不留脏值。

**⑤ 运行中改方法体（`$$` 美元块）+ `CALL` / `RUN CLASS` / `RUN SOURCE`**

```sql
ALTER CLASS Book ADD METHOD discount AS $$public int discount(int off) {
  this.price = this.price - off;
  return this.price;
}$$;
CALL @1.discount(5);
SELECT OID, price FROM Book;

ALTER CLASS Book REPLACE METHOD discount AS $$public int discount(int off) {
  this.price = this.price - off * 2;
  return this.price;
}$$;
CALL @1.discount(5);
RUN CLASS Book CALL discount(1);
SELECT OID, price FROM Book;

RUN SOURCE $$public static void main() {
  int sum = 0;
  for (int i = 1; i <= 3; i++) {
    sum = sum + i;
  }
  print("RUN SOURCE sum=" + sum);
}$$;
```

```text
ALTERED Book version=5
CALL discount -> 20
result | OID
20 | @1
OID | price
@1 | 20
@2 | 45
ALTERED Book version=6
CALL discount -> 10
result | OID
10 | @1
RUN Book.discount -> 实例 2，成功 2，失败 0
OID | status | result
@1 | OK | 8
@2 | OK | 43
OID | price
@1 | 8
@2 | 43
RUN SOURCE sum=6
RUN SOURCE -> 输出 1 行
return | output
null | RUN SOURCE sum=6
```

`REPLACE METHOD` 后同一 `@1` 对象下次调用立即执行新逻辑；`RUN CLASS` 遍历该类全部实例；`RUN SOURCE` 直接跑一段 Z 程序且与 SQL 共享对象堆。

**⑥ 严格语义事务：回滚不留痕，提交才落盘**

```sql
BEGIN;
ALTER CLASS Book ADD FIELD bonus int DEFAULT 3;
UPDATE Book SET price = 999 WHERE OID = @2;
ROLLBACK;
DESCRIBE CLASS Book;
SELECT OID, price FROM Book;

BEGIN;
ALTER CLASS Book ADD FIELD bonus int DEFAULT 3;
UPDATE Book SET price = 50 WHERE OID = @2;
COMMIT;
SELECT OID, price, bonus FROM Book;
CHECKPOINT;
```

```text
BEGIN / ALTERED Book version=7 / UPDATED 1 / ROLLBACK
class | version | fields | methods | objects
Book | 6 | [title:char(slot=0,default=A), pages:long(slot=1,default=100), price:int(slot=2,default=10)] | [discount(int)int] | 2
OID | price
@1 | 8
@2 | 43
BEGIN / ALTERED Book version=7 / UPDATED 1 / COMMIT / CHECKPOINT seq=15
OID | price | bonus
@1 | 8 | 3
@2 | 50 | 3
```

`ROLLBACK` 连同类 `version`、字段与方法体、对象字段、WAL 一起回退；`COMMIT` 先把全 Catalog 渲染成 Z 源码过 `Parser + Sema` 全量静态校验，再写 WAL 与安装新状态。

**⑦ 删对象 / 删方法 / 删类与命令审计**

```sql
DELETE FROM Book WHERE OID = @1;
SELECT OID, price FROM Book;
ALTER CLASS Book DROP METHOD discount;
DESCRIBE CLASS Book;
DROP CLASS Book;
SHOW CLASSES;
SHOW STATUS;
SHOW COMMANDS;
EXIT;
```

```text
DELETED 1
OID | price
@2 | 50
ALTERED Book version=8
class | version | fields | methods | objects
Book | 8 | [title:char(slot=0,default=A), pages:long(slot=1,default=100), price:int(slot=2,default=10), bonus:int(slot=3,default=3)] | [] | 1
DROPPED Book
class | version | fields | methods
Member | 1 | 3 | 0
dir | classes | objects | logSeq | transaction
...\.zrun-cookbook | 1 | 3 | 18 | NONE
seq | schemaVersion | normalized
1 | 1 | CREATE CLASS Book (title char DEFAULT 'A', pages int DEFAULT 100, price int DEFAULT 10)
...
18 | 1 | DROP CLASS Book
EXIT
```

`DROP CLASS` 会先扫描其他对象对该类的引用，存在引用则拒绝删除。

### 3.3 用 Z 源码定义类：`CREATE OR REPLACE CLASS ... FROM SOURCE`

源文件：[`examples/cookbook/sql-from-source.sql`](../examples/cookbook/sql-from-source.sql)

```sql
CREATE OR REPLACE CLASS Point FROM SOURCE $$public class Point {
  public int x;
  public int y;
  public Point(int x, int y) {
    this.x = x;
    this.y = y;
  }
  public int sum() { return this.x + this.y; }
}$$;

INSERT INTO Point (x, y) VALUES (3, 4) RETURN OID;
CALL @1.sum();
SELECT OID, x, y FROM Point;
DESCRIBE CLASS Point;
```

运行：

```bash
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar \
  --sql --dir .zrun-from-source --fresh --file examples/cookbook/sql-from-source.sql
```

```text
CREATED Point version=1
@1
OID
@1
CALL sum -> 7
result | OID
7 | @1
OID | x | y
@1 | 3 | 4
class | version | fields | methods | objects
Point | 1 | [x:int(slot=0,default=0), y:int(slot=1,default=0)] | [sum()int] | 1
```

> `FROM SOURCE` 整类替换（不做字段迁移），目前保留结构化字段与全参构造器；自定义无参构造器不保留。运行中增量改类建议用 `ALTER CLASS ... ADD/REPLACE METHOD`。

### 3.4 SQL 命令全集速查表

| 类别 | 命令 | 行为与写 WAL |
|---|---|---|
| DDL | `CREATE CLASS C (f T DEFAULT v, ...)` | 建类 `version=1`，写 WAL |
| DDL | `CREATE OR REPLACE CLASS C FROM SOURCE $$...$$` | Z 源码解析建类/整类替换，`version+1`，写 WAL |
| DDL | `ALTER CLASS C ADD FIELD f T DEFAULT v` | 已有对象补默认值，`version+1`，写 WAL |
| DDL | `ALTER CLASS C DROP FIELD f` | 删除字段并重排 slot，`version+1`，写 WAL |
| DDL | `ALTER CLASS C MODIFY FIELD f FROM T1 TO T2` | checked 转换已有对象值，溢出失败，`version+1`，写 WAL |
| DDL | `ALTER CLASS C ADD METHOD m AS $$...$$` | 探针校验 + 老对象立即可调用，`version+1`，写 WAL |
| DDL | `ALTER CLASS C REPLACE METHOD m AS $$...$$` | 签名必须一致、替换方法体，老对象执行新体，`version+1`，写 WAL |
| DDL | `ALTER CLASS C DROP METHOD m` | 校验引用方兼容性，`version+1`，写 WAL |
| DDL | `DROP CLASS C` | 有外部对象引用则拒绝；否则删该类全部对象，写 WAL |
| DML | `INSERT INTO C (...) VALUES (...) [RETURN OID]` | 分配递增 OID，写 WAL |
| DML | `SELECT cols FROM C [WHERE ...]` | 只读；`WHERE` 支持比较、`AND/OR/IS NULL`、`OID = @n` |
| DML | `UPDATE C SET f = v [WHERE ...]` | checked 转换，写 WAL |
| DML | `DELETE FROM C [WHERE ...]` | 删除对象，写 WAL |
| 运行 | `CALL @<oid>.m(args)` | 用当前 Catalog 渲染并执行方法，可改对象字段，写 WAL |
| 运行 | `RUN CLASS C [CALL m(args)]` | 遍历该类所有实例执行，逐实例返回结果，不写 WAL |
| 运行 | `RUN SOURCE $$...$$` | 直接执行一段 Z 程序，共享对象堆，不写 WAL |
| 事务 | `BEGIN` / `COMMIT` / `ROLLBACK` | 深拷贝 `Catalog + ObjectStore` 副本；`COMMIT` 全量校验后原子安装；失败整体回退 |
| 事务 | `CHECKPOINT` | 事务中禁止；写 `snapshot.zsnap` 全量快照并持久化 |
| 元数据 | `SHOW CLASSES` / `DESCRIBE CLASS C` | 查看类版本、字段（slot/default）、方法 descriptor 与实例数 |
| 元数据 | `SHOW STATUS` / `SHOW COMMANDS` | 运行目录、对象数、logSeq、事务态与 WAL 命令历史 |
| 控制 | `EXIT` | 退出交互控制台 |

### 3.5 持久化目录与重启恢复

`--dir .zrun-cookbook` 即一轮运行世界（`format=zrun/2`）：

| 文件 | 内容 |
|---|---|
| `catalog/<类名>.zclass` | 类的 `name / version / source / fields / methods`（JSON） |
| `data/objects.zdata` | 对象堆（含八类型标签值编码与 `$ref` 引用） |
| `commands.log` | 成功变更命令的规范化文本 `seq / schemaVersion / normalized` |
| `snapshot.zsnap` | `CHECKPOINT` 写入的全量快照 |
| `meta.properties` | `format=zrun/2` 与 `lastSeq` |

重启恢复顺序：读 `snapshot.zsnap` → 重放 `commands.log` 中 `seq > baseSeq` 的命令；删除快照后仍可纯 WAL 重放完整重建。重跑示例前加 `--fresh` 清空目录即可从干净状态开始。

---

## 四、Z + SQL 统一交互会话

源文件：[`examples/cookbook/shell-session.zsh`](../examples/cookbook/shell-session.zsh)

```text
CREATE CLASS Counter (value int DEFAULT 10, step int DEFAULT 2);
ALTER CLASS Counter ADD METHOD inc AS "public int inc() { this.value = this.value + this.step; return this.value; }";
int x = 10;
x + 5;
Counter c = new Counter(x, 3);
SELECT OID, value, step FROM Counter;
@1.inc();
INSERT INTO Counter (value, step) VALUES (5, 4) RETURN OID;
@2.inc();
SELECT OID, value, step FROM Counter;
EXIT;
```

运行：

```bash
java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar \
  --shell --dir .zrun-shell --file examples/cookbook/shell-session.zsh
```

真实输出：

```text
CREATED Counter version=1
ALTERED Counter version=2
[OK] int x = 10;
15
[OK] Counter c = new Counter(x, 3);
OID | value | step
@1 | 10 | 3
13
@2
OID
@2
9
OID | value | step
@1 | 13 | 3
@2 | 9 | 4
```

分流与共享规则：
- 首标识符为 `SELECT INSERT UPDATE DELETE CREATE ALTER DROP SHOW DESCRIBE CALL RUN BEGIN COMMIT ROLLBACK CHECKPOINT` → `SqlEngine.sql()`；`EXIT` 结束会话；其余按 Z 脚本执行。
- Z 会话变量与全局符号表跨输入保留，只执行当前片段、不重放历史；裸表达式如 `x + 5;` 直接回显。
- Z 侧 `new` 的对象立刻可被 SQL `SELECT` 查询；SQL 插入的对象可在 Z 输入里用 `@<OID>` 直接读写字段或调用方法（如 `@2.inc()`）；`ALTER CLASS` 后类定义自动同步且不丢会话变量。

---

## 五、嵌入式与 Spring 调用

除 CLI 与 shell 外，Z 还能以不到 1 MB 的零依赖 jar 嵌入 Java / Spring：

```java
try (ZEmbed embed = ZEmbed.inMemory()) {   // 或 ZEmbed.persistent(Paths.get(".zrun-embed"))
    embed.sql("CREATE OR REPLACE CLASS Greeter (version int DEFAULT 1);"
            + "ALTER CLASS Greeter ADD METHOD hello AS $$"
            + "public String hello(String name) { return \"v\" + this.version + \": hello \" + name; }$$;");
    ZObject obj = embed.newObject("Greeter");
    System.out.println(embed.call(obj, "hello", "Z"));   // v1: hello Z

    embed.sql("ALTER CLASS Greeter REPLACE METHOD hello AS $$"
            + "public String hello(String name) { return \"v2: 你好 \" + name; }$$;");
    System.out.println(embed.call(obj, "hello", "Z"));   // v2: 你好 Z（同一对象，无需重启）
}
```

完整 Java 示例、Spring `ZEmbedService`/`ZEmbedController` 集成代码、HTTP 链路与截图见：
- [`examples/embed/ZEmbedDemo.java`](../examples/embed/ZEmbedDemo.java)
- [`docs/EMBEDDED-API.md`](EMBEDDED-API.md)
- [`README.md`](../README.md#首要演示内嵌--spring-实时改类接口不重启即运行新代码)

---

## 六、已知语法与 SQL 边界（实测）

以下边界由 `v0.9.1-beta` 实测确认，编写代码与 SQL 时需注意：

1. **Z 语法现状**：`var x = ...` 类型推断与 `int[] a = {1,2,3}` 数组字面量在当前解析器下不可用，请使用显式类型与 `new int[n]` + 下标赋值；`synchronized` 仅支持语句块 `synchronized (lock) {}`，不支持修饰方法；`X.class` 类字面量暂不可用。
2. **对象输出**：`print(zObject)` 输出 `ClassName@oid` 形式的对象引用标识，而非调用 `toString()`；打印具体字段请显式拼接字段值。
3. **SQL 能力边界**：不支持 `JOIN`、子查询、`ORDER BY`、聚合；`WHERE` 支持比较、`AND/OR/IS NULL` 与 `OID = @n`。`@LAST` 占位符不可用，请使用 `INSERT ... RETURN OID` 返回的 `@n`。
4. **DDL 约束**：`DEFAULT` 仅支持数字与单字符 `char`，不支持 String 字面量；`CREATE OR REPLACE CLASS ... FROM SOURCE` 只保留结构化字段与全参构造器，自定义无参构造器不保留。
5. **事务与并发**：同一实例同一时刻只允许一个活动事务（第二个 `BEGIN` 报错）；等价于串行化隔离，无 MVCC / 行级锁；**同一持久化目录不可并发打开两套引擎或多进程**，多实例隔离请用不同目录或纯内存模式。
6. **注释与 WAL**：`SHOW COMMANDS` 的 `normalized` 文本会包含紧邻命令的 `--` 注释片段，属当前语句切分行为；审计时以命令主体为准。
7. **安全默认关闭**：文件、网络与进程能力默认拒绝，需宿主显式授权（`--fs-root` / `--net` / `--process`）；`Json.quote` 未全局转义 `\r` / `\t`。
8. **API 稳定性**：多数对外 API 仍标记 `experimental`，详见 [`docs/API-STABILITY.md`](API-STABILITY.md)。

---

**延伸阅读**：[CLI 参考](CLI-REFERENCE.md) · [语言内部原理](LANGUAGE-INTERNALS.md) · [数据库引擎](DB-ENGINE.md) · [特性全览](FEATURES.md) · [程序自迭代示例](../examples/self-evolution/README.md)
