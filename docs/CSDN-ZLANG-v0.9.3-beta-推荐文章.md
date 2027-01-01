# 把「类」写进数据库之后：Z 语言 v0.9.3-beta 发布，一条 SQL 改掉运行中代码，服务不用重启

> **完整 Gitee 仓库地址（放最前面，可直接复制）**
>
> - Z 语言内核与三场景演示台：**https://gitee.com/zhouzuoli/zlang**
> - 纯 Z 实现的轻量级 Web 框架 zlib：**https://gitee.com/zhouzuoli/zlib**
> - 纯 JS 类 Vue 响应式框架 zlite：**https://gitee.com/zhouzuoli/zlite**
> - 模型驱动块级编辑器 zedit：**https://gitee.com/zhouzuoli/zedit**
> - 原版 Omni Agent（界面来源）：**https://gitee.com/zhouzuoli/omni-code**
> - v0.9.3-beta 发行页：**https://gitee.com/zhouzuoli/zlang/releases**

## 目录

- [1 作者与他的仓库](#1-作者与他的仓库)
- [2 动机：为什么静态类型与在线改代码一直互斥](#2-动机为什么静态类型与在线改代码一直互斥)
- [3 Z 语言是什么：TSL 与 SQL 数据平面](#3-z-语言是什么tsl-与-sql-数据平面)
- [4 当前版本 v0.9.3-beta：功能与三个发行包](#4-当前版本-v093-beta功能与三个发行包)
- [5 三种运行形态：全部来自真实项目与真实服务](#5-三种运行形态全部来自真实项目与真实服务)
- [6 原理：类如何执行、如何被事务化替换](#6-原理类如何执行如何被事务化替换)
- [7 执行：30 秒跑起来与真实接口链路](#7-执行30-秒跑起来与真实接口链路)
- [8 边界、适用场景与版本规划](#8-边界适用场景与版本规划)
- [9 图片与复制粘贴说明](#9-图片与复制粘贴说明)

---

## 1 作者与他的仓库

**zhouzuoli（Gitee：zzli）**，Z 语言创始人、「事务型静态语言（TSL，Transactional Static Language）」首创概念提出者，MUCP（模型统一连接协议）协议与 WWAIC（全周项目 AI 工程）概念提出者，不依赖 Tomcat / Spring / MyBatis 的 Java Web 开发平台 CodeStats 作者。

全部项目集中在 Gitee 账号 **https://gitee.com/zhouzuoli**，彼此是一条自底向上的技术链：

| 层级 | 项目 | 定位 | 仓库 |
|---|---|---|---|
| 语言内核 | **zlang** | 首个 TSL 实现；把类定义、方法体、对象与 Catalog 放进 SQL 数据平面 | https://gitee.com/zhouzuoli/zlang |
| 业务框架 | **zlib** | 全栈 Z 源码实现的轻量级 Web 框架（IoC / MVC / MyBatis / 连接池 / zdb / 动态发布） | https://gitee.com/zhouzuoli/zlib |
| 前端框架 | **zlite** | 纯 JS 类 Vue 响应式框架：模板编译、组件化、71 个 UI 组件 | https://gitee.com/zhouzuoli/zlite |
| 编辑器 | **zedit** | 纯 JS 模型驱动块级编辑器与 Agent 工作台 | https://gitee.com/zhouzuoli/zedit |
| Agent 原型 | **omni-code** | Omni Agent 原版工作台与能力体系（zlib 纯 Z 复刻其契约） | https://gitee.com/zhouzuoli/omni-code |
| 早期平台 | **CodeStats** | 完全自研的 Mini Tomcat / Mini Spring / Mini MyBatis 平台 | https://gitee.com/zhouzuoli/code-stats |
| 模型协议 | **mucp** | 面向 AI Agent 的统一接入控制协议 | https://gitee.com/zhouzuoli/mucp |

`zlang` 不是给 Java 热部署打补丁，而是从语言语义层重新回答一个问题：**能不能像改数据库记录一样，安全地修改一个静态类型语言里正在运行的类？**

---

## 2 动机：为什么静态类型与在线改代码一直互斥

「程序即数据」并不新鲜：Lisp 把代码当数据，反射、`eval`、ClassLoader 热替换让「运行中改程序」早已做得到。但始终存在一道分界线：

- **动态语言**能改，却缺少编译期静态契约；
- **静态语言**有静态契约，却不敢在线改——改到一半出错，代码已变、对象已变，回不到上一个正确状态。

真正让静态语言不敢在线改代码的，是三件事没在同一层闭合：

| 缺什么 | 后果 |
|---|---|
| 没有严格语义事务 | 改到一半失败，代码与对象处于半成品状态 |
| 代码与对象状态分离 | 换类之后老对象、调用链是否还一致只能靠赌 |
| 缺少静态校验与版本控制 | 改坏了退回哪个版本、失败命令是否留痕，没有语言级保证 |

Z 语言的答案是 **TSL**：**静态类型检查 + 数据库级严格事务 + 运行中实时改类**合入语言内核，三件事在同一个内核闭合：

1. 改之前先用 `Parser + Sema` 证明类型正确；
2. 把类定义、方法体源码和对象堆一起放进 SQL 数据平面，由 `BEGIN / COMMIT / ROLLBACK` 与 WAL 保护；
3. `COMMIT` 成功即替换类版本，**已持有对象的 OID 与字段值不变**，下一次方法调用按新类定义动态分派，服务不重启。

---

## 3 Z 语言是什么：TSL 与 SQL 数据平面

**Z 语言（事务型静态语言，TSL）**是一门独立语言，语法与类型系统不绑定任何实现语言；当前版本由 Java 8 实现内核与运行时，零第三方依赖，单个 `z.jar` 内嵌 **216 个 Z 源码标准类**。

| 维度 | 当前能力 |
|---|---|
| 类型与语法 | 8 种基础类型、类 / 接口 / 继承 / 泛型 / 受检异常 / Lambda / 注解；`Parser + Sema` 全量静态类型校验 |
| 双执行路径 | 源码直跑（`Interpreter`）与编译执行（`Compiler → ZBC3 v10 → Vm`）共享同一 `ObjectTable`，结果一致 |
| TSL 核心 | 类定义、方法体与对象同处 SQL 数据平面；严格快照事务 + WAL + 快照恢复；`COMMIT` 前全量语义校验，失败一键回滚 |
| 运行期演化 | `CREATE OR REPLACE CLASS`、`ALTER CLASS ADD METHOD`、`BEGIN/COMMIT/ROLLBACK`；旧对象不重建、不重启 |
| 嵌入式 API | `ZEmbed.inMemory()` / `persistent(Path)` 多实例；启动 SQL 初始化类与固定 `@1` 对象；Java 侧持有 ZObject 并手动分派 |
| TSL-J8 | Java 8 及以下 jar（`major ≤ 52`）离线解码为 Z AST，与 `.z` / `.zbc` 共享 `Catalog + ObjectStore`，可事务改类与反编译导出 |
| 安全边界 | `NativeRegistry` 白名单 `extern`，`--fs-root` / `--net` / `--process` 显式授权 |

一条最典型的 TSL 语句：

```sql
BEGIN;
CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2);
ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) {
    return "v2: 你好 " + name;
}$$;
ALTER CLASS Greeter ADD METHOD times AS $$public int times(int k) {
    return k * 2;
}$$;
COMMIT;
```

提交前如果任一方法体类型检查不通过，整组语句回滚到提交前快照；提交成功后，Java 侧此前已经持有的 `@1:Greeter` 对象**不用重新获取**，下一次调用 `hello("ZLang")` 直接得到 `v2: 你好 ZLang`。

---

## 4 当前版本 v0.9.3-beta：功能与三个发行包

**当前版本 `v0.9.3-beta`**（组织标识 `dev.zlang`，ZBC3 v10，`z.stdlib 3.5.0`，216 个 Z 源码标准类，Git 标签 `v0.9.3-beta`）。本版本核心是**三种运行形态的真实场景演示 + 三个独立发行包**，全部基于仓库真实代码与运行态服务，并附真实运行截图。

| 包 | 文件 | 能干什么 |
|---|---|---|
| **zlang**（内核） | `dev.zlang-zlang-core-0.9.3-beta.jar`（兼容别名 `z.jar`） | 零依赖内核 fat jar；CLI、TSL SQL 数据平面、`ZEmbed` 嵌入、TSL-J8 导入导出 |
| **web**（三场景演示台） | `dev.zlang-zlang-web-embed-0.9.3-beta.jar` | Spring Boot 宿主演示台（8080）：真实演示「内嵌脚本」「内嵌 Spring」，并真实探测 28080 上的 zweb |
| **zweb**（z + zlib + 前端整合包） | `dist/zweb-v0.9.3-beta.zip` | 解压即跑，**唯一 z main 入口**（28080）：纯 Z 全栈服务，88 路由 / 18 IoC Bean / 182 `.z` / 198 AST 类；兼容 Spring 风格配置，不启动 Java Spring 容器 |

验证结果：`./mvnw verify` 内核 249 + web 42 JUnit 用例通过；`zlang-web/test.sh` 与 zweb 自带 `test.sh` 均为 **17 通过, 0 失败**（169/169 类库单元）；三个包均解压实跑验证。

![三场景总览：内嵌脚本 / 内嵌 Spring / Z 语言服务自己](demos/screenshots/v093-00-overview.png)

---

## 5 三种运行形态：全部来自真实项目与真实服务

### 5.1 场景① Java 内嵌脚本：老对象不重建，SQL 改类立即分派

真实代码：`web/src/main/java/z/web/ZEmbedService.java` 启动时执行 `embed-init.sql`，并在 Java 侧固定持有 `@1:Greeter` 的 `ZObject`。页面「① 内嵌脚本」页签通过 `/embed/*` 真实接口完成 10 步链路：默认脚本 → 固定对象 → 调用 `hello` → SQL 事务改类 → 同一 OID 调用 `hello` 得到 `v2: 你好 ZLang` → 新增 `times(21)=42` → AST 多类持有树。

![场景① 内嵌脚本：SQL 实时改类后同一固定对象执行新代码与 AST 持有树](demos/screenshots/04-embed-live-reclass.png)

### 5.2 场景② 内嵌 Spring：Spring Boot 提供 REST 边界，Z 引擎负责语义与事务

真实代码：`web/src/main/java/z/web/ZEmbedController.java` + `ZScenarioController.java`。Spring Boot 不替代 Z 引擎，只把 HTTP 请求转成对 `ZEmbedService` 的调用；页面点击「一键跑 Spring 内嵌链路」逐步展示 8 步真实请求与响应（`/embed/info` → `/embed/object` → `/embed/object/call` → `/embed/sql` 改类 → 再调用 → `/embed/sql` 回滚 → 再调用恢复）。

![场景② 内嵌 Spring：REST 边界与 8 步真实请求响应轨迹](demos/screenshots/v093-02-embed-spring.png)

### 5.3 场景③ Z 语言服务自己：z main 单一入口的纯 Z 全栈服务

`zweb` 由 `z.engine.Main` 以 `z main` 单一入口运行 `src/main/z/main.z`：

```z
import z.spring.boot.SpringApplication;
SpringApplication.run("z.demo");
```

容器、IoC、MVC、MyBatis 注解映射、连接池、JDBC、zdb、动态发布全部是 Z 源码实现，仅依赖 `lib/z.jar`；`application.properties` 保留 Spring 风格配置键，由 Z 侧 `ConfigLoader` 读取，**不启动 Java Spring 容器**。`web` 演示台通过 `/api/scenarios/zweb/probe` 真实探测它的运行态。

![场景③ Z 语言服务自己：88 路由 / 18 Bean / 182 .z / 198 AST 类 / 216 标准类](demos/screenshots/v093-03-zweb-service.png)

### 5.4 统一开发工作台与纯 Z OmniCode

`zweb` 前端基于自研 **zlite + zedit**，7 个顶层页签：项目介绍、数据库操作、API 接口、全量代码、AST 类持有树、动态业务、OmniCode；支持 9 套主题与 `?tab=` / `?theme=` 直达。项目介绍页逐项讲解 ZLang / zlib / ZLite / ZEdit 四个组件的原理。

![项目介绍：四个组件的原理、运行态全貌与分层架构](demos/screenshots/07-zlib-workbench-home.png)

![API 接口：88 个已注册路由清单与在线请求测试](demos/screenshots/08-zlib-api-routes.png)

![动态业务：左侧修改 Demo 业务类，右侧新增 Z 业务代码即时调用](demos/screenshots/09-zlib-live-business.png)

OmniCode 页签**原样复用** `omni-code` 原版界面（`Zedit.mountWorkbench` 驱动），后端以纯 Z 适配 `/api/tools`、`/api/chat/stream`、`/api/research`、`/api/memory*` 等 24 个契约路由，注册 13 项纯 Z 能力，并带来源分级准确层（`tool_result > catalog > memory > inference`）。

![原版 OmniCode 工作台界面（纯 Z 后端协议适配）](docs/omnicode-original-ui.png)

### 5.5 TSL-J8、Z + SQL 终端与智能补全

v0.9.2 起加入的 TSL-J8 在 v0.9.3-beta 保留：`j8-shop.jar`（5 类）导入后进入同一 Catalog，可 SQL 事务修改 `ShopRule` 并在正常业务接口看到 `CNY → USD` 变化后回滚；`j8-incompatible.jar` 因 `major=55` 与 `invokedynamic` 被原子拒绝，已加载业务不受影响。

![导入 Jar：5 类导入 → 持有树 → 事务改 ShopRule → 业务 API 改类前后对比](demos/screenshots/05-jar-import-live-reclass.png)

![不兼容 jar 原子拒绝安装，已加载业务请求仍正常](demos/screenshots/06-jar-incompatible-error.png)

![Z + SQL 命令交互窗口与右侧全局环境](demos/screenshots/01-repl-command-window.png)

![运行态源码树、zedit 编辑器与运行日志](demos/screenshots/02-runtime-code-tree.png)

![216 个标准类的实时智能补全](demos/screenshots/03-code-completions.png)

---

## 6 原理：类如何执行、如何被事务化替换

### 6.1 一次 Z 方法与 SQL 改类的完整链路

```text
Z 源码 / .zbc / .jar(major≤52)
        ↓  Parser  →  AST
        ↓  Sema    →  静态类型校验（字段、方法签名、表达式、受检异常）
        ↓  Catalog + ObjectStore（类定义、方法体源码、对象堆同处 SQL 数据平面）
        ↓
   ┌────┴────────────────────────────────────┐
   ↓                                         ↓
Interpreter（源码直跑）            Compiler → ZBC3 v10 → Vm（编译执行）
   └────┬────────────────────────────────────┘
        ↓  共享同一 ObjectTable
  NativeRegistry 白名单 extern（反射 / 注解 / AST / JDBC / zclass.*）
```

运行期改类走的是同一条语义管道：

```text
BEGIN → 类 DDL 入 SQL 数据平面 → 全量 Parser + Sema 校验
        ├─ 失败：ROLLBACK 到提交前快照（类定义与对象版本一起恢复，失败命令不留痕）
        └─ 成功：COMMIT 写入新类版本 → 旧对象 OID 不变
                 → 下一次方法调用按新类定义动态分派（无需重建对象、无需重启服务）
```

事务提交同时同步 `AnnotationStore` 与反射元数据，使运行期新增的 `@RestController` / `@Service` 也能被扫描到；动态类优先于同名 `.zbc`，避免旧字节码覆盖新定义。

### 6.2 zlib 如何做到「改完类，Bean 还在、路由还通、失败能整体回滚」

zlib 的 `BusinessPublisher.z` 把内核能力和框架容器接成一个变更集事务：

```text
多文件 Z 源码 → 路径/包名/重复类校验
   → 写文件 → zclass.commit(classNames, sources)  [内核语义校验 + 原子提交]
   → AnnotationConfigApplicationContext.publishBatch  [两阶段：先全部注册与实例化，再统一 @Autowired]
   → RequestMappingHandlerMapping.replaceController    [重建路由]
   → AST 缓存失效
   任一步失败：逆序恢复 Bean / 注入 / 路由 / 内核类定义 / 文件
```

多类互相依赖时先全部注册再统一注入，解决顺序问题；带容器注解的类注册 Bean 并刷新路由，**无注解类只要语法语义正确也照样发布进内核**，可作为普通工具类被其它业务调用。

---

## 7 执行：30 秒跑起来与真实接口链路

从 https://gitee.com/zhouzuoli/zlang/releases 下载 `v0.9.3-beta` 三个包：

```bash
# ① zlang 内核 CLI（列出 216 个内嵌标准类）
java -jar dev.zlang-zlang-core-0.9.3-beta.jar --help

# ② web 三场景演示台（8080）
java -jar dev.zlang-zlang-web-embed-0.9.3-beta.jar
# http://127.0.0.1:8080/?tab=overview

# ③ zweb 整合包（28080，z + zlib + 前端，唯一 z main 入口）
cd zweb && bash run.sh
# http://127.0.0.1:28080/
```

真实链路可以直接用 curl 验证：

```bash
# 内嵌运行时信息（固定对象 @1:Greeter）
curl -s http://127.0.0.1:8080/embed/info
curl -s http://127.0.0.1:8080/embed/object

# 同一 OID 调用改写后方法
curl -s -X POST http://127.0.0.1:8080/embed/object/call \
  -H "Content-Type: application/json" \
  -d '{"oid":1,"method":"times","args":[21]}'
# {"ok":true,"result":42}

# 探测纯 Z 服务 zweb 的真实运行态
curl -s http://127.0.0.1:8080/api/scenarios/zweb/probe
curl -s http://127.0.0.1:28080/api/framework/overview
# {"ok":true,"routes":88,"beans":18,"zFiles":182,"astClasses":198,"stdlibCount":216,...}
```

复现本文全部截图的方式见 [docs/THREE-SCENARIOS.md](docs/THREE-SCENARIOS.md)；zlib 演示见 [docs/ZLIB-DEMO-GUIDE.md](docs/ZLIB-DEMO-GUIDE.md)。

---

## 8 边界、适用场景与版本规划

**当前边界（诚实说明）**：`v0.9.3-beta` 多数对外 API 仍为 `experimental`；SQL 暂不支持 `JOIN` / 子查询 / `ORDER BY` / 聚合；无动态代理、FFI 与完整 Java 反射；同一持久化目录不可并发打开两套 `ZEmbed`；TSL-J8 仅支持 Java 8 及以下可表达子集。Z 没有第三方包生态，扩展路径为：自己用 Z 实现、导入范围内 Java 8 jar、或通过 `NativeRegistry` 桥接内核能力。

**适用场景**：简单业务与内部工具、需要运行中实时修改代码或演示新增业务的场景、TSL 语言特性体验与 Agent 自迭代（观测 → 改写 → 静态校验 → 提交 / 回滚）。

**版本规划**：`v0.9.x` 完成 Java 内嵌 + 动态改类与生态落地（`zlib` 作为第一个完整纯 Z 业务框架）→ `v1.0` 稳定核心 API → 多语言宿主内嵌探索 → C 实现内核去 JVM 依赖 → 通用语言与工具链。实现语言不设限，Java 8 是当前工程选择，不是 Z 的语言边界。

---

## 9 图片与复制粘贴说明

本文所有截图均来自 **`v0.9.3-beta` 真实项目与真实运行服务**（`web:8080` 与 `zweb:28080`），无设计稿与示意图。

另提供 **`docs/CSDN-ZLANG-v0.9.3-beta-可直接粘贴.html`**：图片已 base64 内嵌、目录支持点击跳转，用浏览器打开后全选复制，可直接粘贴进 CSDN 编辑器，无需逐张上传；若使用本 Markdown 原文，按插图位置逐张拖入对应 PNG 即可。

> 仓库：https://gitee.com/zhouzuoli/zlang · 演示框架：https://gitee.com/zhouzuoli/zlib
