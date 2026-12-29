package z.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Spring 内嵌 Z 运行时：启动 SQL 初始化、接口拿固定对象、手动调用、SQL 实时改类。 */
@SpringBootTest
@AutoConfigureMockMvc
class ZEmbedControllerTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private ZEmbedService service;

    @Test
    void fixedObjectIsHeldAndReclassedLiveBySql() throws Exception {
        JsonNode info = json.readTree(mvc.perform(get("/embed/info"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(info.get("ok").asBoolean());
        assertTrue(info.get("classes").asInt() >= 1, "启动 SQL 应已初始化内嵌类");

        JsonNode obj = json.readTree(mvc.perform(get("/embed/object"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(obj.get("ok").asBoolean());
        assertEquals(1, obj.get("object").get("oid").asInt());
        assertEquals("Greeter", obj.get("object").get("class").asText());
        assertEquals(1, obj.get("object").get("fields").get("version").asInt());

        JsonNode source = json.readTree(mvc.perform(get("/embed/source"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(source.get("ok").asBoolean());
        assertEquals("Greeter", source.get("class").asText());
        assertEquals(2, source.get("version").asInt());
        assertTrue(source.get("source").asText().contains("public String hello(String name)"), "默认 Z 源码应来自启动 SQL");

        assertEquals("v1: hello Z", callObject(1, "hello", "Z"));
        // Java 侧也可直接手动调用同一固定对象
        assertEquals("v1: hello Java", service.callObject(1L, "hello", new Object[]{"Java"}));

        String v2 = "CREATE OR REPLACE CLASS Greeter (version int DEFAULT 2);"
                + "ALTER CLASS Greeter ADD METHOD hello AS $$"
                + "public String hello(String name) { return \"v2: 你好 \" + name; }$$;"
                + "ALTER CLASS Greeter ADD METHOD times AS $$"
                + "public int times(int k) { return k * 2; }$$;";
        JsonNode changed = send("/embed/sql", "{\"sql\":" + quote(v2) + "}");
        assertTrue(changed.get("ok").asBoolean());
        assertTrue(changed.get("results").get(0).get("ok").asBoolean());

        // 同一固定对象：OID 与已有字段值保留，方法按新类定义立即生效
        JsonNode obj2 = json.readTree(mvc.perform(get("/embed/object"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(1, obj2.get("object").get("oid").asInt());
        assertEquals(1, obj2.get("object").get("fields").get("version").asInt());
        JsonNode source2 = json.readTree(mvc.perform(get("/embed/source"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(source2.get("source").asText().contains("v2: 你好 "), "源码应反映改类后的 Z 逻辑");
        assertEquals("v2: 你好 Z", callObject(1, "hello", "Z"));
        assertEquals(42, send("/embed/object/call",
                "{\"oid\":1,\"method\":\"times\",\"args\":[21]}").get("result").asInt());

        String v3 = "CREATE OR REPLACE CLASS Greeter (version int DEFAULT 3);"
                + "ALTER CLASS Greeter ADD METHOD hello AS $$"
                + "public String hello(String name) { return \"v3\"; }$$;";
        JsonNode tx = send("/embed/sql", "{\"sql\":" + quote("BEGIN; " + v3 + " ROLLBACK;") + "}");
        assertTrue(tx.get("ok").asBoolean());
        for (JsonNode r : tx.get("results")) assertTrue(r.get("ok").asBoolean());
        assertEquals("v2: 你好 Z", callObject(1, "hello", "Z"), "事务回滚后固定对象行为恢复到事务前");

        // API 方式加载脚本作为辅助入口
        String byApi = "public class ByApi { public static int add(int a, int b) { return a + b; } }";
        assertTrue(send("/embed/load", "{\"source\":" + quote(byApi) + "}").get("ok").asBoolean());
        assertEquals(5, send("/embed/call",
                "{\"class\":\"ByApi\",\"method\":\"add\",\"args\":[2,3]}").get("result").asInt());
    }

    @Test
    void holdingTreeFromAstWithFieldAndMethodEdges() throws Exception {
        JsonNode base = json.readTree(mvc.perform(get("/embed/tree?class=OrderService&depth=6"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(base.get("ok").asBoolean());
        assertEquals("OrderService", base.get("tree").get("class").asText());
        assertTrue(hasEdge(base.get("tree").get("children"), "field", "OrderRepository"), "字段持有为主边");
        assertTrue(hasEdge(base.get("tree").get("children"), "field", "PricingEngine"), "字段持有为主边");

        JsonNode expanded = json.readTree(mvc.perform(get("/embed/tree?class=OrderService&depth=6&methods=true"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(expanded.get("ok").asBoolean());
        assertTrue(expanded.get("tree").has("methods"), "展开方法实现时应返回方法摘要");
        assertTrue(hasEdge(expanded.get("tree").get("children"), "new", "OrderItem"), "方法体 new 应成为附加边");
        assertTrue(hasEdge(expanded.get("tree").get("children"), "call", "OrderRepository"), "字段调用应成为附加边");

        JsonNode missing = json.readTree(mvc.perform(get("/embed/tree?class=NoSuchClass"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertFalse(missing.get("ok").asBoolean());
    }

    @Test
    void importsJava8JarByBase64AndRunsByZInstructions() throws Exception {
        java.nio.file.Path jar = java.nio.file.Paths.get("../examples/j8/j8-demo.jar");
        if (!java.nio.file.Files.isRegularFile(jar)) jar = java.nio.file.Paths.get("examples/j8/j8-demo.jar");
        String b64 = java.util.Base64.getEncoder().encodeToString(java.nio.file.Files.readAllBytes(jar));
        JsonNode res = send("/embed/jar", "{\"jarBase64\":" + quote(b64) + "}");
        assertTrue(res.get("ok").asBoolean(), "导入失败: " + res);
        JsonNode imp = res.get("import");
        assertEquals("J8Demo", imp.get("mainClass").asText());
        assertTrue(imp.get("classes").toString().contains("J8Demo"));
        assertTrue(imp.get("coverage").get("transactionSafe").asBoolean());

        assertEquals("J8:15", send("/embed/call",
                "{\"class\":\"J8Demo\",\"method\":\"describe\",\"args\":[6]}").get("result").asText());

        // 导入类同样纳入 TSL：SQL 事务内实时改类与回滚
        String changed = "BEGIN; CREATE OR REPLACE CLASS J8Demo FROM SOURCE $$"
                + "public class J8Demo { private int base; public J8Demo(int base) { this.base = base; }"
                + " public int sumTo(int n) { return 999 + this.base; }"
                + " public static String describe(int n) { J8Demo d = new J8Demo(3); return \"NEW:\" + d.sumTo(n); } }$$;";
        JsonNode alter = send("/embed/sql", "{\"sql\":" + quote(changed) + "}");
        assertTrue(alter.get("ok").asBoolean(), alter.toString());
        assertEquals("NEW:1002", send("/embed/call",
                "{\"class\":\"J8Demo\",\"method\":\"describe\",\"args\":[6]}").get("result").asText());
        assertTrue(send("/embed/sql", "{\"sql\":\"ROLLBACK;\"}").get("ok").asBoolean());
        assertEquals("J8:15", send("/embed/call",
                "{\"class\":\"J8Demo\",\"method\":\"describe\",\"args\":[6]}").get("result").asText());
    }

    @Test
    void importsMultiClassJarAndSupportsNewAndModifiedClasses() throws Exception {
        assertEquals(200, mvc.perform(get("/j8-shop.jar")).andReturn().getResponse().getStatus());
        java.nio.file.Path jar = java.nio.file.Paths.get("../examples/j8/j8-shop.jar");
        if (!java.nio.file.Files.isRegularFile(jar)) jar = java.nio.file.Paths.get("examples/j8/j8-shop.jar");
        String b64 = java.util.Base64.getEncoder().encodeToString(java.nio.file.Files.readAllBytes(jar));
        JsonNode res = send("/embed/jar", "{\"jarBase64\":" + quote(b64) + "}");
        assertTrue(res.get("ok").asBoolean(), "多类导入失败: " + res);
        JsonNode imp = res.get("import");
        assertEquals("ShopApp", imp.get("mainClass").asText());
        assertEquals(5, imp.get("classes").size());
        assertTrue(imp.get("coverage").get("transactionSafe").asBoolean());
        assertEquals(0, imp.get("coverage").get("diagnostics").size());
        assertEquals(0, imp.get("coverage").get("unsupported").size());

        JsonNode src = json.readTree(mvc.perform(get("/embed/source?class=ShopService"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(src.get("ok").asBoolean(), "导入类应可渲染 Z 源码");
        assertTrue(src.get("source").asText().contains("ShopOrder"));
        assertEquals("SHOP[2] CNY SUB:250 DIS:25 TOTAL:225", send("/embed/call",
                "{\"class\":\"ShopApp\",\"method\":\"summary\",\"args\":[2]}").get("result").asText());
        assertEquals(171, send("/embed/call",
                "{\"class\":\"ShopService\",\"method\":\"total\",\"args\":[2]}").get("result").asInt());

        String add = "CREATE OR REPLACE CLASS ShopTax FROM SOURCE $$"
                + "public class ShopTax {"
                + " public static int rate(int total) { return total * 6 / 100; }"
                + " public static String invoice(int level) {"
                + "  return \"TAX:\" + rate(ShopService.total(level)) + \" | \" + ShopService.receipt(level); }}$$;";
        assertTrue(send("/embed/sql", "{\"sql\":" + quote(add) + "}").get("results").get(0).get("ok").asBoolean());
        assertEquals("TAX:10 | CNY SUB:250 DIS:25 TOTAL:225", send("/embed/call",
                "{\"class\":\"ShopTax\",\"method\":\"invoice\",\"args\":[2]}").get("result").asText());

        String modify = "BEGIN; CREATE OR REPLACE CLASS ShopRule FROM SOURCE $$"
                + "public class ShopRule {"
                + " public static String currency() { return \"USD\"; }"
                + " public static int discount(int subtotal, int level) { return subtotal / 2; }}$$;";
        JsonNode changed = send("/embed/sql", "{\"sql\":" + quote(modify) + "}");
        assertTrue(changed.get("ok").asBoolean(), changed.toString());
        for (JsonNode r : changed.get("results")) assertTrue(r.get("ok").asBoolean(), r.toString());
        assertEquals("SHOP[2] USD SUB:250 DIS:125 TOTAL:125", send("/embed/call",
                "{\"class\":\"ShopApp\",\"method\":\"summary\",\"args\":[2]}").get("result").asText());
        assertEquals("TAX:5 | USD SUB:250 DIS:125 TOTAL:125", send("/embed/call",
                "{\"class\":\"ShopTax\",\"method\":\"invoice\",\"args\":[2]}").get("result").asText());

        assertTrue(send("/embed/sql", "{\"sql\":\"ROLLBACK;\"}").get("ok").asBoolean());
        assertEquals("SHOP[2] CNY SUB:250 DIS:25 TOTAL:225", send("/embed/call",
                "{\"class\":\"ShopApp\",\"method\":\"summary\",\"args\":[2]}").get("result").asText());
        assertEquals("TAX:10 | CNY SUB:250 DIS:25 TOTAL:225", send("/embed/call",
                "{\"class\":\"ShopTax\",\"method\":\"invoice\",\"args\":[2]}").get("result").asText());
    }

    @Test
    void listsAllClassesWithOriginAndStaticMethods() throws Exception {
        java.nio.file.Path jar = java.nio.file.Paths.get("../examples/j8/j8-shop.jar");
        if (!java.nio.file.Files.isRegularFile(jar)) jar = java.nio.file.Paths.get("examples/j8/j8-shop.jar");
        String b64 = java.util.Base64.getEncoder().encodeToString(java.nio.file.Files.readAllBytes(jar));
        assertTrue(send("/embed/jar", "{\"jarBase64\":" + quote(b64) + "}").get("ok").asBoolean());

        JsonNode all = json.readTree(mvc.perform(get("/embed/classes"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(all.get("ok").asBoolean());
        assertEquals(all.get("classes").size(), all.get("total").asInt());
        assertTrue(all.get("jar").asInt() >= 5);
        JsonNode shopApp = findClass(all.get("classes"), "ShopApp");
        assertNotNull(shopApp, "导入 jar 类应出现在全部类清单");
        assertEquals("jar", shopApp.get("origin").asText());
        assertTrue(shopApp.get("staticMethods").toString().contains("summary("));
        assertNotNull(findClass(all.get("classes"), "Greeter"), "SQL 内嵌类应出现在全部类清单");
        assertNotNull(findClass(all.get("classes"), "Time"), "标准库类应出现在全部类清单");
        assertEquals("stdlib", findClass(all.get("classes"), "Time").get("origin").asText());
    }

    @Test
    void rejectsIncompatibleJarWithClearErrorAndKeepsLoadedClasses() throws Exception {
        java.nio.file.Path shop = java.nio.file.Paths.get("../examples/j8/j8-shop.jar");
        if (!java.nio.file.Files.isRegularFile(shop)) shop = java.nio.file.Paths.get("examples/j8/j8-shop.jar");
        String shopB64 = java.util.Base64.getEncoder().encodeToString(java.nio.file.Files.readAllBytes(shop));
        assertTrue(send("/embed/jar", "{\"jarBase64\":" + quote(shopB64) + "}").get("ok").asBoolean());

        java.nio.file.Path bad = shop.getParent().resolve("j8-incompatible.jar");
        String badB64 = java.util.Base64.getEncoder().encodeToString(java.nio.file.Files.readAllBytes(bad));
        JsonNode err = send("/embed/jar", "{\"jarBase64\":" + quote(badB64) + "}");
        assertFalse(err.get("ok").asBoolean(), "不兼容 jar 应返回 ok=false");
        String msg = err.get("error").asText();
        assertTrue(msg.contains("导入失败"), msg);
        assertTrue(msg.contains("major=55"), msg);
        assertTrue(msg.contains("opcode=186"), msg);

        JsonNode all = json.readTree(mvc.perform(get("/embed/classes"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertNotNull(findClass(all.get("classes"), "ShopApp"), "导入失败不应清除已加载类");
        assertEquals("SHOP[2] CNY SUB:250 DIS:25 TOTAL:225",
                send("/embed/call", "{\"class\":\"ShopApp\",\"method\":\"summary\",\"args\":[2]}")
                        .get("result").asText());
    }

    @Test
    void businessApiReflectsEmbeddedClassModificationAndRollback() throws Exception {
        java.nio.file.Path shop = java.nio.file.Paths.get("../examples/j8/j8-shop.jar");
        if (!java.nio.file.Files.isRegularFile(shop)) shop = java.nio.file.Paths.get("examples/j8/j8-shop.jar");
        String b64 = java.util.Base64.getEncoder().encodeToString(java.nio.file.Files.readAllBytes(shop));
        assertTrue(send("/embed/jar", "{\"jarBase64\":" + quote(b64) + "}").get("ok").asBoolean());

        assertEquals("SHOP[2] CNY SUB:250 DIS:25 TOTAL:225",
                getJson("/embed/business/order?level=2").get("result").asText());

        String modify = "BEGIN;\nCREATE OR REPLACE CLASS ShopRule FROM SOURCE $$\n"
                + "public class ShopRule {\n"
                + "  public static String currency() { return \"USD\"; }\n"
                + "  public static int discount(int subtotal, int level) { return subtotal / 2; }\n"
                + "}$$;";
        JsonNode changed = send("/embed/sql", "{\"sql\":" + quote(modify) + "}");
        assertTrue(changed.get("ok").asBoolean());
        assertEquals("SHOP[2] USD SUB:250 DIS:125 TOTAL:125",
                getJson("/embed/business/order?level=2").get("result").asText());

        assertTrue(send("/embed/sql", "{\"sql\":\"ROLLBACK;\"}").get("ok").asBoolean());
        assertEquals("SHOP[2] CNY SUB:250 DIS:25 TOTAL:225",
                getJson("/embed/business/order?level=2").get("result").asText());

        String add = "CREATE OR REPLACE CLASS ShopTax FROM SOURCE $$\n"
                + "public class ShopTax {\n"
                + "  public static int rate(int total) { return total * 6 / 100; }\n"
                + "  public static String invoice(int level) {\n"
                + "    return \"TAX:\" + rate(ShopService.total(level)) + \" | \" + ShopService.receipt(level);\n"
                + "  }\n"
                + "}$$;";
        assertTrue(send("/embed/sql", "{\"sql\":" + quote(add) + "}").get("ok").asBoolean());
        assertEquals("TAX:10 | CNY SUB:250 DIS:25 TOTAL:225",
                getJson("/embed/business/invoice?level=2").get("result").asText());
    }

    private JsonNode getJson(String path) throws Exception {
        return json.readTree(mvc.perform(get(path))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static JsonNode findClass(JsonNode classes, String name) {
        for (JsonNode c : classes) if (name.equals(c.path("name").asText())) return c;
        return null;
    }

    private static boolean hasEdge(JsonNode children, String via, String type) {
        if (children == null) return false;
        for (JsonNode e : children) {
            if (via.equals(e.path("via").asText()) && type.equals(e.path("type").asText())) return true;
            if (hasEdge(e.get("node") == null ? null : e.get("node").get("children"), via, type)) return true;
        }
        return false;
    }

    @Test
    void persistentModeRestoresFixedObject(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        ZEmbedService first = new ZEmbedService("persistent", dir.toString(),
                "classpath:embed-init.sql", "Greeter");
        first.init();
        assertEquals("v1: hello A", first.callObject(1L, "hello", new Object[]{"A"}));
        first.close();

        ZEmbedService reopened = new ZEmbedService("persistent", dir.toString(),
                "classpath:embed-init.sql", "Greeter");
        reopened.init();
        assertEquals(1, ((Number) reopened.fixedObject().get("oid")).intValue());
        assertEquals("v1: hello B", reopened.callObject(1L, "hello", new Object[]{"B"}));
        reopened.close();
    }

    private String callObject(long oid, String method, Object... args) throws Exception {
        StringBuilder body = new StringBuilder("{\"oid\":").append(oid)
                .append(",\"method\":").append(quote(method)).append(",\"args\":[");
        for (int i = 0; i < args.length; i++) {
            if (i > 0) body.append(',');
            body.append(quote(String.valueOf(args[i])));
        }
        body.append("]}");
        JsonNode res = send("/embed/object/call", body.toString());
        assertTrue(res.get("ok").asBoolean(), "调用失败: " + res);
        return res.get("result").asText();
    }

    private JsonNode send(String path, String body) throws Exception {
        String text = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .characterEncoding("UTF-8").content(body))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        return json.readTree(text);
    }

    private static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "") + "\"";
    }
}
