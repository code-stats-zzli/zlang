package z.engine;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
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
    void commitsMutuallyDependentClassesAtomicallyAndRollsBackOnFailure() {
        ZEngine engine = ZEngine.withStore(line -> {}, ObjectStore::new);
        engine.loadSource("public static void main() {}");
        List<String> names = Arrays.asList("PairA", "PairB");
        List<String> v1 = Arrays.asList(
                "public class PairA { public static int offset() { return 1; } "
                        + "public int value() { return PairB.base() + offset(); } }",
                "public class PairB { public static int base() { return 10; } "
                        + "public int value() { return PairA.offset() + 20; } }");
        assertEquals(Arrays.asList("", ""), engine.commitClasses(names, v1));
        assertEquals(11, engine.callMethod(engine.newObject("PairA"), "value"));
        assertEquals(21, engine.callMethod(engine.newObject("PairB"), "value"));

        List<String> v2 = Arrays.asList(
                "public class PairA { public static int offset() { return 2; } "
                        + "public int value() { return PairB.base() + offset(); } }",
                "public class PairB { public static int base() { return 20; } "
                        + "public int value() { return PairA.offset() + 20; } }");
        List<String> prev = engine.commitClasses(names, v2);
        assertEquals(2, prev.size());
        assertTrue(prev.get(0).contains("class PairA"));
        assertTrue(prev.get(1).contains("class PairB"));
        assertEquals(22, engine.callMethod(engine.newObject("PairA"), "value"));
        assertEquals(22, engine.callMethod(engine.newObject("PairB"), "value"));

        assertThrows(RuntimeException.class, () -> engine.commitClasses(names, Arrays.asList(
                "public class PairA { public int value() { return PairB.missing(); } }",
                "public class PairB { public static int base() { return 99; } }")));
        assertEquals(22, engine.callMethod(engine.newObject("PairA"), "value"));
        assertEquals(22, engine.callMethod(engine.newObject("PairB"), "value"));

        engine.dropClasses(names);
        assertThrows(RuntimeException.class, () -> engine.newObject("PairA"));
        assertThrows(RuntimeException.class, () -> engine.newObject("PairB"));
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
