# Z 作为可演进持久化对象引擎 — 完整设计

> 目标：把 Z 从「编译执行一段静态程序」升级为「像数据库一样管理可演进、可持久化的类与数据」的运行时引擎。
> 本文是设计思路与实施蓝图，不是已实现功能。当前工程仍是静态类型 + 双执行路径的语言原型。

---

## 1. 范式转变

| 维度 | 当前 Z | 目标 Z（Schema Engine） |
|---|---|---|
| 类的来源 | 源码里的 `class` 声明，编译期冻结 | 运行时通过 DDL 创建/修改，schema 是数据 |
| 符号表 | 加载时一次性构建，不可变 | SchemaRegistry 常驻，可增删类/字段/方法 |
| 对象 | 堆上的 `ZObject`，重启即消失 | 有 oid 的持久记录，可快照/恢复 |
| 引用 | Java 对象引用 | 持久化时用 oid，加载时重连 |
| 热重载 | 整程序原子替换，旧对象作废 | 单类在线演进，对象原地迁移 |
| 启动 | `java -jar`，从源码或 .zbc 开始 | 指定 `.zdb` 路径启动，恢复 schema + 数据 |
| 查询 | 无 | 按类扫描/谓词查询 |

一句话：**类定义从"代码结构"变成"引擎里的一等数据"**，于是可以 CREATE / ALTER / DROP / 持久化 / 查询。

---

## 2. 核心抽象（五个）

### 2.1 ClassSchema — 类定义的唯一真相

```
ClassSchema {
  classId       持久标识（u16）
  name          类名
  version       每次 ALTER +1
  fields[]      { name, type, offset, flags, sinceVersion }
  methods[]     { name, signature, source, bytecode }
  createdAt / updatedAt
}
```

关键决策：**字段 offset 只追加、不重排**。删除字段只打 `REMOVED` 标记，永不复用 offset。这样已编译的字节码里的 `getfield #offset` 永远有效，ALTER 不需要重编译全部方法——这是整个设计能成立的地基。

### 2.2 SchemaRegistry — 运行时系统目录

引擎里常驻的类表，`Map<String, ClassSchema>` + `Map<u16, ClassSchema>` 双向索引。三种角色：

1. **类型检查器的外部符号源**：`TypeChecker` 解析 `Ident` 时不再只读 AST 里的类声明，而是查 Registry。这正是之前规划的 HostRegistry 的超集——宿主函数也可以注册成特殊 schema。
2. **对象分配的工厂**：`new C()` 从 Registry 取当前版本 class，创建 `ZObject`。
3. **DDL 的执行目标**：CREATE/ALTER/DROP 都作用于它。

### 2.3 ZObject — 从"堆对象"变成"持久记录"

当前 `cls` / `fields` 都是 `final`，必须改成可变：

```
ZObject {
  oid             u32   持久标识，跨重启稳定
  cls             ZClass  非 final，ALTER 后可换版本
  fields          Object[] 非 final，COW 扩容
  schemaVersion   u32
  marked / dirty  GC 与持久化标记
}
```

引用字段持久化为 `oid`（u32），加载时两遍扫描：第一遍建全部对象壳，第二遍把 oid 还原成 Java 引用。

### 2.4 ObjectStore — 带身份的对象容器

替代当前 `Heap` 的 `ArrayList + freeList`：

- `Map<oid, ZObject>` 主键索引
- `Map<classId, Set<oid>>` 类分桶（支撑 `SELECT * FROM C`）
- freeList 与 GC 保留
- dirty set 记录待持久化对象
- checkpoint 钩子：先 GC，再只写 live 对象

### 2.5 Database — 磁盘映像与生命周期

```
ZDatabase.open(path)   打开已有 .zdb
ZDatabase.create(path) 新建空库
db.close()             原子落盘（写临时文件 + rename）
```

---

## 3. DDL 设计（双入口）

### 3.1 Z 源码语法扩展

```z
create class Counter {
    var count: int = 0;
    fn init() { this.count = 0; }
    fn inc() -> int { this.count = this.count + 1; return this.count; }
}

alter class Counter add var score: int = 0;
alter class Counter add fn double() -> int { return this.count * 2; }
alter class Counter drop field score;
alter class Counter drop method double;

drop class Counter;

// 数据操作沿用表达式语句
var c: Counter = new Counter();
c.inc();

// 查询（新增语句）
query Counter where this.count > 10 { print(this.count); }
```

解析器新增 `TopDecl ::= CreateClass | AlterClass | DropClass | ...`，`Stmt ::= QueryStmt | ...`。这些语句编译成 `define_class` / `alter_class` / `query` 等新字节码指令，由 VM 执行时改 SchemaRegistry——也就是说 **DDL 本身也是可编译、可直跑的 Z 程序**。

### 3.2 Java 宿主 API（更早落地、更实用）

```java
ZDatabase db = ZDatabase.open(Path.of("app.zdb"));
ZEngine engine = ZEngine.builder().database(db).build();
engine.start();

engine.createClass("Counter", schema -> schema
    .field("count", INT, 0)
    .method("inc", "fn inc() -> int { ... }"));

engine.alterClass("Counter", AddField.of("score", INT, 0));
engine.alterClass("Counter", AddMethod.of("double", "fn double() -> int { ... }"));

ZObject c = engine.newInstance("Counter", "init");
engine.invoke(c, "inc");
List<ZObject> rows = engine.query("Counter", o -> o.field("count") > 10);

engine.commit();   // 或 engine.checkpoint()
engine.close();
```

宿主 API 先做，Z 源码 DDL 后做——两者最终落到同一个 `SchemaRegistry` 操作，不会出现两套语义。

---

## 4. Schema 演进规则（最关键的正确性部分）

| 操作 | 老对象如何处理 | 是否安全 |
|---|---|---|
| ADD FIELD | fields 数组扩容，新槽填默认值 | 总是安全 |
| DROP FIELD | 打 `REMOVED` 标记，逻辑隐藏，物理延后 | 安全（数据丢失需确认） |
| ADD METHOD | 更新方法表 | 总是安全 |
| DROP METHOD | 删除表项；运行中的帧仍持旧 MethodInfo | 安全（旧帧跑完即可） |
| CHANGE FIELD TYPE | 必须提供转换函数，否则拒绝 | 需显式迁移 |
| RENAME FIELD | 等价于 ADD + DROP，offset 保留 | 安全 |
| DROP CLASS | 有存活对象时拒绝或级联删除 | 需确认 |

**原子性**：每次 ALTER 采用 copy-on-write——复制 schema、批量迁移受影响对象、最后原子切换 Registry 指针。任一步失败就整体回滚，旧 schema 与旧对象继续服务。这与现有热重载的"失败回退"是同一套哲学。

**类型检查重跑**：ALTER 只重检查被改类及其方法体，不重扫全库。Array offset 稳定保证其他类不受影响。

---

## 5. .zdb 持久化格式（大端）

```
magic              u32  = 0x5A444231  "ZDB1"
version            u16  = 1
flags              u16
stringPool         { count u16, entry[] { len u16, bytes[] } }
schemaCount        u16
schema[] {
  classId u16, nameIdx u16, version u32
  fieldCount u16
  field[]  { nameIdx u16, typeIdx u16, offset u16, flags u8, since u32 }
  methodCount u16
  method[] { nameIdx u16, sourceIdx u16, codeLen u32, code[u8] }
}
objectCount        u32
object[] {
  oid u32, classId u16, schemaVersion u32
  valueCount u16
  value[] { tag u8, payload }   // 0=int(4) 1=bool(1) 2=ref(oid u32) 3=null
}
checksum           u32
```

设计要点：

- **方法存源码 + 字节码**：源码保证可演进/可读，字节码缓存保证快速启动；ALTER 后字节码失效则重编译。
- **引用用 oid**：跨重启可恢复，不依赖 Java 对象地址。
- **字段带 offset 与 version**：支持演进后的对象正确解释旧布局。
- **落盘原子性**：先写 `app.zdb.tmp`，fsync 后 rename 覆盖，避免半截文件。
- **checkpoint = GC + 快照**：先跑标记-清除，只序列化 live 对象。

---

## 6. 完整生命周期

### 6.1 启动（指定类路径）

```
ZDatabase.open("app.zdb")
  → 校验 magic/version/checksum
  → 读 stringPool、schema[]
  → 建 ClassSchema 与 ZClass（字段布局、方法表）
  → 读 object[] 第一遍：按 oid 建 ZObject 壳
  → 第二遍：把 ref 字段的 oid 还原为对象引用
  → 校验每个对象的 schemaVersion 与当前 schema 兼容
  → 注册 GC 根，engine.start()
```

也可以从**类路径目录**启动：扫描目录下的 `.z` / `.zbc` / `.zdb`，批量注册类定义，再挂接数据文件。这让"指定类路径启动运行"有两种形态：纯定义（空数据）或定义 + 数据。

### 6.2 运行中实时操作

```
createClass(schema)        → 注册 + 可立即 new
alterClass(op)             → COW 迁移对象 + 原子切换
newInstance(class, initFn) → 分配 + 零初始化 + 可选 init
invoke(obj, method, args)  → 建帧执行
query(class, predicate)    → 类分桶扫描 + 谓词过滤
commit/checkpoint          → 持久化
```

### 6.3 关闭

`commit()` 写快照；`close()` 再 commit 一次并释放文件。异常退出由 WAL 兜底（后续阶段）。

---

## 7. 现有代码改造清单

| 现有 | 改造 |
|---|---|
| `ZObject.cls/fields` final | 去掉 final，加 oid/version/dirty |
| `ZClass(ClassFile.ClassInfo)` | 增加 `ZClass(ClassSchema)` 构造入口 |
| `Heap` | 升级为 ObjectStore（oid 索引、类分桶、dirty set、checkpoint） |
| `TypeChecker` 符号表 | 类与方法解析改查 SchemaRegistry |
| `ZEngine` | 增加 database / createClass / alterClass / query / commit |
| `AstInterpreter` / VM | 二者共享 SchemaRegistry 解析类，避免演进后行为漂移 |
| `ClassFileWriter` | 新增 DatabaseWriter（.zdb 序列化） |
| 新增包 | `z.schema`（ClassSchema/FieldSchema/MethodSchema/SchemaRegistry/DDL） |
| 新增包 | `z.store`（ZDatabase/ObjectStore/DatabaseWriter/WAL） |

---

## 8. 分阶段实施路线

| 阶段 | 交付 | 验收 |
|---|---|---|
| A | `z.schema`：ClassSchema、SchemaRegistry、内存态 CREATE CLASS | 运行时建类并 new 对象、调用方法 |
| B | ALTER CLASS + 对象迁移（COW、offset 稳定） | 加/删字段后老对象仍可用，失败回滚 |
| C | `.zdb` 序列化 + open/create/close | 建类建对象 → 关闭 → 重开，数据完整 |
| D | 查询与类分桶索引 | `query(C, pred)` 正确返回 |
| E | Z 源码 DDL 语句 + 字节码指令 | `create class ...` 源码直跑与编译执行一致 |
| F | 事务/WAL/并发/增量 checkpoint | 崩溃恢复、多线程安全 |

优先级建议：A → C → B → D。先让"能持久化并重启"闭环，再加演进，因为持久化会倒逼 oid 与引用恢复设计，早做早稳定。

---

## 9. 关键风险与取舍

1. **静态类型 vs 动态 schema**：这是本质张力。解法是「schema 可变，但每个版本生效前必须经过类型检查」——把静态检查从"编译时"移到"DDL 提交时"，可信性不打折。
2. **offset 稳定是地基**：一旦允许重排字段，所有字节码失效。宁可浪费一点空间，也要只追加。
3. **持久化引用**：oid 方案会牺牲一点访问速度（多一次 map 查找），换来跨重启正确性，值得。
4. **不要一步到位**：先宿主 API，后源码 DDL；先全量快照，后 WAL。每阶段都要能独立验收。
5. **与现有 v1 共存**：静态 `class` 声明编译成初始 schema 写入 .zdb，之后 DDL 在其上演进。不要废弃现有语言，而是把它变成"建库脚本"。

---

## 10. 最终形态一句话

**Z 引擎 = 静态类型检查器（可信） + 运行时 SchemaRegistry（可变） + 持久化 ObjectStore（可恢复） + 统一执行内核（可嵌入）**。

AI 生成 DDL 或业务方法 → 引擎在提交前做类型检查 → 通过才原子生效 → 对象原地迁移 → checkpoint 落盘 → 重启后从类路径恢复继续运行。
