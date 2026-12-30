package z.engine;

import org.junit.jupiter.api.Test;
import z.db.data.store.ObjectStore;
import z.runtime.ZObject;

import static org.junit.jupiter.api.Assertions.*;

/** 运行中引擎单类替换：旧对象动态分派、失败保留旧定义、新增类与源码回滚。 */
class ZEngineReplaceClassTest {
    @Test
    void replacesClassAndKeepsHeldObjectUsable() {
        ZEngine engine = ZEngine.withStore(line -> {}, ObjectStore::new);
        engine.loadSource("package demo; public class Counter { public int value; "
                + "public Counter(int v) { this.value = v; } public int bump() { return this.value + 1; } }"
                + " public static void main() {}");
        ZObject counter = engine.newObject("Counter", 10);

        String oldSource = engine.replaceClass("Counter",
                "package demo; public class Counter { public int value; "
                        + "public Counter(int v) { this.value = v; } public int bump() { return this.value + 1; } "
                        + "public int times(int n) { return this.value * n; } }");

        assertTrue(oldSource.contains("class Counter"));
        assertEquals(11, engine.callMethod(counter, "bump"));
        assertEquals(30, engine.callMethod(counter, "times", 3));
    }

    @Test
    void invalidReplacementKeepsOldDefinition() {
        ZEngine engine = ZEngine.withStore(line -> {}, ObjectStore::new);
        engine.loadSource("class Box { int value; } public static void main() {}");
        assertThrows(RuntimeException.class, () -> engine.replaceClass("Box",
                "class Box { int value; public int broken( { return 1; } }"));
        assertEquals(0, engine.getField(engine.newObject("Box"), "value"));
    }

    @Test
    void updatesAnnotationMetadataOnReplaceAndDrop() {
        ZEngine engine = ZEngine.withStore(line -> {}, ObjectStore::new);
        engine.loadSource("public @interface Tag { String value() default \"\"; } "
                + "@Tag(\"v1\") public class Annotated { public int value() { return 1; } }"
                + " public static void main() {}");
        assertEquals("v1", engine.annotations().valueOf("Annotated", "Tag", "value"));
        engine.replaceClass("Annotated",
                "@Tag(\"v2\") public class Annotated { public int value() { return 2; } }");
        assertEquals("v2", engine.annotations().valueOf("Annotated", "Tag", "value"));
        assertEquals(2, engine.callMethod(engine.newObject("Annotated"), "value"));
        engine.dropClass("Annotated");
        assertFalse(engine.annotations().has("Annotated", "Tag"));
    }

    @Test
    void addsClassAndReturnsEmptyPreviousSource() {
        ZEngine engine = ZEngine.withStore(line -> {}, ObjectStore::new);
        engine.loadSource("public static void main() {}");
        assertEquals("", engine.replaceClass("NewThing", "public class NewThing { public int value() { return 7; } }"));
        assertEquals(7, engine.callMethod(engine.newObject("NewThing"), "value"));
        engine.dropClass("NewThing");
        assertThrows(RuntimeException.class, () -> engine.newObject("NewThing"));
    }
}
