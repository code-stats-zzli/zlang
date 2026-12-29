# TSL-J8 示例（分支 `feat/tsl-java8`）

目标：让 Java 8 jar 与 Z 源码共用同一条 Z AST / ZBC3 执行链路，并支持 TSL 事务实时改类与反向导出 Java 8 源码。

## P0：Java 8 jar 入口检查

```bash
java -cp zlang-core/target/classes z.Launcher --jar examples/j8/j8-demo.jar --main j8demo.J8Demo
# class 版本 major=52 (Java 8)；Manifest Main-Class；列出类与 main 入口
```

`j8-demo.jar` 由 `testdata/J8Demo.java` 用 JDK 8 编译打包，无外部依赖，原版运行输出 `J8:15`：

```bash
javac -encoding UTF-8 -source 8 -target 8 -d <build> examples/j8/testdata/J8Demo.java
jar cfe examples/j8/j8-demo.jar j8demo.J8Demo -C <build> .
java -jar examples/j8/j8-demo.jar
```

## P1：Z AST → Java 8 源码导出

```bash
java -cp zlang-core/target/classes z.Launcher --export-java examples/v2/main.z -o target/j8-export
javac -encoding UTF-8 -source 8 -target 8 -d target/j8-export-classes target/j8-export/*.java
java -cp target/j8-export-classes ZFunctions
```

导出结果与 `z.SourceMain examples/v2/main.z` 的 12 行输出完全一致。

## 当前边界

- P0 只做 jar 只读检查，**尚不执行 JVM 字节码**；
- P1 只做 Z → Java 8 源码导出，覆盖 8 个顶层声明、18 个 Stmt 与 18 个 Expr 节点；
- P2 起实现 Java 8 字节码 → Z AST 导入与 Z 指令执行、TSL 实时改类。
