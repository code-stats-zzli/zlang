# 贡献指南

感谢对 Z 语言（Z-Live Kernel）的关注。本项目既接受人类贡献者，也维护 [AGENTS.md](AGENTS.md) 作为 AI 维护规则；两者约束一致。

## 1. 开发环境

- JDK 1.8+，项目自带 Maven Wrapper（`./mvnw` / `.\mvnw.cmd`），无需全局 Maven。
- 推荐 IntelliJ IDEA：直接打开仓库根目录，运行配置已内置 `Z5 启动器`、`Z7 源码引擎 + SQL 调试`、`Z6 zdb 内嵌数据库` 等（详见 [CLI 参考](docs/CLI-REFERENCE.md#44-在-intellij-idea-中运行)）。

## 2. 构建与测试

```bash
./mvnw clean verify        # 必跑：全模块编译 + 185 个 JUnit 用例 + 内嵌标准库生成
bash stdlib/test.sh        # 61 个 Z 源码级标准库测试
bash tests/run-tests.sh    # 7 个 golden 用例
```

涉及语言、字节码或 SQL 的改动，还必须验证双模式一致性与重启恢复；不要让测试通过而修改 golden 期望值。

## 3. 分层边界（硬性）

```text
lang       不得依赖 runtime / compiler / engine / db
bytecode   不得依赖任何业务包
runtime    不得依赖 compiler / engine / db
compiler   不得依赖 runtime / engine / db
host       只做宿主编排，不写语言/SQL/存储规则
web        只做 HTTP 边界，不得被 core 依赖
```

完整边界与模块依赖图见 [docs/PROJECT-STRUCTURE.md](docs/PROJECT-STRUCTURE.md)。跨目录调用只走 `api/` 接口，禁止通用 `Util/Manager/Helper` 垃圾桶。

## 4. 编码与格式约定

- **Java 源码**：UTF-8、4 空格缩进；新增公共类补 Javadoc；不删除旧入口（`z.compiler.Main`、`z.runtime.Main`、`z.engine.Main`、`z.Launcher`、`z.sql.Main`）。
- **Z 源码（标准库）**：放在 `stdlib/std/<package>/` 下，首行 `package std.<pkg>;`，类/方法用 4 空格缩进，`public` 成员补简短中文注释；`extern` 函数必须出现在 [stdlib/zlib.json](stdlib/zlib.json) 白名单中；新增类后同步更新 `StdlibLibraryTest` 与 `EmbeddedStdlibTest` 的期望类数。
- **新功能**：必须先补规格/接口，再补同目录单元测试；涉及语言/字节码须补解释器与 VM 双模式一致性测试。

## 5. PR 流程

1. 从主分支创建特性分支，一次 PR 只改一个主要功能边界。
2. 按上方命令完成全量验证，并在描述中说明：[边界] / [文件] / [行为] / [测试] / [风险]。
3. 文档同步：新增命令或类库时更新 [README.md](README.md) 与对应 `docs/` 页面；文档入口原则见 [docs/README.md](docs/README.md)。
4. 提交信息简明描述行为变化；不提交 `.zrun` 会话数据或构建产物。

## 6. 提问与报告

使用 Issue 模板提交 bug、功能请求或文档改进，尽量附带最小复现（`.z` 或 `.sql` 片段）、运行命令、实际与期望输出、JDK 版本。社区互动请遵守 [行为准则](CODE_OF_CONDUCT.md)。
