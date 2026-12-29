package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.Zbc3;
import z.engine.ZEngine;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Z 侧接口动态代理（reflect.proxy）与形参注解（@Param / 形参名）在源码与 ZBC3 两种模式的一致性。 */
class DynamicProxyTest {

    private static final String SOURCE =
            "@interface Param { String value(); }\n" +
            "public interface Mapper {\n" +
            "  String find(@Param(\"id\") int userId);\n" +
            "  String label(String tag);\n" +
            "}\n" +
            "public class Handler {\n" +
            "  public Object invoke(Object proxy, String method, Object[] args) {\n" +
            "    if (method.equals(\"find\")) return \"id=\" + args[0];\n" +
            "    if (method.equals(\"label\")) return \"tag=\" + args[0];\n" +
            "    return \"unknown\";\n" +
            "  }\n" +
            "}\n" +
            "public static void main() {\n" +
            "  Mapper m = (Mapper) reflect.proxy(\"Mapper\", new Handler());\n" +
            "  print(m.find(7));\n" +
            "  print(m.label(\"zdb\"));\n" +
            "  print(m instanceof Mapper);\n" +
            "  print(annotation.paramValue(\"Mapper\", \"find\", 0, \"Param\", \"value\"));\n" +
            "  print(annotation.paramValue(\"Mapper\", \"label\", 0, \"Param\", \"value\"));\n" +
            "}\n";

    private static final List<String> EXPECTED =
            Arrays.asList("id=7", "tag=zdb", "true", "id", "tag");

    @Test
    void sourceModeDispatchesProxyAndReadsParamAnnotations() throws Exception {
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withStandardLibrary(out::add);
        engine.loadSource(SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, out);
    }

    @Test
    void zbc3PreservesParamAnnotations() throws Exception {
        Bytecode.ProgramCode code = Compiler.compile(z.lang.Parser.parse(SOURCE));
        Bytecode.ClassCode mapper = code.classes.get("Mapper");
        assertEquals("id", mapper.methods.get("find(int)").parameterAnnotations.get("0").get("Param").get("value"));
        Bytecode.ClassCode restored = Zbc3.readClass(Zbc3.writeClass(mapper));
        assertEquals("id", restored.methods.get("find(int)").parameterAnnotations.get("0").get("Param").get("value"));
        assertEquals("tag", restored.methods.get("label(String)").params.get(0));
        assertTrue(restored.isInterface);
    }
}
