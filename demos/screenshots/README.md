# Web 演示台交互截图

启动 Web 演示台（见 `docs/WEB-DEMO.md`）后，在 Chrome 中实际交互截取：

| 截图 | 对应交互 |
|---|---|
| `01-repl-command-window.png` | 「Z + SQL 交互终端 / 命令交互」cmd 一体窗口：输入、回车、结果混排，查询表格由 `sw-table` 渲染，右侧「全局环境」显示 REPL 变量与运行态类 |
| `02-runtime-code-tree.png` | 「运行态 / 代码」默认页：左侧 `sw-tree` 工作目录源码树、右侧无边框 zedit 代码编辑区（默认载入 `main.z`） |
| `03-code-completions.png` | 代码编辑区输入 `std.time.` 后弹出标准类库智能补全浮层（不遮挡输入行），Tab / Enter 采纳 |
| `04-embed-live-reclass.png` | 「内嵌」页签：默认 Z 脚本与固定对象 `@1`、SQL 实时改类后新 Z 源码，同一对象无需重启调用修改后方法得 `v2: 你好 Z`、新增 `times(21)=42`，右侧为真实 `/embed/*` 请求与响应 |
| `05-jar-import-live-reclass.png` | 「导入 Jar」页签：`POST /embed/jar` 导入 `j8-shop.jar`（5 类，`mainClass: ShopApp`、事务安全：是），中栏显示全部类 / `ShopOrder` 持有树与 `ShopRule` 源码，右下业务 API 请求对比 `改类前 SHOP[2] CNY SUB:250 DIS:25 TOTAL:225` → 事务内修改 `ShopRule` 后 `SHOP[2] USD SUB:250 DIS:125 TOTAL:125` |
| `06-jar-incompatible-error.png` | 「导入 Jar」页签：导入 `j8-incompatible.jar` 被原子拒绝，列出 major=55、`invokedynamic` opcode=186 与 `IntUnaryOperator.applyAsInt` 三项错误；随后 `GET /embed/business/order?level=2` 仍正常返回 `SHOP[2] CNY SUB:250 DIS:25 TOTAL:225` |
