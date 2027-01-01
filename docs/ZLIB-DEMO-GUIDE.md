# zlib 能力演示与推荐：Beta 之后第一个完整的 Z 内部业务框架

> **zlib 完整地址：https://gitee.com/zhouzuoli/zlib** ｜ CSDN 完整推荐文：`zlib/docs/CSDN-zlib-推荐文章.md`（另附图片内嵌可直接粘贴版 `zlib/docs/CSDN-zlib-可直接粘贴.html`）
>
> 本文是 `zlang` 发布 `v0.9.2-beta` 之后，紧接着对「Z 内部项目能力」的演示与推荐：讲清楚 [`zlib`](https://gitee.com/zhouzuoli/zlib) **能干什么、演示什么、怎么复现**。数据基于 2027-01-01 最新主干（`zlib` `b98e21c`，运行工作台实测 88 个 HTTP 路由 / 18 个 IoC Bean / 181 个 `.z` 源码文件 / 198 个 AST 类 / 216 个内嵌标准类 / ZBC3 v10，`bash test.sh` 17/17 通过）。
>
> **最新迁移**：zlib 已完整迁入本仓库 `zlang-web`（`src/main/z` + `resources`，唯一默认入口 z main、兼容 Spring 风格配置，zlib 保留独立 z 入口；OmniCode 界面与 `omni-code` 完全一致），详见 [`docs/ZLIB-MIGRATION.md`](ZLIB-MIGRATION.md)。

---

## 1 一句话定位：能干什么

**zlib 是用 Z 语言自己写出来的完整轻量级 Web 业务框架**：Tomcat 式容器、Spring 式 IoC/MVC、分级日志、MyBatis 注解层、连接池、JDBC 与内存数据库 `zdb`，连同统一开发工作台，全部是 Z 源码（169 个 `src/**/*.z`，含 11 个 OmniCode 类），**没有任何 Java 业务代码，运行时只依赖一个 `lib/z.jar`**。

更重要的是，它把 `zlang` 的 TSL（事务型静态语言）语义接到了框架生命周期：

> **改完任意业务类之后，它仍然被 Spring 式 IoC 容器管理、仍然被 MVC 注册为路由、与其他 Bean 的 `@Autowired` 依赖保持完整；一次可提交多个互相依赖的类，无注解类也能发布，任一步失败则类、注解、Bean 与路由整体事务回滚，服务不重启。**

这正是 `zlang` 内核能力从「SQL 改类演示」走向「完整业务框架」的关键一步。

---

## 2 为什么紧接着 Beta 推荐它

`zlang` 的三层能力可以一句话区分：

| 层次 | 能力 | 代表 |
|---|---|---|
| ① 内嵌 Java / Spring | `ZEmbed` 嵌入 Java / Spring 宿主，SQL 改类、老对象不重建 | `zlang-web`「内嵌」页签（[04-embed-live-reclass.png](demos/screenshots/04-embed-live-reclass.png)） |
| ② Z 内部再内嵌 Z | SQL 数据平面内嵌方法体；`ZHost` / `std.host.Host` 会话内嵌执行动态 Z 源码 | `ALTER CLASS ... $$Z 源码$$`、`dynamic/*.z` |
| ③ 纯 Z 实现 Spring 式框架 | 容器 / IoC / MVC / ORM / 数据库全 Z 化，**任意业务类都被容器管理地事务化在线发布** | **`zlib`（本文主角）** |

`zlang` 回答「语言内核如何安全地在线演化」，**`zlib` 回答「用这门语言能不能真正写出可承载业务的完整框架，并且改完还能被框架管理」**。它是 TSL 最完整的落地样本，也是体验 TSL 特性的入口。

---

## 3 五个必看演示

### 演示 1 一键启动，一屏看清运行态全貌

```bash
git clone https://gitee.com/zhouzuoli/zlib.git
cd zlib
bash run.sh        # Windows 双击 run.bat
# 浏览器打开 http://127.0.0.1:28080（需 --net --process --fs-root . 显式授权）
```

首页是基于作者自研 `zlite + zedit` 的 6 页签统一工作台：项目介绍、数据库操作、API 接口、全量代码、AST 类持有树、业务演示与新增；运行态统计（48 路由 / 16 Bean / 216 标准类 / 连接池上限 10）全部来自真实服务。

![zlib 统一工作台 · 项目介绍](../demos/screenshots/07-zlib-workbench-home.png)

### 演示 2 全 Z 业务闭环：从 HTTP 到内存数据库

按 Spring / MyBatis 的熟悉写法写 Z 代码，全链路没有一行 Java 业务代码：

```java
@Mapper
public interface TaskMapper {
    @Select("SELECT * FROM biz_task WHERE status = #{status} ORDER BY id")
    ArrayList<TaskItem> findByStatus(@Param("status") String status);

    @Insert("INSERT INTO biz_task (title, status) VALUES (#{title}, #{status})")
    int insert(TaskItem item);
}
```

```text
TaskController → TaskService → TaskMapper(@Mapper 代理)
  → SqlParser(#{}→?) → JdbcTemplate → SimpleDataSource 连接池
  → PooledConnection → JDBC 原生 → ZdbDriver → z.zdb 内存库
```

在工作台「API 接口」页签可看到 48 个已注册路由并直接发请求测试；任务 CRUD 与汇总接口 `GET/POST /api/tasks`、`GET/DELETE /api/tasks/{id}`、`POST /api/tasks/{id}/complete`、`GET /api/tasks/summary` 已端到端跑通。

![zlib 统一工作台 · API 接口与在线请求](../demos/screenshots/08-zlib-api-routes.png)

### 演示 3 在 Z 里内嵌 Z：新增业务代码保存即生效

在 `dynamic/` 下放一个 `.z` 文件，提供 `public static String handle(String args)`，保存时经真实 `ast.parse` 校验，无需重启即可调用：

```bash
curl "http://127.0.0.1:28080/api/business/hello?name=zlib"
curl -X POST "http://127.0.0.1:28080/api/business/order_calc" \
     -H "Content-Type: application/json" \
     -d '{"qty":2,"price":100,"discount":90}'
```

执行链：`FrameworkService.runSource()` → `Host.call("invoke", json)` → `DemoHost.invoke()` → `ZHost.load()/invoke()` → `ZEngine.invoke()`。内置的 `hello.z`、`order_calc.z` 可直接试。

![zlib 统一工作台 · 业务演示与新增](../demos/screenshots/09-zlib-live-business.png)

### 演示 4 核心：改完类仍被 IoC/MVC 管理，且类与 Bean 同事务回滚

这是最值得重点演示的能力。提交一个包含**互相依赖的多个类**的变更集（无注解工具类 + `@Service` + `@RestController`）：

```bash
curl -X POST "http://127.0.0.1:28080/api/framework/publish/batch" \
  -H "Content-Type: application/json" \
  -d '[
    {"path":"src/z/demo/business/BatchHelper.z","content":"package z.demo.business; public class BatchHelper { public static String tag() { return BatchService.prefix() + \"-v1\"; } }"},
    {"path":"src/z/demo/business/BatchService.z","content":"package z.demo.business; import z.spring.annotation.Service; @Service public class BatchService { public static String prefix() { return \"batch\"; } public String label() { return BatchHelper.tag(); } }"},
    {"path":"src/z/demo/business/BatchController.z","content":"package z.demo.business; import z.spring.annotation.RestController; import z.spring.annotation.GetMapping; import z.tomcat.http.Response; @RestController public class BatchController { @Autowired private BatchService service; @GetMapping(\"/api/batch-probe/hello\") public Response hello() { return Response.json(\"{\\\"value\\\":\\\"\" + service.label() + \"\\\"}\"); } }"}
  ]'
```

观察三件事：

1. `GET /api/batch-probe/hello` 立即返回 `batch-v1`——**新增的 Controller 被 MVC 注册成路由，Service 被 IoC 注册成 Bean，`@Autowired` 自动注入完成**；
2. 再发布修改版 → 同一接口立刻返回 `batch2-v2`；
3. 提交一个含语法 / 语义错误的变更集 → 返回 `{"ok":false,"error":"发布失败，已回滚: ..."}`，旧接口仍返回 `batch2-v2`，旧 Bean、旧路由与旧类定义全部保留，**没有半初始化状态与残留路由**。

单类发布入口为 `POST /api/framework/publish`。**无容器注解的类只要语法语义正确同样可发布进内核并落盘**（`bean` 字段为空，可被其他业务类调用）；若某类从有注解改为无注解，框架会撤销旧 Bean、清空外部注入并移除路由，失败时完整恢复。

### 演示 5 看 AST 类持有树与 Z + SQL 交互终端

「AST 类持有树」页签由 zlang 原生 `ast.tree` 批量解析（185 个 AST 类），按「包 → 类 → 字段 / 方法」展示注解、返回类型、参数与行号；`/repl.html` 保留原 Z + SQL 交互终端，可与运行中的类与对象直接交互。全部 7 张真实截图见 `zlib/docs/csdn-shots/`。

---

## 4 核心机制速览：为什么改完还能被管理、还能回滚

| 层 | 负责方 | 做了什么 |
|---|---|---|
| 语法语义 | zlang 内核 | `zclass.commit(names, sources)` 一次性 `Parser + Sema` 全量校验，支持类间互相依赖 |
| 类定义与分派 | zlang 内核 | `EngineKernel.commitClasses` 原子安装解释器声明与程序；`dynamicClasses` 保证运行期发布类优先于同名预编译 `.zbc`；老对象 OID 不变、按新类动态分派 |
| 注解与反射元数据 | zlang 内核 | `AnnotationStore` 同步类 / 方法 / 字段 / 形参注解；`NativeRegistry` 同步字段、方法名与返回类型——**`@RestController` 能被扫描、`@GetMapping` 能注册的前提** |
| IoC 容器 | zlib 框架 | `publishBatch` 阶段 A 全部注册 BeanDefinition 并实例化 → 阶段 B 统一 `@Autowired` 注入 → 阶段 C 刷新既有 Bean 的注入字段（解决类间互相依赖顺序） |
| MVC 与缓存 | zlib 框架 | `replaceController` 按类名重建 HandlerMethod；失效 AST 缓存 |

失败时逆序整体恢复：`restoreBatch(Bean)` → `restoreController(路由)` → `zclass.commit(旧源码)/dropAll(新增类)` → 恢复磁盘文件；内核侧 `rollbackClassSet` 保证语义校验失败不留下中间态。完整设计与未完成项见 [`zlib/docs/BUSINESS-PUBLISH.md`](https://gitee.com/zhouzuoli/zlib/blob/master/docs/BUSINESS-PUBLISH.md)。

---

## 5 一键复现与延伸阅读

```bash
bash test.sh       # zlib 16/16 Z 源码级测试通过（启动链、日志、zdb、JDBC、AST、变更集发布）
```

| 想看什么 | 地址 |
|---|---|
| zlib 仓库（本文主角） | https://gitee.com/zhouzuoli/zlib |
| CSDN 完整推荐文章（带可跳转目录） | `zlib/docs/CSDN-zlib-推荐文章.md` |
| CSDN 可直接粘贴版（7 张截图已内嵌） | `zlib/docs/CSDN-zlib-可直接粘贴.html` |
| 变更集事务设计与回滚语义 | `zlib/docs/BUSINESS-PUBLISH.md` |
| 框架架构映射与端到端验证 | `zlib/docs/ZLIB-FRAMEWORK-DESIGN.md` |
| 7 张真实运行截图 | `zlib/docs/csdn-shots/`（本仓库精选 3 张见 `demos/screenshots/07~09`） |
| zlang 语言内核 | https://gitee.com/zhouzuoli/zlang |

> **依赖口径**：`zlib` 主干配套 `zlang` 的 `v0.9.x` 主干（ZBC3 v10、216 个内嵌标准类），以 `zlib` 仓库自带的 `lib/z.jar` 为准；内核升级后在 `zlib` 执行 `bash sync-lib.sh ../zlang` 同步。zlib 工程代码 MIT，内嵌 `lib/z.jar` 沿用 zlang Apache-2.0。
