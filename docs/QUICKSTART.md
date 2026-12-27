# 快速开始

从零到看到「实时修改」效果的最小路径。全部命令在仓库根目录执行。

## 1. 环境要求

- **JDK 1.8+**（`java -version` 确认）；项目自带 Maven Wrapper，**无需全局安装 Maven**。
- Windows 使用 `.\mvnw.cmd`，macOS / Linux / Git Bash 使用 `./mvnw`。

## 2. 获取并构建

```bash
git clone https://gitee.com/zhouzuoli/zlang.git
cd zlang
./mvnw clean verify
```

`verify` 会编译 `zlang-core` 与 `zlang-web`、把 212 个标准类内嵌进 `zlang-core/target/z.jar`，并运行全部 185 个 JUnit 用例（首次构建约 1–2 分钟，取决于网络与机器）。成功后可确认产物：

```bash
ls -lh zlang-core/target/z.jar         # 约 740 KB，含内嵌标准库
```

无需 Maven 的快速产物构建：`bash build.sh`（仅编译 `zlang-core` 到 `build/zlang.jar`）。

## 3. 30 秒体验：运行中建类、加方法、调用

```bash
java -jar zlang-core/target/z.jar --sql --dir .zrun-quickstart \
  "CREATE CLASS Counter (value int DEFAULT 10, step int DEFAULT 2); \
   ALTER CLASS Counter ADD METHOD doubleValue AS \"public int doubleValue() { return this.value * 2; }\"; \
   INSERT INTO Counter (value, step) VALUES (10, 2); \
   RUN CLASS Counter CALL doubleValue(); \
   SELECT value, step FROM Counter;"
```

真实输出：

```text
CREATED Counter version=1
ALTERED Counter version=2
INSERTED 1
OID
@1
RUN Counter.doubleValue -> 实例 1，成功 1，失败 0
OID | status | result
@1 | OK | 20
value | step
10 | 2
```

`ALTER CLASS ... ADD METHOD` 的方法体就是一段 Z 源码，运行时会重新渲染成源码、走同一套 `Parser + Sema` 校验，因此「改类」和「写源码」使用同一个类型系统。重跑前删除 `.zrun-quickstart` 可从干净状态开始。

## 4. 跑一段 Z 源码（双模式）

```bash
# 源码直跑
java -cp zlang-core/target/z.jar z.SourceMain examples/v2/main.z

# 使用内嵌标准库编译成 .zbc2，再用字节码 VM 执行
java -cp zlang-core/target/z.jar z.compiler.Main --stdlib examples/zbc/app/Main.z -o out.zbc2
java -cp zlang-core/target/z.jar z.vm.Main out.zbc2 --stdlib
```

两种模式共享同一对象堆与 GC，并有双模式逐字节一致性测试保证结果不漂移。

> 注意：`--stdlib` 会把 `std.util.Counter` 等标准库短名带入全局命名空间；若示例自己在无 `package` 下声明同名类（如 `examples/v2/main.z` 中的 `Counter`），会发生短名冲突。无标准库的纯语言示例直接用 `z.SourceMain` 运行，标准库示例参考 `examples/zbc/app/Main.z`。

## 5. SQL 控制台与 Web 演示台

```bash
# 加载示例并进入源码 + SQL 调试控制台
java -cp zlang-core/target/z.jar z.EngineSqlDebugMain

# Web 演示台（源码树、SQL 控制台、堆关系图）
java -jar zlang-web/target/dev.zlang-zlang-web-demo-0.9.1-beta.jar
# 浏览器打开 http://localhost:8080
```

在 SQL 控制台中可直接粘贴：

```sql
SHOW CLASSES;
DESCRIBE CLASS Counter;
UPDATE Counter SET step = 2;
SELECT OID, value, step FROM Counter;
EXIT;
```

## 6. 验证与下一步

```bash
bash stdlib/test.sh        # 61 个 Z 源码级标准库测试
bash tests/run-tests.sh    # 7 个 golden 用例
```

- 想看语言与 SQL 全貌 → [语言与 SQL 特性全览](FEATURES.md)
- 想查全部命令 → [CLI 参考](CLI-REFERENCE.md)
- 想找示例 → [示例清单](../examples/README.md)
- 想嵌入宿主应用 → [公共 API 稳定性政策](API-STABILITY.md)
