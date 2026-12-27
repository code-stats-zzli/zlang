package z.embed;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.runtime.ZObject;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** 多套 ZEmbed 实例并存：类定义、对象表、函数、持久化目录彼此隔离。 */
class ZEmbedMultiInstanceTest {

    private static final String A_V1 =
            "public class Counter {\n"
            + "  public int value;\n"
            + "  public Counter(int v) { this.value = v; }\n"
            + "  public int bump() { this.value = this.value + 1; return this.value; }\n"
            + "}";

    private static final String B_V1 =
            "public class Counter {\n"
            + "  public int value;\n"
            + "  public Counter(int v) { this.value = v; }\n"
            + "  public int times(int k) { return this.value * k; }\n"
            + "}";

    private static final String A_V2 =
            "public class Counter {\n"
            + "  public int value;\n"
            + "  public Counter(int v) { this.value = v; }\n"
            + "  public int bump() { this.value = this.value + 1; return this.value; }\n"
            + "  public String label() { return \"A@\" + this.value; }\n"
            + "}";

    @Test
    void multipleInMemoryInstancesAreIsolated() throws Exception {
        try (ZEmbed a = ZEmbed.inMemory(); ZEmbed b = ZEmbed.inMemory()) {
            a.load("public static int twice(int x) { return x * 2; }");
            b.load("public static int twice(int x) { return x * 3; }");
            assertEquals(42, a.invoke("twice", 21));
            assertEquals(63, b.invoke("twice", 21));

            a.redefine("Counter", A_V1);
            b.redefine("Counter", B_V1);

            ZObject oa = a.newObject("Counter", 10);
            ZObject ob = b.newObject("Counter", 100);
            assertEquals(oa.oid, ob.oid, "两套实例各自从 OID 1 开始");
            assertNotSame(oa, ob, "不同实例的同 OID 对象不是同一句柄");

            assertEquals(11, a.call(oa, "bump"));
            assertEquals(200, b.call(ob, "times", 2));
            assertEquals(100, b.get(ob, "value"), "A 的 bump 没有影响 B 的对象");

            // A 单独改类：A 的已持有对象获得新方法，B 完全不受影响
            a.redefine("Counter", A_V2);
            assertEquals("A@11", String.valueOf(a.call(oa, "label")));
            assertThrows(RuntimeException.class, () -> b.call(ob, "label"));
            assertEquals(200, b.call(ob, "times", 2));
            assertSame(oa, a.get(oa.oid));
            assertSame(ob, b.get(ob.oid));
        }
    }

    @Test
    void multiplePersistentInstancesUseIndependentDirectories(@TempDir Path root) throws Exception {
        Path dirA = root.resolve("tenant-a");
        Path dirB = root.resolve("tenant-b");
        long oidA;
        long oidB;
        try (ZEmbed a = ZEmbed.persistent(dirA); ZEmbed b = ZEmbed.persistent(dirB)) {
            a.redefine("Counter", A_V1);
            b.redefine("Counter", B_V1);
            ZObject oa = a.newObject("Counter", 7);
            ZObject ob = b.newObject("Counter", 9);
            oidA = a.oid(oa);
            oidB = b.oid(ob);
            assertEquals(8, a.call(oa, "bump"));
            assertEquals(27, b.call(ob, "times", 3));
        }
        try (ZEmbed a = ZEmbed.persistent(dirA); ZEmbed b = ZEmbed.persistent(dirB)) {
            ZObject oa = a.get(oidA);
            ZObject ob = b.get(oidB);
            assertNotNull(oa);
            assertNotNull(ob);
            assertEquals(9, a.call(oa, "bump"));
            assertEquals(27, b.call(ob, "times", 3));
            assertThrows(IllegalStateException.class, () -> b.call(ob, "bump"));
            assertThrows(IllegalStateException.class, () -> a.call(oa, "label"));
        }
    }
}
