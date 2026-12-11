package z.web;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SQL 命令手册里的「完整示例」必须能在真实引擎上逐条跑通。 */
class SqlDocExamplesTest {

    private static final Pattern EXAMPLE = Pattern.compile(
            "example:\\s*((?:'(?:[^'\\\\]|\\\\.)*'\\s*\\+?\\s*)+),\\s*desc:");
    private static final Pattern LITERAL = Pattern.compile("'((?:[^'\\\\]|\\\\.)*)'");

    @Test
    void everyDocumentedExampleExecutesOnFreshSession() throws Exception {
        List<String> examples = examplesFromDoc();
        assertEquals(24, examples.size(), "应覆盖手册中的全部 24 条命令示例");

        for (String example : examples) {
            ZDemoService service = new ZDemoService();
            String session = service.newSession();
            try {
                List<Map<String, Object>> results = service.sql(session, example);
                assertFalse(results.isEmpty(), "示例没有产生结果: " + example);
                for (Map<String, Object> result : results) {
                    assertTrue(Boolean.TRUE.equals(result.get("ok")),
                            "示例执行失败: " + example + "\n结果: " + result);
                }
            } finally {
                service.destroy();
            }
        }
    }

    /** 从前端模块源码中提取 example: '...' + '...' 拼接出的完整 SQL 文本。 */
    private static List<String> examplesFromDoc() throws Exception {
        Path root = projectRoot();
        Path js = root.resolve("zlang-web/src/main/resources/static/js/sql-doc-tab.js");
        String source = new String(Files.readAllBytes(js), StandardCharsets.UTF_8);
        List<String> examples = new ArrayList<>();
        Matcher blocks = EXAMPLE.matcher(source);
        while (blocks.find()) {
            Matcher literals = LITERAL.matcher(blocks.group(1));
            StringBuilder example = new StringBuilder();
            while (literals.find()) example.append(unescape(literals.group(1)));
            examples.add(example.toString());
        }
        return examples;
    }

    private static String unescape(String literal) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            if (c != '\\' || i + 1 >= literal.length()) { out.append(c); continue; }
            char next = literal.charAt(++i);
            if (next == 'n') out.append('\n');
            else if (next == 't') out.append('\t');
            else if (next == 'r') out.append('\r');
            else out.append(next);
        }
        return out.toString();
    }

    private static Path projectRoot() {
        Path start = Paths.get(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        for (Path p = start; p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("pom.xml")) && Files.isDirectory(p.resolve("examples"))) return p;
        }
        return start;
    }
}
