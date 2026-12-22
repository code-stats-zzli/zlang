# Z2 String 标准库类设计规格

> 版本：设计稿 v0.1
> 日期：2026-12-22
> 基线：`spec/Z2-Java-SQL-Design.md`、`docs/ARCHITECTURE.md`
> 路线：**String 作为标准库 ZObject 类**（占 oid、进 ObjectStore、进关系图、可被 `count(String)` 统计）

---

## 0. 设计目标与前置依赖

当前 Z2 的词法器已能识别 `STRING_LIT`（`z/lang/Lexer.java:278`，含转义），但 `z/lang/Parser.java:397` 明确抛出 `"Z2 核心类型不含 String"`，`ZType` 只有八种基本类型 + `void` + `REF`。本规格补齐字符串能力，使 Z 源码能写：

```java
public class Greeter {
    public String greet(String name) {
        String msg = "Hello, " + name;
        print(msg);
        return msg;
    }
}
```

**不新增 `ZType.Kind`**：`ZType.STRING` 定义为 `ZType.ref("String")`，保持"八基本类型 + REF"的类型边界不变，`persist()` 天然输出 `ref:String`，无需改类型持久化格式。

### 前置依赖（必须先完成）

| 依赖 | 原因 |
|---|---|
| P0 统一 OID + 对象堆建在 ObjectStore 上 | 字符串驻留池跨轮复用同一 oid；若 `ZObject.NEXT_OID` 与 `ObjectStore.nextOid` 仍是两个源，驻留对象必然与 `new` 出的对象撞号 |
| P0 修复方法重载按名字覆盖 | `String` 标准库天然需要 `substring(int)` / `substring(int,int)` 等同名不同参方法；当前 `Compiler` / `Vm` 按方法名索引会互相覆盖 |

---

## 1. 对象模型：`ZString extends ZObject`

`ZObject`（`z/runtime/ZObject.java`）去掉 `final`，新增不可变子类：

```java
public class ZString extends ZObject {
    private final String value;

    public ZString(long oid, String value) {
        super(oid, "String");
        this.value = value;
    }

    public String value() { return value; }
    public int length() { return value.length(); }
}
```

约束：

- `fields` 保持为空；字符串内容只存在 `value` 中，**不允许 Z 源码读写 `String` 的字段或 `value`**（Sema 拒绝 `String` 接收者的字段访问）。
- `toString()` 覆写为返回 `value` 原文（供 `Values.print` 与日志使用）；`Values.valueEquals` 对两侧均为 `ZString` 时按 `value.equals(...)` 做**内容相等**，而不是 oid 相等——与 Java 字符串语义一致，保证驻留与拼接都不破坏 `==` 判断。
- `ZString` 仍是 `ZObject`：`ObjectStore.ofClass("String")` / `count(String)` / `ObjectHeap.mark` / 关系图 / WAL / 快照恢复全部按既有路径工作，无需另建一套对象体系。

### 1.1 字符串驻留（intern）

`ObjectStore` 持有按内容去重的驻留表（随 store 生命周期，而非静态全局）：

```java
private final Map<String, ZString> interned = new HashMap<>();

public ZString intern(String text) {
    ZString hit = interned.get(text);
    if (hit != null) return hit;
    ZString s = new ZString(allocateOid(), text);
    put(s);
    interned.put(text, s);
    return s;
}
```

| 来源 | 是否驻留 | 说明 |
|---|---|---|
| 字符串字面量 `"abc"` | 是 | 相同内容共享同一 oid，循环运行不产生重复字面量对象 |
| 拼接 `a + b` | 否 | 每次分配新 `ZString`、新 oid，进入 store 后由 GC 回收 |
| 内置方法返回新串（`substring` / `concat`） | 否 | 同上 |
| SQL `INSERT` / `UPDATE` 字符串字面量 | 是 | 走同一 `store.intern` |
| `fromJson` / `copy()` 恢复 | 是 | 重建 intern 表，保持 oid 稳定 |

驻留表本身作为 GC 根：**驻留字符串永不回收**，非驻留字符串按第 6 节规则回收。这样 `count(String)` 在循环运行下反映"去重后的字面量 + 尚未回收的拼接结果"，用户可用 `if (count(String) >= 100) return;` 在 Z 代码里自行控制，不需要引擎层硬编码上限。

---

## 2. 标准库声明与内置方法

### 2.1 类声明（只读内置）

在 `Sema` 的类表与 `SchemaSource.renderProgram()` 中自动注入如下声明，不占用用户源码文件：

```java
public class String {
    public int length();
    public char charAt(int index);
    public String substring(int beginIndex, int endIndex);
    public boolean equals(String other);
    public boolean isEmpty();
    public int indexOf(String needle);
    public String concat(String other);
    public int parseInt();
}
```

> 待 P0 重载修复完成后，可补 `substring(int beginIndex)`、`indexOf(String needle, int fromIndex)`。当前签名集合**无重名方法**。

`Catalog` 中登记 `String` 为 `builtin = true`：
- `DROP CLASS String`、`ALTER CLASS String` 拒绝执行；
- 类列表与关系图标注"内置"；
- 允许用户类字段类型为 `String`，`CREATE CLASS User (name String)` 正常解析。

### 2.2 原生方法实现

新增 `z/runtime/StringMethods.java`（纯宿主实现，不依赖 compiler / engine / db）：

```java
public static Object invoke(ZString receiver, String name, List<Object> args)
```

- 参数校验失败抛带方法名的 `IllegalArgumentException`（后续统一接入 `ZRuntimeError`）；
- 返回 `ZString` 的方法产出**非驻留**新对象，调用方需保证分配走当前 `ObjectStore`（通过注入的 `OidAllocator` / `ObjectStore` 引用）；
- 因此 `invoke` 签名为 `invoke(ObjectStore store, ZString receiver, String name, List<Object> args)`，由 `Interpreter` 与 `Vm` 共同持有同一 store 注入。

`print(ZString)` 输出 `value` 原文，而非 `String@oid`。`print` 的 Sema 白名单从"八种基本类型"扩展为"八种基本类型 + `ZType.STRING`"。

---

## 3. 语言前端改动

| 文件 | 改动 |
|---|---|
| `z/lang/ZType.java` | 增加 `public static final ZType STRING = ref("String")` 与 `isString()` |
| `z/lang/Parser.java:397` | `STRING_LIT` 改为 `new Ast.Literal(t, t.literal, ZType.STRING)` |
| `z/lang/Sema.java` | 注入内置 `String` 类声明；`typeCall` 中 `print` 放行 `STRING`；`typeOf(Binary)` 对 `PLUS` 特判 `STRING + 任意 → STRING`（反向亦成立），`EQ/NE` 放行两个 `STRING`；`typeOf(FieldAccess)` 对 `String` 接收者拒绝字段访问；`requireAssignable` 按 `ref:String` 规则自然生效 |
| `z/lang/Sema.java` 方法查找 | 遍历 `owner.methods` 时匹配参数类型签名，不再取第一个同名方法（依赖 P0 重载修复） |

`+` 的类型规则：只要一侧是 `String`，另一侧可为八基本类型或 `String`，结果 `String`；两侧都不是 `String` 时维持现有数值提升规则。

---

## 4. 双执行路径与字节码

两条执行路径必须共享同一 `ObjectStore` 与同一 `StringMethods`，保证双模式一致性。

### 4.1 为什么不能在 `PUSH_CONST` 里直接放 `ZString`

`Bytecode.ProgramCode` 通过 `.zbc2` 序列化并可跨引擎 / 跨 store 复用；若常量里嵌入具体 `ZString` 及其 oid，会出现：
- 反序列化后的对象引用指向旧的 store，oid 与当前 store 冲突；
- 字符串驻留表被绕过，相同字面量产生不同 oid。

因此**字节码常量存原始 `java.lang.String` 文本，运行时再 intern**。

### 4.2 新增指令

在 `Bytecode.Op` 末尾追加（不移动既有枚举序号）：

```java
LDC_STRING   // 操作数：java.lang.String；运行时 store.intern(text) 后压栈
```

| 路径 | 字面量 | `+` 拼接 | `String` 方法调用 |
|---|---|---|---|
| `Interpreter`（源码直跑） | `Ast.Literal` 为 `STRING` 时 `store.intern((String) value)` | `Values.binary` / `evalBinary` 特判 `ZString` → `StringMethods.concat(store, ...)` | `evalCall` 在 `call.callee instanceof Ast.FieldAccess` 且接收者 `instanceof ZString` 时分发 `StringMethods.invoke` |
| `Compiler` / `Vm`（编译执行） | `emit(LDC_STRING, text)` | `Vm` 的 `PLUS` 分支特判 `ZString` | `Vm` 的 `CALL` / `CALL_VIRTUAL` 特判接收者 `ZString` |

`EngineKernel` 构造 `Interpreter` 与 `Vm` 时注入同一个 `ObjectStore`；`ZHost` / `SqlEngine` 的三处 `new Interpreter(program, out)` 同步注入（与 P0 统一 OID 同一批改动点）。

`count(String)` 无需改动：`Sema` 已识别 `count(ClassName)`，`Interpreter` 与 `Vm` 的 `INSTANCES` 直接读 `store.count("String")`。

---

## 5. SQL、持久化与 Web 展示

| 层 | 改动 |
|---|---|
| `z/db/data/store/Values.java` | `vencode(ZString)` 编码为 `{"$ref": oid}`（作为引用字段）；`vdecode` 处理 `{"$t":"string","v":"..."}` 为待驻留文本（供 `ClassDef` 默认值使用） |
| `z/db/data/store/ObjectStore.java` | `toJson()` 的 `ZString` 行增加 `"value": "..."`；`fromJson()` 与 `copy()` 识别 `className="String"` 重建 `ZString` 并回填 `interned`；对外暴露 `intern` |
| `z/db/data/store/ClassDef.java` | 字段类型 `ZType.STRING` 的默认值编码为 `$t:"string"`；实例化时 `intern` |
| `z/db/data/engine/SqlEngine.java` | `call` / `run` / `runSource` 的 `new Interpreter` 注入当前 store；`resolveLiteral` 支持字符串字面量并 `intern` |
| `SqlParser` / `SqlAst` | `INSERT ... VALUES`、`UPDATE ... SET`、`WHERE` 支持单/双引号字符串字面量，`==` / `!=` 按内容比较 |
| `SchemaSource.renderProgram()` | 注入内置 `String` 类声明，使 `SemaCheck.check()` 可解析 `String` 字段类型 |
| Web 类列表 / 关系图 / DDL 弹窗 | `String` 类标注 `builtin`；关系图增加"隐藏内置 String 节点"开关，避免字符串节点淹没业务对象；悬浮详情显示字符串内容 |

---

## 6. GC 与生命周期

P0 统一后 `ObjectHeap` 基于 `ObjectStore` 工作，GC 规则扩展如下：

1. 根集 = 解释器活跃帧引用 + `ObjectStore.interned` 中的全部驻留字符串。
2. `collect()` 在 store 上标记；回收未标记对象时：
   - 驻留字符串因是根，永不回收；
   - 非驻留 `ZString` 与普通 Z 对象一样按标记-清除回收，并从 store 移除。
3. 事务 `ObjectStore.copy()` 需同时深拷贝 `interned` 表（按 oid 映射），提交时切换 store，回滚时整份丢弃。
4. GC 不物理删除已被 SQL 显式 `INSERT` 且未被程序引用的对象——这类对象由数据平面负责生命周期；`ZString` 走程序对象规则。

---

## 7. 测试矩阵

按 `AGENTS.md` 要求，新增功能必须补同目录单元测试与双模式一致性测试：

| 编号 | 用例 | 覆盖 |
|---|---|---|
| T1 | 字面量驻留去重 | 同一进程多次 `"abc"` 得到同一 oid，`count(String)` 不重复增长 |
| T2 | `+` 拼接生成非驻留新对象 | `a + b` 的 oid 不等于任一操作数，内容正确 |
| T3 | 内置方法 | `length` / `charAt` / `substring` / `equals` / `isEmpty` / `indexOf` / `concat` / `parseInt` 与越界报错 |
| T4 | `print` 与内容相等 | `print("hi")` 输出 `hi`；两个不同 oid、相同内容的 `ZString` 用 `==` 为 true |
| T5 | 作为字段 / 参数 / 返回值 | `String` 字段、方法签名、构造器参数、`return` 均通过 Sema |
| T6 | 双模式一致性 | 同一段含 String 的程序在 `Interpreter` 与 `Compiler`/`Vm` 输出、返回值、`count(String)` 一致 |
| T7 | SQL 与持久化往返 | `CREATE CLASS ... (name String)` → `INSERT` → `SELECT` → `SNAPSHOT` → 重开恢复，`interned` 与 oid 稳定 |
| T8 | 内置类保护与关系图 | `DROP CLASS String` 被拒；`count(String)` 与类列表一致；图可折叠 String 节点 |
| T9 | 示例编程控制 | `demos/live-graph` 或新示例中用 `if (count(String) >= 100) return;` 验证循环可控 |

---

## 8. 实施阶段

| 阶段 | 内容 | 可独立验证 |
|---|---|---|
| S1 | `ZObject` 去 final、`ZString`、`ObjectStore.intern` / `toJson` / `fromJson` / `copy` | T1、T7 部分 |
| S2 | `ZType.STRING`、`Parser`、`Sema`、内置 `String` 类声明、`StringMethods` | T3、T5 |
| S3 | `Interpreter` / `Values`、`Bytecode.LDC_STRING`、`Compiler` / `Vm`、`EngineKernel` / `ZHost` / `SqlEngine` 注入同一 store | T2、T4、T6 |
| S4 | `SqlParser` / `ClassDef` / `SchemaSource`、Web 类列表与关系图内置标记 | T7、T8 |
| S5 | 示例、文档（README / AI-USAGE / ARCHITECTURE）、全量 `./mvnw clean verify` + JS 契约检查 | T9、全量 |

---

## 9. 显式取舍与风险

- **为什么不选"内置引用值"路线**：按已确认的路线，String 是真实 `ZObject`，因此 `count(String)` 与关系图可见是其固有能力；代价是 oid 消耗与图噪声，通过**字面量驻留 + 拼接非驻留 + GC 回收 + 图折叠开关**缓解。
- **禁止引擎层对象上限**：对象数量继续由 Z 代码通过 `count(String)` 自行判断，引擎不设硬编码阈值。
- **不可变性**：`ZString.value` 为 `private final`，且 Sema 禁止字段访问；`ObjectStore.copy()` 重建时保持内容不变。
- **重载修复是硬前置**：若方法表仍按方法名索引，标准库 `String` 的多个方法会互相覆盖，必须在 S2 之前完成 P0 重载修复。
