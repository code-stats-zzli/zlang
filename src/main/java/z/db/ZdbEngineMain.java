package z.db;

import z.db.common.ZdbException;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Z 内嵌内存数据库启动类：右键 Run 即可执行 SQL 演示。
 *
 * <p>无参数时自动寻找项目根的 {@code examples/zdb/demo.sql}；找不到则运行内置演示 SQL。
 * 这个类只负责启动与参数分发，SQL 解析/执行全部由 {@code z.db} 包完成。</p>
 *
 * <pre>
 *   java -cp target/z.jar z.db.ZdbEngineMain
 *   java -cp target/z.jar z.db.ZdbEngineMain --file examples/zdb/demo.sql
 *   java -cp target/z.jar z.db.ZdbEngineMain --sql "SELECT COUNT(*) FROM user;"
 *   java -cp target/z.jar z.db.ZdbEngineMain --repl
 *   java -jar target/z.jar --zdb --file examples/zdb/demo.sql
 * </pre>
 */
public final class ZdbEngineMain {
    private static final PrintStream OUT = System.out;

    private ZdbEngineMain() {}

    public static void main(String[] args) {
        try {
            run(args);
        } catch (ZdbException e) {
            OUT.println("ERROR: " + e.getMessage());
        } catch (IOException e) {
            OUT.println("IO ERROR: " + e.getMessage());
        } catch (RuntimeException e) {
            OUT.println("ERROR: " + ZdbEngine.errorMessage(e));
        }
    }

    private static void run(String[] args) throws IOException {
        if (args.length == 0) {
            runDemo();
            return;
        }
        String mode = args[0];
        if ("--help".equals(mode) || "-h".equals(mode)) {
            printHelp();
            return;
        }
        if ("--version".equals(mode) || "-v".equals(mode)) {
            OUT.println("zdb " + ZdbEngine.version() + " (embedded in zlang)");
            return;
        }
        if ("--file".equals(mode) || "-f".equals(mode)) {
            requireArg(args, "文件");
            runFile(resolvePath(args[1]));
            return;
        }
        if ("--sql".equals(mode) || "-e".equals(mode)) {
            requireArg(args, "SQL");
            runInline(join(args, 1));
            return;
        }
        if ("--repl".equals(mode)) {
            runRepl();
            return;
        }
        if ("--demo".equals(mode)) {
            runDemo();
            return;
        }
        // 兼容：直接把第一个参数当作 SQL 执行。
        runInline(join(args, 0));
    }

    private static void runDemo() throws IOException {
        OUT.println("=== zdb 内嵌数据库 | SQL 演示 ===");
        Path root = findProjectRoot();
        Path file = root.resolve("examples").resolve("zdb").resolve("demo.sql");
        try (ZdbEngine engine = ZdbEngine.openInMemory()) {
            if (Files.isRegularFile(file)) {
                engine.executeFile(file, OUT);
            } else {
                OUT.println("--- [内置 SQL 演示] 未找到 " + file + " ---");
                engine.executeAndPrint(ZdbEngine.builtinDemoSql(), OUT);
            }
        }
        printHint();
    }

    private static void runFile(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            OUT.println("找不到 SQL 文件: " + file);
            return;
        }
        OUT.println("=== zdb 内嵌数据库 | " + file + " ===");
        try (ZdbEngine engine = ZdbEngine.openInMemory()) {
            engine.executeFile(file, OUT);
        }
    }

    private static void runInline(String sql) {
        if (ZdbEngine.isBlankScript(sql)) {
            OUT.println("没有可执行的 SQL。使用 --help 查看用法。");
            return;
        }
        OUT.println("=== zdb 内嵌数据库 | SQL ===");
        try (ZdbEngine engine = ZdbEngine.openInMemory()) {
            engine.executeAndPrint(sql, OUT);
        }
    }

    private static void runRepl() throws IOException {
        OUT.println("=== zdb 内嵌数据库 | REPL ===");
        OUT.println("输入 SQL，以分号结束；.help 查看元命令；exit 退出。");
        try (ZdbEngine engine = ZdbEngine.openInMemory()) {
            engine.repl(System.in, OUT);
        }
    }

    private static void requireArg(String[] args, String name) {
        if (args.length < 2) {
            OUT.println("缺少参数: " + name);
            printHelp();
        }
    }

    private static String join(String[] args, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < args.length; i++) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(args[i]);
        }
        return sb.toString().trim();
    }

    private static Path resolvePath(String value) {
        Path path = Paths.get(value);
        if (path.isAbsolute() || Files.exists(path)) {
            return path;
        }
        return findProjectRoot().resolve(value);
    }

    private static Path findProjectRoot() {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (Path p = dir; p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("pom.xml"))
                    && Files.isDirectory(p.resolve("examples"))) {
                return p;
            }
        }
        return dir;
    }

    private static void printHint() {
        OUT.println();
        OUT.println("提示：java -cp target/z.jar z.db.ZdbEngineMain --file examples/zdb/demo.sql");
        OUT.println("      java -jar target/z.jar --zdb --sql \"SELECT 1;\"");
        OUT.println("      java -cp target/z.jar z.db.ZdbEngineMain --repl");
    }

    private static void printHelp() {
        OUT.println("ZdbEngineMain —— zlang 内嵌内存数据库启动类");
        OUT.println("  无参数                        运行 examples/zdb/demo.sql 或内置演示");
        OUT.println("  --file <path> | -f <path>     执行 SQL 文件");
        OUT.println("  --sql <sql> | -e <sql>        执行内联 SQL（可分号分隔多条）");
        OUT.println("  --repl                        进入交互式 SQL 控制台");
        OUT.println("  --demo                        强制运行演示脚本");
        OUT.println("  --version | -v                显示版本");
        OUT.println("  --help | -h                   显示帮助");
        OUT.println("  <sql>                         兼容模式：直接执行 SQL");
    }
}
