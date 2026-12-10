package z.db;

import z.db.api.Database;
import z.db.api.ResultSet;
import z.db.api.Session;
import z.db.cli.Repl;
import z.db.common.ZdbException;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Z 内嵌数据库引擎门面。
 *
 * <p>这是 zdb 源码移植到 zlang 后的宿主 API：一个 {@code ZdbEngine} 对应一个纯内存数据库，
 * 内部持有单个 {@link Session}，因此连续执行的多条命令可以共享显式事务状态。</p>
 *
 * <pre>
 *   try (ZdbEngine engine = ZdbEngine.openInMemory()) {
 *       engine.executeAndPrint("CREATE TABLE t (id INT PRIMARY KEY, name VARCHAR(20));", System.out);
 *       engine.executeAndPrint("INSERT INTO t VALUES (1, 'Alice');", System.out);
 *       engine.executeAndPrint("SELECT * FROM t;", System.out);
 *   }
 * </pre>
 */
public final class ZdbEngine implements Closeable {
    private final Database database;
    private final Session session;

    private ZdbEngine(Database database) {
        this.database = database;
        this.session = database.createSession();
    }

    /** 打开一个独立内存库。不同引擎实例之间数据完全隔离。 */
    public static ZdbEngine openInMemory() {
        return new ZdbEngine(Database.openInMemory());
    }

    /** 底层 zdb 门面，供宿主做更细粒度控制。 */
    public Database database() {
        return database;
    }

    /** 当前会话，供宿主直接调用 zdb API。 */
    public Session session() {
        return session;
    }

    /** 执行一段 SQL，可包含分号分隔的多条语句；返回每条语句的结果。 */
    public List<ResultSet> execute(String sql) {
        return session.executeAll(sql);
    }

    /** 执行 SQL 并只返回最后一条语句的结果。 */
    public ResultSet executeOne(String sql) {
        List<ResultSet> results = execute(sql);
        return results.isEmpty() ? ResultSet.empty(-1) : results.get(results.size() - 1);
    }

    /** 执行 SQL，并用 zdb 的 ASCII 表格格式打印全部结果。 */
    public void executeAndPrint(String sql, PrintStream out) {
        for (ResultSet result : execute(sql)) {
            try {
                Repl.printResult(result, out);
            } finally {
                result.close();
            }
        }
    }

    /** 执行 UTF-8 SQL 脚本；注释由 zdb Lexer 负责跳过。 */
    public void executeFile(Path file, PrintStream out) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        out.println("--- [SQL 文件] " + file + " ---");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            out.println("> " + trimmed);
        }
        StringBuilder sql = new StringBuilder();
        for (String line : lines) {
            sql.append(line).append('\n');
        }
        executeAndPrint(sql.toString(), out);
    }

    /**
     * 启动交互式 REPL。REPL 使用独立会话，调用前应先结束当前会话中的显式事务。
     * 元命令包括 {@code .help / .tables / .schema <table> / .version}。
     */
    public void repl(InputStream in, PrintStream out) throws IOException {
        new Repl(database, in, out).run();
    }

    @Override
    public void close() {
        session.close();
        database.close();
    }

    /** 逐行读取交互输入，按分号累积为一条 SQL，供启动类复用。 */
    public static List<String> readCommands(BufferedReader reader) throws IOException {
        List<String> commands = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            buffer.append(trimmed).append(' ');
            if (!trimmed.endsWith(";")) {
                continue;
            }
            commands.add(buffer.toString().trim());
            buffer.setLength(0);
        }
        if (buffer.toString().trim().length() > 0) {
            commands.add(buffer.toString().trim());
        }
        return commands;
    }

    /** 内置演示 SQL，位于 examples/zdb/demo.sql；找不到文件时启动类会回退到这段文本。 */
    public static String builtinDemoSql() {
        StringBuilder sb = new StringBuilder();
        sb.append("-- 1. 建表：id 是主键，name 是字符串，age 是整数，active 是布尔值\n");
        sb.append("CREATE TABLE user (id INT PRIMARY KEY, name VARCHAR(20), age INT, active BOOLEAN);\n");
        sb.append("-- 2. 插入：zdb 0.1 使用位置式 VALUES\n");
        sb.append("INSERT INTO user VALUES (1, 'Alice', 30, TRUE);\n");
        sb.append("INSERT INTO user VALUES (2, 'Bob', 25, TRUE);\n");
        sb.append("INSERT INTO user VALUES (3, 'Carol', 40, FALSE);\n");
        sb.append("-- 3. 查询：过滤、投影、聚合\n");
        sb.append("SELECT * FROM user WHERE age > 26;\n");
        sb.append("SELECT name, age FROM user WHERE active = TRUE;\n");
        sb.append("SELECT COUNT(*) FROM user;\n");
        sb.append("-- 4. 更新与删除\n");
        sb.append("UPDATE user SET age = 31 WHERE id = 1;\n");
        sb.append("DELETE FROM user WHERE id = 3;\n");
        sb.append("-- 5. 事务回滚：事务内的插入不会留下痕迹\n");
        sb.append("BEGIN;\n");
        sb.append("INSERT INTO user VALUES (4, 'Dave', 50, TRUE);\n");
        sb.append("ROLLBACK;\n");
        sb.append("SELECT id, name, age FROM user;\n");
        sb.append("SELECT COUNT(*) FROM user;\n");
        return sb.toString();
    }

    /** 判断是否为空 SQL 文本（只包含空白与注释）。 */
    public static boolean isBlankScript(String sql) {
        if (sql == null) {
            return true;
        }
        for (String line : sql.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            return false;
        }
        return true;
    }

    /** 统一错误文本，避免入口类各自拼错误信息。 */
    public static String errorMessage(Throwable t) {
        if (t instanceof ZdbException) {
            return t.getMessage();
        }
        String message = t.getMessage();
        return message == null ? t.getClass().getSimpleName() : message;
    }

    /** 标准帮助入口的模式名，供统一启动器展示。 */
    public static String modeName() {
        return "--zdb";
    }

    /** 兼容旧 zdb 版本号展示。 */
    public static String version() {
        return Zdb.VERSION;
    }

    /** 大小写归一化的 SQL 前缀提示，便于入口日志。 */
    public static String upper(String text) {
        return text == null ? "" : text.toUpperCase(Locale.ROOT);
    }
}
