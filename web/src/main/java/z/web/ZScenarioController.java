package z.web;

import org.springframework.web.bind.annotation.*;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 三场景演示总览的真实数据来源。
 *
 * <p>① 内嵌脚本 / ② 内嵌 Spring 直接复用 /embed/* 真实接口；
 * ③ Z 语言服务自己通过真实 HTTP 探测 zweb（z main 入口）的运行态，不伪造数据。</p>
 */
@RestController
@RequestMapping("/api/scenarios")
@CrossOrigin(origins = "*")
public class ZScenarioController {

    private static final String ZWEB_BASE = "http://127.0.0.1:28080";

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("version", "0.9.3-beta");
        m.put("zwebBase", ZWEB_BASE);
        m.put("scenarios", new String[] { "内嵌脚本", "内嵌 Spring", "Z 语言服务自己" });
        return m;
    }

    @GetMapping("/zweb/probe")
    public Map<String, Object> probeZweb() {
        Map<String, Object> m = new LinkedHashMap<>();
        String overview = get(ZWEB_BASE + "/api/framework/overview");
        String omni = get(ZWEB_BASE + "/api/omnicode/info");
        m.put("ok", overview != null);
        m.put("base", ZWEB_BASE);
        m.put("overview", overview == null ? "zweb 未启动（在 zweb 目录执行 bash run.sh）" : overview);
        m.put("omnicode", omni == null ? "" : omni);
        return m;
    }

    private static String get(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(3000);
            conn.setRequestMethod("GET");
            if (conn.getResponseCode() != 200) return null;
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
