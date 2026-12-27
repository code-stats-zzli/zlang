# 示例清单

所有命令在仓库根目录执行；先运行 `./mvnw clean verify` 生成 `zlang-core/target/z.jar`。更多命令见 [CLI 参考](../docs/CLI-REFERENCE.md)。

## 推荐入口（类 Java 语法）

| 文件 | 覆盖能力 | 运行命令 |
|---|---|---|
| `v2/main.z` | 八种基础类型、控制流、递归、对象与 GC | `java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z` |
| `v2/class_field.z` | 字段、构造器、多参数方法、方法链 | `java -cp zlang-core/target/z.jar z.SourceMain examples/v2/class_field.z` |
| `v2/gc_stress.z` | 大量分配与标记-清除 GC | `java -cp zlang-core/target/z.jar z.SourceMain examples/v2/gc_stress.z` |
| `v2/directory-demo/*.z` | 多文件目录加载、跨文件引用 | `java -jar zlang-core/target/z.jar --dir examples/v2/directory-demo` |
| `cookbook/01..05-*.z` | 语法完整示例（类型/运算/控制流/类/异常/标准库/泛型/注解/Lambda） | `java -cp zlang-core/target/z.jar z.SourceMain examples/cookbook/01-types-ops.z` |
| `cookbook/sql-cookbook.sql` | SQL 全流程（DDL/DML/改类/改方法/事务/元数据） | `java -jar zlang-core/target/z.jar --sql --dir .zrun-cookbook --fresh --file examples/cookbook/sql-cookbook.sql` |
| `cookbook/sql-from-source.sql` | `CREATE OR REPLACE CLASS ... FROM SOURCE` 与 `CALL @1` | `java -jar zlang-core/target/z.jar --sql --dir .zrun-from-source --fresh --file examples/cookbook/sql-from-source.sql` |
| `cookbook/shell-session.zsh` | Z + SQL 统一交互 shell 与 `@<OID>` 共享对象 | `java -jar zlang-core/target/z.jar --shell --dir .zrun-shell --file examples/cookbook/shell-session.zsh` |
| `zbc/app/Main.z` | `package`/`import`、内嵌标准库、无源码 `.zbc` 挂载 | `bash examples/zbc/build.sh` |
| `sql/demo.sql` | SQL 建类、改字段、改方法、对象 CRUD | `java -cp zlang-core/target/z.jar z.sql.Main --dir .zrun --file examples/sql/demo.sql` |
| `sql/run-demo.sql` | `RUN CLASS` / `RUN SOURCE` 与 `$$` 原样代码块 | `java -cp zlang-core/target/z.jar z.sql.Main --dir .zrun --file examples/sql/run-demo.sql` |
| `zdb/demo.sql` | 内存关系表 SQL 与事务 | `java -jar zlang-core/target/z.jar --zdb --file examples/zdb/demo.sql` |

## 演示与标准库用例

| 路径 | 覆盖能力 | 运行命令 |
|---|---|---|
| `demos/dynamic-render/` | 运行目录热重载与 DOM 渲染 | `java -jar zlang-core/target/z.jar --demo` |
| `demos/live-graph/` | 多类实时对象与关系图（Web 演示台默认示例） | `java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.1-beta.jar` |
| `demos/string-demo/main.z` | 内置 `String` 驻留、拼接、`count(String)` | `java -jar zlang-core/target/z.jar --dir demos/string-demo` |
| `stdlib/std/**/*.z` | 214 个标准类（Z 源码实现） | `bash stdlib/build.sh` |
| `stdlib/tests/*.z` | 61 个 Z 源码级标准库测试 | `bash stdlib/test.sh` |

## v1 兼容示例（历史回归，勿作入门入口）

根目录下的 `hello.z`、`arith.z`、`logic.z`、`loop.z`、`factorial.z`、`class_field.z`、`gc_stress.z` 使用早期 `fn/var/->` v1 语法，仅保留用于 golden 回归与历史单测，**后续废弃**。新用户请使用 `examples/v2/`。

> 这些文件仍被 `z.Z2GcTest` 与 golden 测试按原路径引用，因此暂未物理移入 `examples/legacy/`；待测试路径解耦后再迁移。
