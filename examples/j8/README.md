# TSL-J8 示例（`v0.9.2-beta`，master 已合入）

目标：让 Java 8 及以下（major ≤ 52）的 jar 与 Z 源码共用同一条 Z AST / ZBC3 执行链路，并支持 TSL 事务实时改类与反向导出 Java 8 源码。完整设计见 [docs/TSL-J8-DESIGN.md](../../docs/TSL-J8-DESIGN.md)。

## P0：Java 8 及以下 jar 入口检查

```bash
java -jar zlang-core/target/z.jar --jar examples/j8/j8-demo.jar --main j8demo.J8Demo
# class 版本 major ≤ 52（Java 8 及以下）；Manifest Main-Class；列出类与 main 入口
```

`j8-demo.jar` 由 `testdata/J8Demo.java` 用 JDK 8 编译打包，无外部依赖，原版运行输出 `J8:15`：

```bash
javac -encoding UTF-8 -source 8 -target 8 -d <build> examples/j8/testdata/J8Demo.java
jar cfe examples/j8/j8-demo.jar j8demo.J8Demo -C <build> .
java -jar examples/j8/j8-demo.jar
```

## P1：Z AST → Java 8 源码导出

```bash
java -jar zlang-core/target/z.jar --export-java examples/v2/main.z -o target/j8-export
javac -encoding UTF-8 -source 8 -target 8 -d target/j8-export-classes target/j8-export/*.java
java -cp target/j8-export-classes ZFunctions
```

导出结果与 `z.SourceMain examples/v2/main.z` 的 12 行输出完全一致。

## P2/P3：Java 8 及以下 jar → Z AST → Z 指令执行 + TSL 实时改类

```bash
# Java 7（major=51）同样支持，输出与 java -jar 一致（J8:15）
java -jar zlang-core/target/z.jar --run-jar examples/j8/j7-demo.jar --verbose

# 与 java -jar examples/j8/j8-demo.jar 输出逐字一致（J8:15）
java -jar zlang-core/target/z.jar --run-jar examples/j8/j8-demo.jar --verbose

# 覆盖 try/catch、数组、java.lang.Math.abs 白名单 extern 降级（abs:7,catch:-1,sum:6）
java -jar zlang-core/target/z.jar --run-jar examples/j8/j8-coverage.jar --verbose
```

`testdata/J8Coverage.java` 用 JDK 8 编译打包为 `j8-coverage.jar`。`--verbose` 输出 `mainClass / 诊断 / 不支持 / extern 降级 / 事务安全` 兼容清单。

Java 嵌入侧导入后可继续按 TSL 事务改类与回滚（同一 OID 不重建）：

```java
try (ZEmbed embed = ZEmbed.inMemory()) {
    embed.loadJar(Paths.get("examples/j8/j8-demo.jar"));  // 或 loadJarBytes(byte[])
    ZObject obj = embed.newObject("J8Demo", 3);
    embed.call(obj, "sumTo", 6);                            // 15
    embed.sql("BEGIN; CREATE OR REPLACE CLASS J8Demo FROM SOURCE $$...$$;");
    embed.call(obj, "sumTo", 6);                            // 999 + 3
    embed.sql("ROLLBACK;");
    embed.call(obj, "sumTo", 6);                            // 恢复 15
}
```

## P4：Web 演示台导入（独立「导入 Jar」页签）

启动 `java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.2-beta.jar`，打开 `http://localhost:8080` →「导入 Jar」页签（「内嵌」页签第 ⑦ 张卡片可直接跳转）。该页签以导入为主，默认使用多类示例 `j8-shop.jar`（5 个类：`ShopItem` / `ShopRule` / `ShopOrder` / `ShopService` / `ShopApp`，源码见 `testdata/j8shop/`），一键完整演示 14 步：

`GET /j8-shop.jar` → `POST /embed/jar`（5 类进入同一 Catalog）→ `GET /embed/business/order?level=2`（`SHOP[2] CNY SUB:250 DIS:25 TOTAL:225`）→ `GET /embed/tree?class=ShopOrder` → `BEGIN` 事务内 `POST /embed/sql` 改写导入的 `ShopRule` → 同一业务请求立即变为 `SHOP[2] USD SUB:250 DIS:125 TOTAL:125` → `ROLLBACK` 后业务请求恢复 → `POST /embed/sql` 新增 `ShopTax` 类（直接引用导入的 `ShopService`）→ `GET /embed/business/invoice?level=2`（`TAX:10 | CNY SUB:250 DIS:25 TOTAL:225`）→ `POST /embed/jar` 导入 `j8-incompatible.jar` 报错 → 业务请求仍正常。

页签为**左右分栏工作区**，顶部明确标注分层归属：**动态更新类能力在核心 `zlang-core`**（`Java8ToZAst` / `ZEngine` / `Sema` / `SqlEngine` + `Catalog` + `ObjectStore` + WAL / `ZEmbed`），**内嵌 Spring `zlang-web` 只是 HTTP 边界**（`ZEmbedController` 参数校验与 JSON 封装、`ZEmbedService` 生命周期与固定对象 @1），`POST /embed/sql` 进入核心后才做静态校验与原子替换。

页签与「内嵌」页签采用同款卡片层级，左右两栏各两张同级卡片，第三栏为共享真实请求/响应流程：

- **左栏（同级）**：① 导入 Java 8 及以下 jar（major ≤ 52，下拉含 `j7-demo.jar` Java 7 低版本示例）（`POST /embed/jar`，示例下拉 / 本地上传，含不兼容 jar 错误演示）② SQL 新增类 / 修改类 · 加载 Z 源码（`POST /embed/sql`、`POST /embed/load`，预设新增类 / 事务改类 / `ROLLBACK` / 调用入口 / 载入选中类源码）
- **右栏（同级）**：③ 所有类 · 持有目录树 + 源码（`GET /embed/classes` 全类搜索与来源筛选，选中类联动 `GET /embed/tree` 字段优先 AST 持有树与 `GET /embed/source` 当前源码）④ **业务 API 请求**（正常业务调用 `GET /embed/business/order?level=2`、`GET /embed/business/invoice?level=2`，Spring 业务接口调用内嵌 jar 业务类；「修改 ShopRule → 再请求」与「回滚 → 再请求」直接展示改类前后业务结果对比，并自动生成业务场景 `curl` 示例）
- **第三栏**：⑤ 逐步真实 HTTP 请求 / 响应日志（base64 自动折叠显示字节数，导入失败作为 ERR 步骤记录）

**业务调用场景**：导入 `j8-shop.jar` 后，正常业务请求 `GET /embed/business/order?level=2` 返回 `SHOP[2] CNY SUB:250 DIS:25 TOTAL:225`；在事务内用 `CREATE OR REPLACE CLASS ShopRule FROM SOURCE` 修改 jar 内的折扣规则类，同一业务请求立即返回 `SHOP[2] USD SUB:250 DIS:125 TOTAL:125`；`ROLLBACK` 后恢复原业务结果；新增 `ShopTax` 类后 `GET /embed/business/invoice?level=2` 立即返回 `TAX:10 | CNY SUB:250 DIS:25 TOTAL:225`。**导入 jar、SQL 与类树都是为内嵌改类提供支撑，业务 API 始终是正常业务请求，看的是业务结果变化。**

**不兼容 jar 示例**：`examples/j8/j8-incompatible.jar`（源码见 `testdata/j8incompatible/`，含 Java 11 major=55 类与 Java 8 lambda → `invokedynamic` opcode=186）。核心 `Java8ToZAst.Result.requireCompatible()` 在 `ZEmbed.installJarResult` / `ZEngine.loadJar` 入口拒绝导入，`POST /embed/jar` 返回 `ok=false` 与明确 `error`（列出全部不兼容项），并且不清除已加载类；前一步导入的 `j8-shop.jar` 仍可正常调用。

接口参数：`{"jarBase64":"..."}`（默认开启，`z.embed.jar-upload=false` 关闭）或 `{"path":"app.jar"}`（需配置 `z.embed.jar-root` 并做路径越界校验）。

## 边界

- 支持 Java 8 及以下（major ≤ 52）可表达子集：算术 / 位运算、字段与静态字段、for/while/if/else/三元、数组、构造器与继承、`try/catch`、基础 `java.lang / java.util` 映射与 String 拼接；
- 未纳入 Z 标准类的 `java.lang.Math` 等静态方法降级为白名单 `extern`，`coverage().transactionSafe=false` 明确标记该部分不受 Z 事务回滚保护；
- 明确不支持高于 Java 8 的 class 版本（major > 52）、反射、动态代理、JNI / Unsafe、任意 `invokedynamic` bootstrap、运行时生成字节码与未映射的 `java.*` 标准类；导入时给出 `unsupported` 清单并直接拒绝安装（不破坏已加载运行时）。
