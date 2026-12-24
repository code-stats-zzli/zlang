# 命令行与 IDE 参考

> 所有命令均在仓库根目录执行，`zlang-core/target/z.jar` 由 `./mvnw clean verify` 生成（已内嵌 212 个标准类）。

#### 4.2 命令行入口

```bash
# ── 实时运行 / 源码直跑 ──
java -jar zlang-core/target/z.jar                                  # 零参数运行 Java 语法示例
java -jar zlang-core/target/z.jar v2/main.z                        # 运行 examples/ 下的指定 Java 语法示例
java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z   # 按相对/绝对路径运行任意 .z 文件
java -jar zlang-core/target/z.jar --all                            # 运行 examples/v2 全部 Java 语法示例
java -jar zlang-core/target/z.jar --dir examples                   # 按目录加载运行 main
java -jar zlang-core/target/z.jar --demo                           # 热重载动态渲染演示
java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z   # Java 风格源码直跑

# ── 编译执行 ──
java -cp zlang-core/target/z.jar z.compiler.Main examples/v2/main.z -o out.zbc
java -cp zlang-core/target/z.jar z.runtime.Main out.zbc
java -cp zlang-core/target/z.jar z.vm.Main out.zbc

# ── 带标准库与宿主能力运行（源码直跑 / 字节码运行）──
java -cp zlang-core/target/z.jar z.engine.Main app.z --lib build/stdlib/lib --fs-root . --args "a b"
java -cp zlang-core/target/z.jar z.vm.Main app.zbc2 --lib build/stdlib/lib --fs-root . --net --args "a b"
java -cp zlang-core/target/z.jar z.engine.ZTestMain stdlib/tests --lib build/stdlib/lib --fs-root /tmp

# ── 标准类库与独立类库（ZBC3，按类编译，无需库源码）──
bash stdlib/build.sh                                                  # stdlib/std/**/*.z -> build/stdlib/lib
java -cp zlang-core/target/z.jar z.compiler.ZbcMain stdlib/std --out-dir build/stdlib/lib
java -cp zlang-core/target/z.jar z.compiler.Main examples/zbc/app/Main.z -o build/zbc-example/app.zbc2 --lib build/stdlib/lib
java -cp zlang-core/target/z.jar z.vm.Main build/zbc-example/app.zbc2 --lib build/stdlib/lib
bash examples/zbc/build.sh                                            # 一键执行上面三步

# ── SQL 实时修改（可持久化对象平面）──
java -cp zlang-core/target/z.jar z.sql.Main --dir .zrun            # 交互控制台
java -cp zlang-core/target/z.jar z.sql.Main --dir .zrun --file examples/sql/demo.sql
java -cp zlang-core/target/z.jar z.sql.Main --dir .zrun "SHOW CLASSES;"
java -jar zlang-core/target/z.jar --sql --dir .zrun "SHOW CLASSES;"   # 统一启动器转发
java -cp zlang-core/target/z.jar z.sql.Main --dir .zrun --file examples/sql/run-demo.sql  # RUN + $$

# ── 源码引擎 + SQL 调试控制台（加载示例后立即调试）──
java -cp zlang-core/target/z.jar z.EngineSqlDebugMain              # 进入 REPL
java -jar zlang-core/target/z.jar --debug                          # 统一启动器转发

# ── Z 脚本 + SQL 统一交互 shell ──
java -jar zlang-core/target/z.jar --shell --dir .zrun              # 混输 Z 语句与 SQL 命令
java -cp zlang-core/target/z.jar z.shell.ZShellMain --sql "int x = 2; x + 3; SHOW CLASSES;"
java -cp zlang-core/target/z.jar z.EngineSqlDebugMain --sql "SHOW CLASSES; CALL @1.inc();"

# ── zdb 内嵌内存数据库 ──
java -cp zlang-core/target/z.jar z.db.ZdbEngineMain                # 无参数跑演示
java -jar zlang-core/target/z.jar --zdb --file examples/zdb/demo.sql
java -cp zlang-core/target/z.jar z.db.ZdbEngineMain --repl
```

#### 4.3 SQL 控制台实操（推荐调试方式）

```bash
java -cp zlang-core/target/z.jar z.EngineSqlDebugMain
```

进入后默认是 3 个示例的类，`Counter` 为 `@1`。可直接粘贴：

```sql
SHOW CLASSES;
DESCRIBE CLASS Counter;
SELECT OID, value, step FROM Counter;
UPDATE Counter SET step = 2 WHERE OID = @1;
CALL @1.inc();
SELECT OID, value, step FROM Counter;
EXIT;
```

`EngineSqlDebugMain` 常用参数：

```bash
--src <path>     # 指定源码文件，可重复
--dir <path>     # SQL 运行目录，默认 .zrun
--sql "..."      # 非交互执行内联 SQL 后退出
--file <path>    # 执行 SQL 文件后退出
--no-run         # 只加载类，不执行源码 main()
--no-seed        # 不自动创建默认值对象
```

#### 4.4 在 IntelliJ IDEA 中运行

打开项目根目录即可识别为单模块 Maven 项目，顶部运行下拉框已内置配置：

| 配置 | Main class | 作用 |
|---|---|---|
| `Z5 启动器` | `z.Launcher` | 推荐：无参数加载源码运行示例 |
| `Z7 源码引擎 + SQL 调试` | `z.EngineSqlDebugMain` | 加载示例并进入 SQL 控制台 |
| `Z6 zdb 内嵌数据库` | `z.db.ZdbEngineMain` | 内存 SQL 与事务演示 |
| `Z1/Z2/Z3` | `z.compiler.Main` / `z.runtime.Main` / `z.engine.Main` | 编译 / 字节码运行 / 源码直跑 |
| `Z4 动态渲染热重载` | `z.demo.DynamicRenderDemo` | 按目录加载 + 热重载 |

`z.Launcher` 的 Program arguments 支持：`--all` / `--dir <path>` / `--demo` / `--sql` / `--zdb` / `--debug` / `--help`。

> 若报 `找不到或无法加载主类 IDEA`：删除被填成字面量 `IDEA` 的旧配置，改用上面内置项；`Project SDK` 选 JDK 1.8+，working directory 为 `$PROJECT_DIR$`。

#### 4.5 统一交互 shell 的输入分流规则

`z.shell.ShellRouter` 按首个标识符把输入分到不同执行器，只做路由、不解析语法：

| 首标识符 | 分类 | 去向 |
|---|---|---|
| `SELECT` `INSERT` `UPDATE` `DELETE` `CREATE` `ALTER` `DROP` `SHOW` `DESCRIBE` `CALL` `RUN` `BEGIN` `COMMIT` `ROLLBACK` `CHECKPOINT`（大小写不敏感） | `SQL` | `SqlEngine.sql()` |
| `EXIT` | `EXIT` | 结束会话 |
| 其余首标识符或非标识符开头 | `Z` | Z 脚本执行器 |
| 空行或全为 `--` / `//` 注释 | `EMPTY` / `COMMENT` | 忽略 |

SQL 动词集合与 `SqlAst.Command` 的 16 种命令一一对应，Z 关键字与 SQL 动词无重叠。

Z 输入由 `z.shell.SessionBuffer` 缓冲：按括号/花括号配平判断多行续行（忽略字符串与注释），把顶层类与函数声明归入声明区、其余语句归入 `main()` 语句区，拼成一份完整 Z 程序交给引擎；执行失败时丢弃当前片段，不污染会话历史。

`z.shell.ZShell` 负责编排：SQL 命令直接调用 `SqlEngine.sql()`；Z 输入前面拼上 `SchemaSource` 渲染的 SQL Catalog 类定义，再交给绑定同一 `ObjectStore` 的 `ZEngine` 加载执行。裸表达式（如 `x + 2`）自动包装为 `print(x + 2);` 回显。每次 Z 输入按会话历史重放，只输出本次新增的 `print` 行；SQL 创建的对象与类在 Z 侧可见，Z 创建的对象可由 SQL `SELECT` 查询。不要在 shell 中重复声明与 SQL Catalog 同名的类，改用 `CREATE OR REPLACE CLASS ... FROM SOURCE`。
