# TSL-J8 设计说明：Java 8 双向互操作

> 仓库：<https://gitee.com/zhouzuoli/zlang> · 分支：`master`（自 `feat/tsl-java8` 合入）· 版本基线：`v0.9.2-beta`

## 一、定位

**TSL-J8** 让 Java 8 及以下（major ≤ 52）的 `.jar` 成为 Z 语言的第三类输入（与 `.z` 源码、`.zbc` 字节码并列）：

```text
Java 8 及以下 jar ──字节码解码──▶ 字节码指令流 ──反编译──▶ Z AST（唯一 IR）
                                                        │
                    ┌───────────────────────────────────┼───────────────────────────────────┐
                    ▼                                   ▼                                   ▼
             Sema 静态校验                     Z 解释器 / ZBC3 执行                JavaSourceEmitter
                    │                                   │                           （导出 Java 8 源码）
                    └───────────────▶ Catalog + ObjectStore ◀───────────────┘
                                              │
                                   SQL 事务实时改类 / ROLLBACK
```

**它不是「让 Z 跑在 JVM 上」**：不加载 `.class` 到 JVM，也不把 `java.lang.Object` 混进 Z 对象堆。所有导入类最终都是 `Ast.ClassDecl → Catalog → ZObject`，因此与 Z 源码类共享同一套类型检查、事务快照、OID 与锁。

## 二、四条不变量

| 不变量 | 要求 | 落实位置 |
|---|---|---|
| **单一 IR** | 导入类归一为 `Ast.Program`，不引入第二套执行器 | `Java8ToZAst.fromJar / fromJarBytes` → `ZEngine.loadJar` |
| **单一堆** | 对象全部是 `ZObject`，进 `ObjectTable`，OID 与字段值连续 | `StdlibMapper.mapClass` 将 jar 内类以短名纳入 Catalog；`ZEmbed.installJarResult` |
| **单一校验** | 反编译结果过同一 `Sema` 静态检查 | `ZEngine.installProgram` → `Sema.check` |
| **单一安全边界** | jar 属外部代码；`NativeRegistry` 白名单、`--fs-root/--net/--process` 默认拒绝 | `StdlibMapper.externFor` + `NativeRegistry.find`；降级调用显式标记 `transactionSafe=false` |

## 三、模块清单（`zlang-core` / `z.interop.j8`）

| 类 | 行数 | 职责 |
|---|---:|---|
| `JarImporter` | 254 | 校验 major ≤ 52（Java 8 及以下）、读 Manifest `Main-Class`、定位 `public static void main(String[])`、`readClasses(Path/byte[])` |
| `BytecodeDecoder` | 315 | 解析 class 文件常量池、字段、方法、`Code` 指令流、异常表、`LocalVariableTable`、`Signature` |
| `StdlibMapper` | 219 | `java.* → Z 内置类型 / std.*` 映射（47 个 `java.*` 类：java.lang 27 / java.io 4 / java.util 16，4 个 String 方法名差异）、描述符转换、13 个静态方法 `extern` 白名单降级 |
| `Java8ToZAst` | 1390 | JVM 指令流结构化反编译为 Z AST；循环、if/else、三元、try/catch、静态初始化 `<clinit>` 还原；产出 `Result.coverage()` 兼容清单 |
| `JavaSourceEmitter` | 542 | 双向出口：`Ast.Program → Java 8 源码`，以及 `zClassSource / emitZFunction` 供 SQL `FROM SOURCE` 使用 |

## 四、字节码 → Z AST 映射

| Java 8 及以下字节码 | Z AST / 语义 | 备注 |
|---|---|---|
| `iconst / bipush / sipush / ldc / ldc_w / ldc2_w` | `Ast.Literal` | 常量池归一化 |
| `iload / aload / istore / astore / iinc` | `Ast.Var` / `Ast.Assign` | 槽位宽度表处理 `long/double` 占 2 槽；优先取 `LocalVariableTable` 名字 |
| `getfield / putfield / getstatic / putstatic` | `Ast.FieldAccess` / `Ast.Assign` | `System.out` 映射到 `std.lang.System.out` |
| `iadd/isub/imul/idiv/irem/ineg`、位运算、移位、比较 | `Ast.Binary` / `Ast.Unary` | Java 运算符文本与 Z `TokenType` 对齐 |
| `ifeq..if_acmpne / goto / goto_w` | `Ast.If` / `Ast.While` / `Ast.Break` / `Ast.Continue` / `Ast.Ternary` | 结构化识别循环头与退出点；非结构化跳转、`jsr / ret`、`tableswitch / lookupswitch` 进 `unsupported` |
| `invokevirtual / invokespecial / invokestatic / invokeinterface` | `Ast.Call` / `Ast.New` | `String` 方法名映射（如 `toUpperCase → toUpper`）；`<init>` 折叠进 `Ast.New`；`Object.<init>` 隐式 `super()` 省略 |
| `invokedynamic` | `StdlibMapper` 白名单降级或诊断 | 字符串拼接待后续扩展，任意 bootstrap 列入不支持 |
| `new / newarray / anewarray / arraylength / iaload..saload` | `Ast.New` / `Ast.ArrayNew` / `Ast.ArrayLength` / `Ast.ArrayAccess` | |
| `checkcast / instanceof` | `Ast.InstanceOf` / 诊断 | |
| `athrow` + 异常表 | `Ast.Try` / `Ast.Throw` | 按 `Handler` 结构化还原 try/catch |
| `monitorenter / monitorexit` | 通过 `ZObject.monitor` 语义 | 同步块由运行时公平锁承担 |

**支持子集**（已实测）：算术与位运算、局部/字段/静态字段、for/while/if/else/三元、数组、构造器与 `new`、方法调用与继承、`try/catch`、`String` 拼接、47 个已映射 `java.*` 类与 4 个 String 方法名差异；低版本 class（major < 52）同样支持，但若含 `jsr / ret`、`tableswitch / lookupswitch` 等未实现指令仍按指令门禁拒绝。

**降级策略**：`java.lang.Math` / `java.lang.System` 等未纳入 Z 标准类的 13 个静态方法经 `StdlibMapper.externFor` 映射到白名单 `extern`（如 `math.abs`、`time.millis`），再通过 `NativeRegistry.find` 校验；降级发生时 `coverage().transactionSafe = false`，明确提示这部分调用不受 Z 事务回滚保护。

**明确不支持**：高于 Java 8 的 class 版本（major > 52）、反射（`java.lang.reflect.*`）、动态代理、JNI/Unsafe、任意 `invokedynamic` bootstrap（含 Java 8 lambda）、`jsr / ret` 与 `tableswitch / lookupswitch`、运行时生成字节码、未映射的 `java.*` 标准类。导入时一律输出 `unsupported` 清单，并在 `requireCompatible()` 门禁处原子拒绝安装，不破坏已加载运行时。

## 五、入口与实测

### CLI（`z.jar`）

```bash
# P0：只检查 jar 版本、Main-Class 与 main 签名
java -jar zlang-core/target/z.jar --jar examples/j8/j8-demo.jar --main j8demo.J8Demo

# P1：Z 源码 → Java 8 源码（可被 javac -source 8 -target 8 编译且与 Z 原版输出一致）
java -jar zlang-core/target/z.jar --export-java examples/v2/main.z -o target/j8-export

# P2/P3：Java 8 及以下 jar → Z AST → Z 指令执行（--verbose 输出兼容清单）
java -jar zlang-core/target/z.jar --run-jar examples/j8/j8-demo.jar --verbose
# 输出：J8:15（与 java -jar examples/j8/j8-demo.jar 完全一致）

java -jar zlang-core/target/z.jar --run-jar examples/j8/j8-coverage.jar --verbose
# 输出：abs:7,catch:-1,sum:6；覆盖 try/catch、数组、extern 降级
```

### Java 嵌入 API

```java
ZEngine.withStandardLibrary(System.out::println).loadJar(Paths.get("examples/j8/j8-demo.jar")).runMain();

try (ZEmbed embed = ZEmbed.inMemory()) {
    embed.loadJar(Paths.get("examples/j8/j8-demo.jar"));   // 或 loadJarBytes(byte[])
    ZObject obj = embed.newObject("J8Demo", 3);
    embed.call(obj, "sumTo", 6);                            // 15
    embed.sql("BEGIN; CREATE OR REPLACE CLASS J8Demo FROM SOURCE $$...$$;");
    embed.call(obj, "sumTo", 6);                            // 999+3，OID 不变
    embed.sql("ROLLBACK;");
    embed.call(obj, "sumTo", 6);                            // 恢复到 15
}
```

### Web（Spring Boot 演示台）

| 接口 | 参数 | 说明 |
|---|---|---|
| `POST /embed/jar` | `{"jarBase64":"..."}` | 上传 jar 字节（默认开启，`z.embed.jar-upload=false` 关闭）；返回 `mainClass / classes / coverage / diagnostics / unsupported / externDowngrades` |
| `POST /embed/jar` | `{"path":"app.jar"}` | 导入服务端受控目录 jar（需配置 `z.embed.jar-root`，做路径越界校验） |
| `GET /embed/classes` | — | 运行时全部类清单（导入 jar 类、SQL 类、标准库类），含 `origin / version / fields / methods / staticMethods` |
| `POST /embed/sql` | `{"sql":"..."}` | **动态更新类请求接口**：`CREATE OR REPLACE CLASS ... FROM SOURCE $$...$$`、`BEGIN / COMMIT / ROLLBACK`、DML，核心校验并原子替换 |
| `GET /embed/source` | `?class=...` | 选中类当前 Z 源码（Catalog / jar AST 优先，标准库返回签名） |
| `GET /embed/tree` | `?class=...&depth=6&methods=true` | 选中类 AST 持有目录树（字段持有为主，可展开方法实现） |
| `POST /embed/call` | `{"class":"...","method":"...","args":[...]}` | 按最新类定义以 Z 指令调用静态方法 |
| `GET /embed/business/order` | `?level=2` | **Spring 业务场景接口**：调用内嵌 jar 的 `ShopApp.summary(level)`，用于观察改类前后订单小票结果变化 |
| `GET /embed/business/invoice` | `?level=2` | **Spring 业务场景接口**：调用运行中新增的 `ShopTax.invoice(level)`，新增业务类后自动可用 |
| `POST /embed/load` | `{"source":"..."}` | 辅助入口：加载 Z 源码（顶层函数/类，与 Catalog 共享对象表） |

**分层归属**：jar 导入与动态更新类能力全部在核心 `zlang-core`（`Java8ToZAst`/`BytecodeDecoder`/`StdlibMapper`、`ZEngine`/`Sema`/`ZBC3`、`SqlEngine` + `Catalog` + `ObjectStore` + WAL、`ZEmbed`）；内嵌 Spring `zlang-web` 仅承担 HTTP 参数校验、JSON 封装、Bean 生命周期、固定对象 @1 与 jar 上传白名单，不参与编译、校验和事务执行。

独立「导入 Jar」页签（「内嵌」页签第 ⑦ 张卡片可跳转）与「内嵌」页签采用同款卡片层级：左栏两张同级卡片「① 导入 Java 8 及以下 jar」「② SQL 新增类 / 修改类 · 加载 Z 源码」，右栏两张同级卡片「③ 所有类 · 持有目录树 + 源码」「④ 业务 API 请求（正常业务调用 · 看改类结果）」，第三栏「⑤ 真实请求 / 响应流程」。无下拉切换，导入与 SQL 同层、树与业务 API 同层；**导入 jar、SQL 与类树都是内嵌改类的支撑手段，业务 API 始终是正常业务请求**：`GET /embed/business/order?level=2` 在改类前返回 `SHOP[2] CNY SUB:250 DIS:25 TOTAL:225`，事务内改写 jar 中的 `ShopRule` 后同一业务请求变为 `SHOP[2] USD SUB:250 DIS:125 TOTAL:125`，`ROLLBACK` 后恢复；新增 `ShopTax` 后 `GET /embed/business/invoice?level=2` 返回 `TAX:10 | CNY SUB:250 DIS:25 TOTAL:225`。一键完整演示按「导入 → 业务请求 → 改类 → 业务请求看结果 → 回滚 → 业务请求恢复 → 新增类 → 发票业务请求 → 不兼容 jar 导入报错 → 业务请求仍正常」14 步执行。

**不兼容 jar 拒绝安装**：`Java8ToZAst.Result.requireCompatible()` 在 `ZEmbed.installJarResult` 与 `ZEngine.loadJar` 入口检查 `unsupported`；非空时抛出含全部原因的 `IllegalArgumentException`，`POST /embed/jar` 返回 `ok=false` 与明确 `error`（`导入失败：jar 含不兼容内容…`），且在任何 Catalog / REPL 替换之前中断，保证已加载类与事务状态不变。示例 `examples/j8/j8-incompatible.jar`（源码 `testdata/j8incompatible/`）同时覆盖 Java 11 major=55 与 Java 8 lambda（invokedynamic opcode=186）。

导入类作为只读外部签名注入 SQL 校验器（`SqlEngine.setExternalSignatures`），并在 `ZEmbed.syncCatalogClasses` 中与 Catalog 类一起交给 REPL 校验器，因此 SQL 新增/修改类可静态引用导入类；同名类被 `CREATE OR REPLACE CLASS` 覆盖时 Catalog 定义优先，事务回滚后恢复导入类原逻辑。

## 六、测试与验收

| 层 | 测试 | 结果 |
|---|---|---|
| 单元测试 | `JarImporterTest`、`JavaSourceEmitterTest`、`Java8ToZAstTest`（版本校验、导出编译、jar 执行、覆盖 jar、重复导入幂等、事务改类回滚、不兼容 jar 拒绝安装） | 全量 `./mvnw verify` 通过：core 249 + web 42（1 skipped），0 失败 0 错误 |
| Web 接口 | `ZEmbedControllerTest.importsJava8JarByBase64AndRunsByZInstructions`、`importsMultiClassJarAndSupportsNewAndModifiedClasses`、`listsAllClassesWithOriginAndStaticMethods`、`rejectsIncompatibleJarWithClearErrorAndKeepsLoadedClasses`、`businessApiReflectsEmbeddedClassModificationAndRollback` | 单类与多类 jar 导入 → 全部类清单 → Z 指令执行 → SQL 新增类 → 事务改类 → 业务 API 结果变化与 ROLLBACK 恢复全链路通过；不兼容 jar 返回明确错误且不影响已加载类 |
| 示例 jar | `examples/j8/j7-demo.jar`（Java 7，major=51）、`examples/j8/j8-demo.jar`、`examples/j8/j8-coverage.jar`、`examples/j8/j8-shop.jar`（5 类）、`examples/j8/j8-incompatible.jar`（不兼容示例） | 兼容 jar 为 Java 8 及以下打包（major ≤ 52），`java -jar` 与 Z 指令输出逐字一致；不兼容 jar 含 major=55 与 invokedynamic |

## 七、阶段状态

| 阶段 | 状态 | 交付 |
|---|---|---|
| P0 入口骨架 | ✅ | `JarImporter`、`--jar`、测试 jar |
| P1 反向导出 | ✅ | `JavaSourceEmitter`、`--export-java`、导出源码 `javac` 编译运行一致 |
| P2 子集导入执行 | ✅ | `BytecodeDecoder`、`StdlibMapper`、`Java8ToZAst`、`--run-jar`、`ZEmbed.loadJar`、事务改类回滚 |
| P3 覆盖扩大与降级 | ✅ | try/catch、数组、`extern` 白名单降级、`coverage()` 兼容清单、覆盖测试 jar |
| P4 产品化与文档 | ✅ | `/embed/jar`、独立「导入 Jar」页签（多类 jar / 新增类 / 修改类 / 正常业务 API 请求 / 不兼容 jar 错误演示）、`ZEmbed.loadJarBytes`、本文与 README / `llms.txt` 同步 |
| P5 发版 | ✅ | `v0.9.2-beta` 合入 `master`，发行说明与 README 补充 jar 支持范围与限制、发行 jar 与 dist 包 |

**边界**：TSL-J8 的定位是「可纳入 TSL 事务实时改写的 Java 8 及以下可表达子集 + 双向源码转换」，不是替换 JVM 运行任意大型 Java 工程；no JIT，性能不是高吞吐计算定位。
