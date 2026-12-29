package z.test;

import org.junit.jupiter.api.Test;
import z.db.data.store.Json;
import z.lang.AstJson;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ast.parse 原生：结构化输出包、类、字段、方法、注解与形参。 */
class AstJsonTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return (List<Object>) value;
    }

    @SuppressWarnings("unchecked")
    @Test
    void parsesClassesFieldsMethodsAndAnnotations() {
        String source = "package z.demo;\n"
                + "public @interface Mark { String value(); }\n"
                + "public interface IMapper { String find(@Mark(\"id\") int userId); }\n"
                + "public class Entity extends Base implements IMapper {\n"
                + "  public int id;\n"
                + "  public String name;\n"
                + "  @Mark(\"query\")\n"
                + "  public String find(int userId) { return name; }\n"
                + "}\n";
        Map<String, Object> root = map(Json.parse(AstJson.parse(source)));
        assertEquals(true, root.get("ok"));
        assertEquals("z.demo", root.get("package"));
        List<Object> classes = list(root.get("classes"));
        assertEquals(3, classes.size());

        Map<String, Object> entity = map(classes.get(2));
        assertEquals("Entity", entity.get("name"));
        assertEquals("class", entity.get("kind"));
        assertEquals("Base", entity.get("extends"));
        assertEquals(List.of("IMapper"), entity.get("implements"));
        assertEquals(2, list(entity.get("fields")).size());

        Map<String, Object> method = map(list(entity.get("methods")).get(0));
        assertEquals("String", method.get("returnType"));
        Map<String, Object> methodAnn = map(list(method.get("annotations")).get(0));
        assertEquals("Mark", methodAnn.get("name"));
        assertEquals("query", map(methodAnn.get("values")).get("value"));

        Map<String, Object> param = map(list(method.get("params")).get(0));
        assertEquals("userId", param.get("name"));
        assertEquals("int", param.get("type"));

        Map<String, Object> iface = map(classes.get(1));
        Map<String, Object> ifaceParam = map(list(map(list(iface.get("methods")).get(0))
                .get("params")).get(0));
        assertEquals("id", map(map(list(ifaceParam.get("annotations")).get(0))
                .get("values")).get("value"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void returnsErrorOnInvalidSource() {
        Map<String, Object> root = map(Json.parse(AstJson.parse("public class {")));
        assertEquals(false, root.get("ok"));
        assertTrue(String.valueOf(root.get("error")).length() > 0);
    }
}
