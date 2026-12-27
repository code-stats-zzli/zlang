import z.db.data.engine.SqlResult;
import z.embed.ZEmbed;
import z.runtime.ZObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Z 语言「纯嵌入能力」完整示例：外部 Java / Web 服务直接持有 Z 对象、动态改类、调用方法。
 *
 * <p>编译与运行（在项目根目录）：</p>
 * <pre>
 *   ./mvnw -pl zlang-core package -DskipTests
 *   javac -cp zlang-core/target/z.jar -d target/embed-demo examples/embed/ZEmbedDemo.java
 *   java  -Dsun.stdout.encoding=UTF-8 -cp "zlang-core/target/z.jar;target/embed-demo" ZEmbedDemo [持久化目录]
 * </pre>
 *
 * <p>两种模式共用 {@link ZEmbed} 同一套 API：</p>
 * <ul>
 *   <li>{@code ZEmbed.inMemory()} —— 类与对象全在 JVM 内存，零文件写入；</li>
 *   <li>{@code ZEmbed.persistent(path)} —— 类定义、对象、WAL 与快照写到指定路径，重启可恢复。</li>
 * </ul>
 */
public final class ZEmbedDemo {

    private static final String COUNTER_V1 =
            "public class Counter {\n"
            + "  public int value;\n"
            + "  public Counter(int v) { this.value = v; }\n"
            + "  public int bump() { this.value = this.value + 1; return this.value; }\n"
            + "}";

    private static final String COUNTER_V2 =
            "public class Counter {\n"
            + "  public int value;\n"
            + "  public Counter(int v) { this.value = v; }\n"
            + "  public int bump() { this.value = this.value + 1; return this.value; }\n"
            + "  public int times(int k) { return this.value * k; }\n"
            + "  public String label() { return \"Counter@\" + this.value; }\n"
            + "}";

    public static void main(String[] args) throws IOException {
        Path dataDir = args.length > 0 ? Paths.get(args[0]) : Paths.get("target", "embed-demo-data");
        if (Files.exists(dataDir)) {
            try (java.util.stream.Stream<Path> walk = Files.walk(dataDir)) {
                for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toArray(Path[]::new)) {
                    if (!p.equals(dataDir)) Files.deleteIfExists(p);
                }
            }
        }
        demo("模式一：纯内存（inMemory）", ZEmbed.inMemory(), null);
        demo("模式二：指定路径持久化（persistent）", ZEmbed.persistent(dataDir), dataDir);
        if (dataDir != null) reopenDemo(dataDir);
        multiInstanceDemo();
    }

    /** 多套并存：ZEmbed 不是全局单例，每个实例拥有独立的类表、对象表、函数与持久化目录。 */
    private static void multiInstanceDemo() throws IOException {
        System.out.println("\n========== 多套并存（按租户 / Session 各持一套） ==========");
        try (ZEmbed tenantA = ZEmbed.inMemory(); ZEmbed tenantB = ZEmbed.inMemory()) {
            tenantA.load("public static int twice(int x) { return x * 2; }");
            tenantB.load("public static int twice(int x) { return x * 3; }");
            tenantA.redefine("Counter", COUNTER_V1);
            tenantB.redefine("Counter",
                    "public class Counter {\n"
                    + "  public int value;\n"
                    + "  public Counter(int v) { this.value = v; }\n"
                    + "  public int times(int k) { return this.value * k; }\n"
                    + "}");
            ZObject a = tenantA.newObject("Counter", 10);
            ZObject b = tenantB.newObject("Counter", 100);
            System.out.println("同名函数: A=" + tenantA.invoke("twice", 21)
                    + ", B=" + tenantB.invoke("twice", 21));
            System.out.println("同名类/同 OID: A bump()=" + tenantA.call(a, "bump")
                    + ", B times(2)=" + tenantB.call(b, "times", 2)
                    + ", 同一句柄? " + (a == b));
            tenantA.redefine("Counter", COUNTER_V2);
            System.out.println("A 单独改类后 label()=" + tenantA.call(a, "label")
                    + "；B 仍无 label，调用将抛 IllegalStateException");
        }
    }

    /** 用 Map 模拟 Web Session：服务端跨请求持有同一个 ZObject 真实句柄。 */
    private static void demo(String title, ZEmbed embed, Path dataDir) throws IOException {
        System.out.println("\n========== " + title + " ==========");
        if (dataDir != null) System.out.println("持久化目录: " + dataDir.toAbsolutePath().normalize());

        // 1) 纯 Z 函数/方法调用：外部直接加载 Z 源码并 invoke
        embed.load("public static int twice(int x) { return x * 2; }");
        System.out.println("invoke(twice, 21) = " + embed.invoke("twice", 21));

        // 2) 动态建类 + 创建对象 + Web 会话持有句柄
        embed.redefine("Counter", COUNTER_V1);
        Map<String, ZObject> webSession = new HashMap<>();
        ZObject counter = embed.newObject("Counter", 10);
        webSession.put("currentCounter", counter);
        long oid = embed.oid(counter);
        System.out.println("创建并持有对象: oid=@" + oid
                + ", value=" + embed.get(counter, "value")
                + ", bump()=" + embed.call(counter, "bump"));

        // 3) 动态改类：不改对象身份，同一句柄立即获得新方法
        embed.redefine("Counter", COUNTER_V2);
        ZObject held = webSession.get("currentCounter");
        System.out.println("改类后仍为同一对象: " + (held == counter)
                + ", times(3)=" + embed.call(held, "times", 3)
                + ", label()=" + embed.call(held, "label"));

        // 4) 把对象绑定进 Z 会话，用 Z 语句直接操作它
        embed.bind("c", held);
        System.out.println("Z eval: c.bump() = " + embed.eval("c.bump()"));
        embed.set(held, "value", 50);
        System.out.println("字段写后 call(times, 2)=" + embed.call(held, "times", 2));

        // 5) SQL 数据平面：事务回滚与动态改类在同一对象表上生效
        List<SqlResult> results = embed.sql(
                "BEGIN;"
                + " ALTER CLASS Counter ADD FIELD tag int DEFAULT 9;"
                + " CALL @" + oid + ".bump();"
                + " ROLLBACK;");
        System.out.println("SQL 事务结果: " + results.get(0).ok() + " / " + results.get(1).ok()
                + " / " + results.get(2).ok() + " / " + results.get(3).ok());
        System.out.println("回滚后 tag 字段存在? " + (embed.sqlEngine().catalog().get("Counter").field("tag") != null)
                + ", 对象 value=" + embed.get(held, "value"));

        // 6) GC 与句柄保活（对象被 Web 会话与对象表共同持有，不会被回收）
        embed.collect();
        System.out.println("GC 后按 oid 找回同一对象: " + (embed.get(oid) == held));

        if (dataDir == null) {
            System.out.println("纯内存模式不写任何文件，进程结束即释放。");
        } else {
            embed.close();
            System.out.println("已 close() 写入快照: " + Files.exists(dataDir.resolve("snapshot.zsnap")));
        }
    }

    /** 持久化模式重启恢复：类定义、对象与方法全部保留。 */
    private static void reopenDemo(Path dataDir) throws IOException {
        System.out.println("\n========== 重启恢复（同一路径） ==========");
        try (ZEmbed embed = ZEmbed.persistent(dataDir)) {
            System.out.println("Catalog 包含 Counter: " + embed.sqlEngine().catalog().has("Counter"));
            ZObject restored = embed.get(1);
            System.out.println("按 oid=@1 恢复对象: value=" + embed.get(restored, "value")
                    + ", times(2)=" + embed.call(restored, "times", 2)
                    + ", label()=" + embed.call(restored, "label"));
        }
    }
}
