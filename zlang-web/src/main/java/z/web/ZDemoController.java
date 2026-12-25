package z.web;

import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Z 语言演示 REST API。所有执行都走后端 ZHost，前端只负责编辑与展示。 */
@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class ZDemoController {
    private final ZDemoService service;

    public ZDemoController(ZDemoService service) {
        this.service = service;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("engine", "zlang-core");
        m.put("mode", "zdb-unified");
        return m;
    }

    /** 新建隔离会话，返回 sessionId。 */
    @PostMapping("/session")
    public Map<String, Object> newSession() {
        return ok("sessionId", service.newSession());
    }

    /** 运行一段 Z 源码（load + runMain）。 */
    @PostMapping("/source/run")
    public Map<String, Object> runSource(@RequestBody Map<String, Object> body) {
        return call(() -> ok("result", service.runSource(str(body, "sessionId"), str(body, "source"))));
    }

    /** 加载白名单示例目录并运行 main。 */
    @PostMapping("/source/directory")
    public Map<String, Object> runDirectory(@RequestBody Map<String, Object> body) {
        return call(() -> ok("result", service.runDirectory(
                str(body, "sessionId"), str(body, "dir"))));
    }

    /** 可加载的示例目录清单。 */
    @GetMapping("/directories")
    public Map<String, Object> directories() {
        return call(() -> ok("directories", service.directories()));
    }

    /** 已编译类库清单（含 manifest 版本与导出类）。 */
    @GetMapping("/library")
    public Map<String, Object> library() {
        return call(() -> ok("libraries", service.libraryInfo().get("libraries")));
    }

    /** 为会话挂载白名单 .zbc 类库。 */
    @PostMapping("/library/load")
    public Map<String, Object> loadLibrary(@RequestBody Map<String, Object> body) {
        return call(() -> ok("result", service.loadLibrary(
                str(body, "sessionId"), str(body, "id"))));
    }

    /** 「代码」页签：白名单源码目录 + 文件清单（含文件内容）。 */
    @GetMapping("/source/tree")
    public Map<String, Object> sourceTree() {
        return call(() -> ok("directories", service.sourceBrowser()));
    }

    /** 「代码」页签：选中目录或单文件，走底层加载 + CREATE CLASS 逻辑创建类。 */
    @PostMapping("/source/create-class")
    public Map<String, Object> createClass(@RequestBody Map<String, Object> body) {
        String sessionId = str(body, "sessionId");
        String dir = str(body, "dir");
        String file = str(body, "file");
        String scope = str(body, "scope");
        return call(() -> ok("result", "workspace".equals(scope)
                ? service.createClassesFromWorkspace(sessionId, dir, file)
                : service.createClassesFromSource(sessionId, dir, file)));
    }

    /** 「代码」页签的工作目录树：项目根下的目录与 .z 文件（含内容）。 */
    @GetMapping("/workspace/tree")
    public Map<String, Object> workspaceTree() {
        return call(() -> ok("workspace", service.workspaceTree()));
    }

    /** 「代码」页签：读取工作目录单个 .z 文件内容。 */
    @PostMapping("/workspace/file")
    public Map<String, Object> workspaceFile(@RequestBody Map<String, Object> body) {
        return call(() -> ok("file", service.workspaceFile(str(body, "path"))));
    }

    /** 顶层运行控制：工作目录全部 .z 源码及其真实 main 入口。 */
    @GetMapping("/workspace/run-targets")
    public Map<String, Object> workspaceRunTargets() {
        return call(() -> ok("targets", service.workspaceRunTargets()));
    }

    /** 运行项目 / 主类：加载真实 .z 源码并运行一次 main（没有 main 则仅加载类）。 */
    @PostMapping("/workspace/run")
    public Map<String, Object> runWorkspace(@RequestBody Map<String, Object> body) {
        return call(() -> ok("result", service.runWorkspaceFile(
                str(body, "sessionId"), str(body, "path"))));
    }

    /** 运行编辑器当前源码：以编辑器内容作为入口，叠加同目录源码依赖。 */
    @PostMapping("/workspace/run-source")
    public Map<String, Object> runEditorSource(@RequestBody Map<String, Object> body) {
        return call(() -> ok("result", service.runEditorSource(
                str(body, "sessionId"), str(body, "path"), str(body, "source"))));
    }

    /** 停止常驻服务进程（一次性运行不会停留在此接口）。 */
    @PostMapping("/workspace/stop")
    public Map<String, Object> stopProcess(@RequestBody Map<String, Object> body) {
        return call(() -> ok("process", service.stopProcess(str(body, "id"))));
    }

    /** 启动纯交互式进程（无主类程序，全局变量跨命令保留，停止即退出）。 */
    @PostMapping("/workspace/interactive")
    public Map<String, Object> startInteractive(@RequestBody Map<String, Object> body) {
        return call(() -> ok("process", service.startInteractiveSession(str(body, "sessionId"))));
    }

    /** 向存活的常驻服务进程发送交互式 Z/SQL 命令。 */
    @PostMapping("/workspace/send")
    public Map<String, Object> sendCommand(@RequestBody Map<String, Object> body) {
        return call(() -> ok("sent", service.sendCommand(str(body, "id"), str(body, "command"))));
    }

    /** 加载源码并调用顶层函数。 */
    @PostMapping("/invoke")
    public Map<String, Object> invoke(@RequestBody Map<String, Object> body) {
        return call(() -> ok("result", service.invoke(str(body, "sessionId"), str(body, "source"),
                str(body, "function"), list(body.get("args")))));
    }

    /** 执行 SQL 数据面板（CREATE CLASS / INSERT / CALL / RUN / 事务）。 */
    @PostMapping("/sql")
    public Map<String, Object> sql(@RequestBody Map<String, Object> body) {
        return call(() -> ok("results", service.sql(str(body, "sessionId"), str(body, "sql"))));
    }

    /** 统一交互 shell：同一终端混输 Z 语句与 SQL 命令。 */
    @PostMapping("/shell")
    public Map<String, Object> shell(@RequestBody Map<String, Object> body) {
        return call(() -> ok("shell", service.shell(str(body, "sessionId"), str(body, "input"))));
    }

    /** 智能补全：标准类库 + 运行态上下文类/字段/方法/对象 + 关键字。 */
    @PostMapping("/completions")
    public Map<String, Object> completions(@RequestBody Map<String, Object> body) {
        return call(() -> ok("items", service.completions(
                str(body, "sessionId"), str(body, "prefix"), str(body, "line"))));
    }

    /** 内置示例列表。 */
    @GetMapping("/examples")
    public Map<String, Object> examples() {
        return call(() -> ok("examples", service.examples()));
    }

    /** 一键运行完整示例。 */
    @PostMapping("/demo")
    public Map<String, Object> runDemo(@RequestBody Map<String, Object> body) {
        return call(() -> ok("result", service.runDemo(str(body, "sessionId"), str(body, "id"))));
    }

    /** 运行态快照。 */
    @GetMapping("/status")
    public Map<String, Object> status(@RequestParam(required = false) String sessionId) {
        return call(() -> ok("status", service.status(sessionId)));
    }

    /** 关系图快照：完整类 + 全部堆对象 + 引用边（不截断）。 */
    @GetMapping("/graph")
    public Map<String, Object> graph(@RequestParam(required = false) String sessionId) {
        return call(() -> ok("graph", service.graph(sessionId)));
    }

    // ---------- 工具 ----------

    private interface Action { Map<String, Object> run() throws Exception; }

    private Map<String, Object> call(Action action) {
        try {
            return action.run();
        } catch (Throwable t) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", false);
            m.put("error", t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            return m;
        }
    }

    private static Map<String, Object> ok(String key, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put(key, value);
        return m;
    }

    private static String str(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        return v == null ? null : String.valueOf(v);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object v) {
        return v instanceof List ? (List<Object>) v : new ArrayList<>();
    }
}
