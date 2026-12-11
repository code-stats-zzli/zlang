package z.host;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 源码类块抽取：Web「代码」页创建类与命令行调试入口共用。 */
class SourceClassesTest {
    @Test
    void extractsWholeClassBlocksAndSkipsBracesInLiterals() {
        String source = "public class A {\n"
                + "  private String text = \"{not a block}\";\n"
                + "  private char c = '}';\n"
                + "  public int f() { return 1; }\n"
                + "}\n"
                + "public class B { private int n; }\n"
                + "public static void main() { print(1); }\n";
        Map<String, String> classes = SourceClasses.extract(source);
        assertEquals(2, classes.size(), String.valueOf(classes.keySet()));
        assertTrue(classes.get("A").contains("return 1"));
        assertTrue(classes.get("A").endsWith("}"));
        assertTrue(classes.get("B").contains("private int n"));
    }

    @Test
    void emptySourceYieldsEmptyMap() {
        assertTrue(SourceClasses.extract(null).isEmpty());
        assertTrue(SourceClasses.extract("  // only comment\n").isEmpty());
    }
}
