package z.engine;

import org.junit.jupiter.api.Test;
import z.lang.Parser;
import z.runtime.ZObject;

import static org.junit.jupiter.api.Assertions.*;

/** 宿主持有 Z 对象句柄并在类动态替换后继续调用新方法。 */
class ZEngineObjectHandleTest {

    private static final String V1 =
            "public class Counter {\n"
            + "  public int value;\n"
            + "  public Counter(int v) { this.value = v; }\n"
            + "  public int bump() { this.value = this.value + 1; return this.value; }\n"
            + "}\n"
            + "public static void main() {}";

    private static final String V2 =
            "public class Counter {\n"
            + "  public int value;\n"
            + "  public Counter(int v) { this.value = v; }\n"
            + "  public int bump() { this.value = this.value + 1; return this.value; }\n"
            + "  public int times(int k) { return this.value * k; }\n"
            + "}\n"
            + "public static void main() {}";

    @Test
    void heldObjectSeesRedefinedClassWithoutRecreation() {
        ZEngine engine = ZEngine.create();
        engine.loadSource(V1);
        ZObject counter = engine.newObject("Counter", 10);
        assertEquals(11, engine.callMethod(counter, "bump"));
        assertEquals(11, engine.getField(counter, "value"));

        engine.setField(counter, "value", 20);
        assertEquals(20, engine.getField(counter, "value"));

        engine.repl().syncClasses(Parser.parse(V2).classes);
        assertEquals(21, engine.callMethod(counter, "bump"));
        assertEquals(42, engine.callMethod(counter, "times", 2));

        engine.repl().bind("c", counter);
        assertEquals(42, engine.repl().eval("c.times(2)"));
    }

    @Test
    void topLevelFunctionAndObjectShareSameHeap() {
        ZEngine engine = ZEngine.create();
        engine.loadSource(
                "public class Box { public int n; public Box(int n) { this.n = n; } }\n"
                + "public static int read(Box b) { return b.n; }\n"
                + "public static void main() {}");
        ZObject box = engine.newObject("Box", 7);
        assertEquals(7, engine.invoke("read", box));
        engine.setField(box, "n", 9);
        assertEquals(9, engine.invoke("read", box));
    }

    @Test
    void javaStringArgumentsAreAdaptedToZString() {
        ZEngine engine = ZEngine.create();
        engine.loadSource(
                "public class Greeter { public String hello(String name) { return \"hello \" + name; } }\n"
                + "public static String greet(String name) { return \"hi \" + name; }\n"
                + "public static void main() {}");
        ZObject greeter = engine.newObject("Greeter");
        assertEquals("hello Java", String.valueOf(engine.callMethod(greeter, "hello", "Java")));
        assertEquals("hi Java", String.valueOf(engine.invoke("greet", "Java")));
    }
}
