# 文档索引

按读者角色组织。第一次接触建议从 [快速开始](QUICKSTART.md) 与 [语言与 SQL 特性全览](FEATURES.md) 入手。

## 使用者

| 文档 | 内容 |
|---|---|
| [Z 语言与九项特殊能力](Z-SUPERPOWERS.md) | 语言内核 + 逐章能力演示：程序自迭代、SQL 实时修改、代码级事务、切入式、脚本、交互等，每项配示例与真实效果 |
| [快速开始](QUICKSTART.md) | 环境要求、构建、30 秒体验、源码直跑 / 编译执行 / SQL 热改最小路径 |
| [语言与 SQL 特性全览](FEATURES.md) | 单一内核、核心特点、类 Java 语法、SQL 语法、标准库清单、并发与安全边界 |
| [CLI 参考](CLI-REFERENCE.md) | 全部命令行入口、SQL 控制台实操、IntelliJ IDEA 运行配置 |
| [Z 语言语法、操作与 SQL 操作完整示例手册](Z-SYNTAX-SQL-COOKBOOK.md) | 以可运行示例覆盖 Z 语法（类型/运算/控制流/类/异常/标准库/泛型/注解/Lambda）、SQL 全命令、Z + SQL 混用与实测边界 |
| [示例清单](../examples/README.md) | 按能力分类的示例、运行命令与 v1 兼容示例说明 |
| [Web 演示台](WEB-DEMO.md) | HTML/JS 演示台功能与 REST API 列表 |
| [Z 语言推荐文章](RECOMMEND-ARTICLE.md) | 可发布的完整推荐稿：程序即 SQL 数据、严格语义事务、三段实跑与横向对比 |
| [CSDN 推文稿](CSDN-POST.md) | 《Z 语言：第一门事务型静态语言（TSL，Transactional Static Language）》：发明动机、Spring 内嵌与 zlib 纯 Z Web 框架双实战、实现原理、横向对比、适用场景与缺点边界 |
| [zlib 能力演示与推荐](ZLIB-DEMO-GUIDE.md) | Beta 之后第一个完整 Z 内部业务框架：能干什么、五个必看演示（含变更集事务发布与失败整体回滚）、核心机制速览与一键复现 |

## 贡献者

| 文档 | 内容 |
|---|---|
| [锁示例与完整类执行流程原理](Z-LOCK-AND-EXECUTION-PRINCIPLE.md) | 可实测的 synchronized/Mutex/双线程竞争示例、Block/Stmt/Expr 节点全集、new 与父类查找、线程与锁对象存放、SQL 改类回流 |
| [完整类持有树结构图](Z-CLASS-HOLDING-TREE.md) | 竖向树展开：入口类字段持有、Catalog→AST→类型表→执行类表、按 oid 分派执行、SQL 改类回流与两个汇聚点 |
| [Z 语言原理与完整类结构架构](PRINCIPLE-AND-CLASS-ARCHITECTURE.md) | 从程序/SQL 输入到执行与事务落地的分层架构图、三条端到端链路、逐层类结构树与真实字段清单、类关系与五个关键机制 |
| [能力与实现原理完整文档](LANGUAGE-INTERNALS.md) | 能力全景、执行流程、词法与全部语法解析、AST 节点、语义检查、AST 解释、字节码与 VM、SQL 热更新、多线程与锁、GC |
| [数据库引擎完整流程与原理](DB-ENGINE.md) | 当前已实现的 z.db：分层、内存真相源、`.zrun` 磁盘格式、SQL 全链路、严格语义事务、并发隔离、命令全集、元数据、重启恢复与端到端实测 |
| [类与对象存储与多版本原理全解](Z-STORAGE-ARCHITECTURE.md) | 类/对象存储与修改、查找、元数据入口、引用一致性与多版本现状图解 |
| [类加载、运行逻辑与修改类完整图解](CLASS-LOADING-AND-MUTATION.md) | **已实现**：包路径唯一与 `STDLIB > EXTENSION > APP` 优先级、项目源码全量常驻可改、依赖按需解析与卸载、对象 GC、`checkWritable` 与事务改类全流程图解 |
| [类加载器、类路径与项目工程化完整设计](PROJECT-METADATA-DESIGN.md) | 原设计推演与拆分评估（阶段 1–8 已落地并修正为分层生命周期模型，`.zpak` 签名/历史栈治理仍属演进） |
| [项目结构与边界](PROJECT-STRUCTURE.md) | 模块依赖图、目录结构、依赖约束、测试结构、兼容性矩阵、工程待办 |
| [贡献指南](../CONTRIBUTING.md) | 开发环境、测试命令、PR 流程、Z 源码格式约定 |
| [AI 维护规则](../AGENTS.md) | 不可违反的分层边界、工作方式与验证清单 |
| [行为准则](../CODE_OF_CONDUCT.md) | 社区互动基本规范 |
| [架构目标与扩展点](ARCHITECTURE.md) | 目标架构设计 |
| [AI 使用说明](AI-USAGE.md) | 详细任务路由、任务卡模板与代码生成规则 |
| [单模块架构与路线图](../DESIGN.md) | 历史设计文档 |

## 集成者

| 文档 | 内容 |
|---|---|
| [公共 API 稳定性政策](API-STABILITY.md) | 对外入口成熟度（stable / experimental / frozen）与语义化版本策略 |
| [架构目标与扩展点](ARCHITECTURE.md) | 内核边界、扩展点与集成方式 |
| [Web 演示台 REST API](WEB-DEMO.md#rest-api) | HTTP 接口契约与运行态快照 |
| [ZBC3 格式规格](../spec/zbc-format.md) | 字节码二进制格式（第 5 节为 ZBC3 按类格式） |

## 设计规格（`spec/`）

- [Z2 完整设计](../spec/Z2-Java-SQL-Design.md)：Java 语法、八类型、SQL 实时修改
- [String 标准库设计](../spec/String-standard-library-design.md)
- [Schema 引擎设计](../spec/schema-engine-design.md) · [SQL 命令引擎设计](../spec/sql-command-engine-design.md)
- [Z-Language v1 规格](../spec/Z-Language.md)（历史兼容语法）
