# Z 字节码格式（.zbc, v1）

所有多字节整数使用**大端序**（big-endian）。

## 1. 文件结构

```
magic              u32   = 0x5A424331  ("ZBC1")
version            u16   = 1
constant_pool_count u16
constant_pool      entry[]
class_count        u16
class[]            { name_idx u16, field_count u16,
                     field[]  { name_idx u16, type_idx u16, is_static u8 },
                     method_count u16,
                     method[] { name_idx u16, ret_type_idx u16,
                                param_count u16, param_type_idx[u16],
                                max_stack u16, max_locals u16,
                                code_len u32, code[u8],
                                is_static u8 } }
function_count     u16
function[]         { 同 method 结构，但无 this，is_static 恒为 1 }
entry_idx          u16   指向 main 函数的 FUNCREF
```

## 2. 常量池条目

```
tag u8:
  1 = UTF8      : len u16, bytes[len]
  2 = INT       : i32
  3 = CLASS     : name_idx u16
  4 = FIELDREF  : class_idx u16, name_idx u16, type_idx u16
  5 = METHODREF : class_idx u16, name_idx u16, ret_type_idx u16,
                  param_count u16, param_type_idx[u16]
  6 = FUNCREF   : name_idx u16, ret_type_idx u16,
                  param_count u16, param_type_idx[u16]
```

类型以 UTF8 字符串表示（`"int"`、`"bool"`、`"void"` 或类名），v1 不做描述符压缩。
常量池索引从 `1` 开始，`0` 保留为无效值。

## 3. 指令集（栈式）

跳转偏移为 **i16 相对偏移**，基准是**下一条指令地址**（即操作数之后）。

| 操作码 | 助记符 | 操作数 | 栈效果 | 说明 |
|---|---|---|---|---|
| 0x00 | nop | | | |
| 0x01–0x06 | iconst_0..5 | | → v | 压入 0..5 |
| 0x07 | iconst_m1 | | → -1 | |
| 0x08 | bipush | i8 | → v | 压入 -128..127 |
| 0x09 | ldc | u16 | → v | 压入常量池整数 |
| 0x0A | iload | u8 | → v | 加载 int 局部变量 |
| 0x0B | istore | u8 | v → | 存 int 局部变量 |
| 0x0C | aload | u8 | → ref | 加载引用局部变量 |
| 0x0D | astore | u8 | ref → | 存引用局部变量 |
| 0x0E | getfield | u16 | obj → v | 读实例字段（FIELDREF） |
| 0x0F | putfield | u16 | obj, v → | 写实例字段（FIELDREF） |
| 0x10 | getstatic | u16 | → v | 读静态字段 |
| 0x11 | putstatic | u16 | v → | 写静态字段 |
| 0x12 | iadd | | a,b → a+b | |
| 0x13 | isub | | a,b → a-b | |
| 0x14 | imul | | a,b → a*b | |
| 0x15 | idiv | | a,b → a/b | 除零运行时错误 |
| 0x16 | irem | | a,b → a%b | |
| 0x17 | ineg | | a → -a | |
| 0x18 | goto | i16 | | 无条件跳转 |
| 0x19 | ifeq | i16 | v → | v==0 跳转 |
| 0x1A | ifne | i16 | v → | v!=0 跳转 |
| 0x1B | if_icmpeq | i16 | a,b → | a==b 跳转 |
| 0x1C | if_icmpne | i16 | a,b → | a!=b 跳转 |
| 0x1D | if_icmplt | i16 | a,b → | a<b 跳转 |
| 0x1E | if_icmple | i16 | a,b → | a<=b 跳转 |
| 0x1F | if_icmpgt | i16 | a,b → | a>b 跳转 |
| 0x20 | if_icmpge | i16 | a,b → | a>=b 跳转 |
| 0x21 | callvirt | u16 | obj,args → ret? | 实例方法（METHODREF） |
| 0x22 | call | u16 | args → ret? | 顶层函数（FUNCREF） |
| 0x23 | new | u16 | → ref | 分配对象并零初始化（CLASS） |
| 0x24 | print_int | | v → | 内建输出整数 |
| 0x25 | print_bool | | v → | 内建输出布尔（1/0） |
| 0x26 | return | | → void | 返回 |
| 0x27 | ireturn | | v → | 返回 int/bool |
| 0x28 | areturn | | ref → | 返回引用 |
| 0x29 | pop | | v → | |
| 0x2A | dup | | v → v,v | |

`bool` 复用 `int` 指令，值约定 `0/1`。

## 4. 调用约定

- `call`：从调用者栈弹出 N 个实参，新建帧，`locals[0..N-1]` 放参数，返回值压回调用者栈。
- `callvirt`：先弹实参，再弹接收者；接收者放 `locals[0]`（`this`），参数从 `locals[1]` 起。
- 类方法 `slot 0` 固定为 `this`；顶层函数从 `slot 0` 开始放参数。
- 非 `void` 调用才把返回值压栈。

---

# 5. ZBC3：按类独立编译格式（当前实现）

v1 格式保留作历史规格；当前 `z.compiler.Zbc3` 使用 **ZBC3**，不依赖 Java 序列化，
可按单个类独立分发为 `.zbc`，也可打包为多类库包。所有整数为有符号 big-endian，
字符串为 `i32 length + UTF-8 bytes`。

## 5.1 单类文件（writeClass / readClass）

```
magic             4 bytes   = "ZBC3" (ASCII)
version           i32       = 1
pool_count        i32
pool[]            UTF8                     // 字符串常量池（0-based）
class_name        UTF8                     // 全限定名，如 std.util.Counter
is_interface      u8
interface_count   i32
interfaces[]      UTF8
type_param_count  i32
type_params[]     UTF8
field_count       i32
fields[]          { name UTF8, type UTF8 }
method_count      i32
methods[]         { key UTF8, MethodCode }
has_constructor   u8
constructor       MethodCode?              // has_constructor == 1 时存在
```

`MethodCode`：

```
name              UTF8
owner             UTF8
return_type       UTF8
is_static         u8
param_count       i32
params[]          { name UTF8, type UTF8 }
code_count        i32
code[]            { op i16, a Operand, b Operand }
handler_count     i32
handlers[]        { from i32, to i32, target i32, catch_type_idx i32 }  // -1 = finally
```

`Operand`：

```
tag u8:
  0 = NULL
  1 = INT      : i32
  2 = LONG     : i64
  3 = FLOAT    : f32
  4 = DOUBLE   : f64
  5 = BOOL     : u8
  6 = STRING   : pool_idx i32
  7 = TYPE     : pool_idx i32            // 池内为 ZType.persist() 文本
  8 = LABEL    : target i32              // 已解析的绝对 pc
```

类型文本（`ZType.persist()` / `ZType.parse()`）：八基本类型与 `void`/`null` 直接写名字；
引用写 `ref:全限定名` 或 `ref:名<参数,...>`；数组写 `array:元素类型`。

操作码取 `Bytecode.Op.ordinal()`，**只能在枚举末尾追加**，不得重排或删除，
以保证已分发的 `.zbc` 可跨版本读取。

## 5.2 库包（writeLibrary / readLibrary）

```
magic             4 bytes   = "ZBC3"
version           i32       = 1
class_count       i32
units[]           { length i32, bytes[length] = 单类 ZBC3 }
```

## 5.3 符号表与加载契约

- `Zbc3.signature(ClassCode)` 从编译产物生成 `Ast.ClassDecl`（仅字段/方法/接口/泛型签名，
  方法体为 `null`），供 `Sema.check(program, externalSignatures, natives)` 在**无源码**时做类型检查。
- `ZbcLibrary` 按文件或目录加载 `.zbc`，同时提供 `signatures()` 与 `classes()`。
- `Vm` 接收 `Map<String, ClassCode>` 外部类库，可执行库方法体；
  `ZEngine` 通过 `z.runtime.LibraryBridge` 把库调用从源码解释器桥接到共享同一
  `ObjectTable` 的 `Vm`，保证统一 OID 与双模式一致。
- 命令行：`z.compiler.ZbcMain` 独立编译 `.z` → `.zbc`；`z.compiler.Main`/`z.vm.Main`
  支持 `--lib <zbc-dir>` 挂载已编译类库。
