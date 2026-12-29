package z.web;

import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内嵌 Z 运行时 REST 边界：启动 SQL 初始化 + 获取固定对象 + 手动调用 + SQL 实时改类。
 *
 * <p>这里只做 HTTP 参数转换与结果封装，语言、SQL 与存储规则全部由 zlang-core 承担。</p>
 */
@RestController
@RequestMapping("/embed")
@CrossOrigin(origins = "*")
public class ZEmbedController {
    private final ZEmbedService service;

    public ZEmbedController(ZEmbedService service) {
        this.service = service;
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.putAll(service.info());
        return m;
    }

    /** 当前运行时全部类清单（导入 jar 类、SQL 类、标准库类），供类浏览器选择。 */
    @GetMapping("/classes")
    public Map<String, Object> classes() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.putAll(service.classes());
        return m;
    }

    /** 拿到内嵌类当前真实执行的 Z 源码（Catalog 渲染，SQL 改类后立即反映新版本）。 */
    @GetMapping("/source")
    public Map<String, Object> source(@RequestParam(value = "class", required = false) String className) {
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.putAll(service.source(className));
            return m;
        } catch (Exception e) {
            return fail(e);
        }
    }

    /** 依据 AST 获得指定类的完整类持有结构树：字段持有为主，methods=true 展开方法实现。 */
    @GetMapping("/tree")
    public Map<String, Object> tree(@RequestParam(value = "class", required = false) String className,
                                    @RequestParam(value = "depth", defaultValue = "6") int depth,
                                    @RequestParam(value = "methods", defaultValue = "false") boolean methods) {
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.put("depth", depth);
            m.put("methods", methods);
            m.put("tree", service.holdingTree(className, depth, methods));
            return m;
        } catch (Exception e) {
            return fail(e);
        }
    }

    /** 拿到服务内嵌的固定 Z 对象：带 class、oid 与字段，供外部持有并手动调用。 */
    @GetMapping("/object")
    public Map<String, Object> object() {
        return ok("object", service.fixedObject());
    }

    /** 对指定 OID 的固定对象手动调用方法，按最新类定义分派。 */
    @PostMapping("/object/call")
    public Map<String, Object> callObject(@RequestBody Map<String, Object> body) {
        try {
            long oid = body != null && body.get("oid") != null
                    ? Long.parseLong(String.valueOf(body.get("oid"))) : 1L;
            String method = str(body, "method");
            if (method == null || method.isEmpty()) throw new IllegalArgumentException("method 不能为空");
            return ok("result", service.callObject(oid, method, args(body)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    /** 以 SQL 为主：初始化加载、实时改类、DML、事务均可走此接口。 */
    @PostMapping("/sql")
    public Map<String, Object> sql(@RequestBody Map<String, Object> body) {
        try {
            String command = str(body, "sql");
            if (command == null || command.trim().isEmpty()) throw new IllegalArgumentException("sql 不能为空");
            return ok("results", service.sql(command));
        } catch (Exception e) {
            return fail(e);
        }
    }

    /** Java 侧手动调用内嵌 Z 静态方法。 */
    @PostMapping("/call")
    public Map<String, Object> call(@RequestBody Map<String, Object> body) {
        try {
            String cls = str(body, "class");
            String method = str(body, "method");
            if (cls == null || cls.isEmpty() || method == null || method.isEmpty()) {
                throw new IllegalArgumentException("class 与 method 不能为空");
            }
            return ok("result", service.call(cls, method, args(body)));
        } catch (Exception e) {
            return fail(e);
        }
    }

    /** API 方式加载 Z 脚本（辅助入口；初始化与改类以 SQL 为主）。 */
    @PostMapping("/load")
    public Map<String, Object> load(@RequestBody Map<String, Object> body) {
        try {
            String source = str(body, "source");
            if (source == null || source.trim().isEmpty()) throw new IllegalArgumentException("source 不能为空");
            service.load(source);
            return ok("loaded", true);
        } catch (Exception e) {
            return fail(e);
        }
    }

    /** Spring 业务场景：订单小票接口，正常业务请求调用内嵌 jar 的 ShopApp.summary。 */
    @GetMapping("/business/order")
    public Map<String, Object> businessOrder(@RequestParam(value = "level", defaultValue = "2") int level) {
        return business("ShopApp", "summary", level);
    }

    /** Spring 业务场景：发票接口，调用运行中新增的 ShopTax.invoice（新增类后自动可用）。 */
    @GetMapping("/business/invoice")
    public Map<String, Object> businessInvoice(@RequestParam(value = "level", defaultValue = "2") int level) {
        return business("ShopTax", "invoice", level);
    }

    private Map<String, Object> business(String cls, String method, int level) {
        try {
            Object value = service.call(cls, method, new Object[]{level});
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", true);
            m.put("class", cls);
            m.put("method", method);
            m.put("level", level);
            m.put("result", String.valueOf(value));
            return m;
        } catch (Exception e) {
            return fail(e);
        }
    }

    /** TSL-J8：导入 Java 8 jar（base64 上传或服务端受控路径），字节码归一到 Z AST 后可运行、实时改类与回滚。 */
    @PostMapping("/jar")
    public Map<String, Object> importJar(@RequestBody Map<String, Object> body) {
        try {
            String b64 = str(body, "jarBase64");
            String path = str(body, "path");
            if (b64 == null && path == null) {
                throw new IllegalArgumentException("jarBase64 或 path 二选一");
            }
            Map<String, Object> result = b64 != null
                    ? service.loadJarBase64(b64) : service.loadJarPath(path);
            return ok("import", result);
        } catch (Exception e) {
            return fail(e);
        }
    }

    private static Object[] args(Map<String, Object> body) {
        return body != null && body.get("args") instanceof java.util.List
                ? ((java.util.List<?>) body.get("args")).toArray() : new Object[0];
    }

    private static String str(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static Map<String, Object> ok(String key, Object value) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put(key, value);
        return m;
    }

    private static Map<String, Object> fail(Exception e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("error", e.getMessage() == null ? e.toString() : e.getMessage());
        return m;
    }
}
