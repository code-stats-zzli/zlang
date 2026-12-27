package z.db;

import z.db.api.ResultSet;
import z.db.data.engine.SqlResult;
import z.db.data.engine.SqlEngine;
import z.db.data.sql.SqlStatements;
import z.db.data.store.Catalog;
import z.db.data.store.ObjectStore;

import java.io.Closeable;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * zdb 统一数据引擎：一个门面同时承载两套执行能力。
 *
 * <p>合并前，关系表 SQL（CREATE TABLE / 事务 / B+Tree）与对象数据面板 SQL
 * （CREATE CLASS / CALL / RUN / .zrun 持久化）是并列的两个入口；本类把它们
 * 收进同一个引擎实例：</p>
 * <ul>
 *   <li>{@link #dataSql(String)} —— Z 对象数据面板（迁入的 z.db.data），可持久化、可实时改类改对象、可 CALL 源码方法；</li>
 *   <li>{@link #tableSql(String)} —— 纯内存关系表（zdb 原有能力），B+Tree 索引与表级事务。</li>
 * </ul>
 *
 * <p>两者共享同一个 PrintStream 输出与同一个宿主调用入口，但状态各自独立：
 * 关系表是内存态，对象数据面板由 .zrun 目录持久化。这样既保留 zdb 原能力，
 * 又让 SQL 数据面板成为 zdb 的一部分，而不是外部并列系统。</p>
 */
public final class ZdbDataEngine implements Closeable {
    private final ZdbEngine tableEngine;
    private final SqlEngine dataEngine;

    private ZdbDataEngine(ZdbEngine tableEngine, SqlEngine dataEngine) {
        this.tableEngine = tableEngine;
        this.dataEngine = dataEngine;
    }

    /** 打开统一引擎：关系表用内存库，对象数据面板用指定 .zrun 目录（可持久化）。 */
    public static ZdbDataEngine open(Path runtimeDir, Consumer<String> out) throws IOException {
        return new ZdbDataEngine(ZdbEngine.openInMemory(), SqlEngine.open(runtimeDir, out));
    }

    public static ZdbDataEngine open(Path runtimeDir) throws IOException {
        return open(runtimeDir, System.out::println);
    }

    public static ZdbDataEngine openInMemoryData(Path runtimeDir) throws IOException {
        return open(runtimeDir);
    }

    /** 纯内存统一引擎：关系表与对象数据面板均不落盘。 */
    public static ZdbDataEngine openInMemory() throws IOException {
        return new ZdbDataEngine(ZdbEngine.openInMemory(), SqlEngine.openInMemory());
    }

    /** 对象数据面板引擎（CREATE CLASS / INSERT / CALL / RUN / 事务 / 持久化）。 */
    public SqlEngine data() {
        return dataEngine;
    }

    /** 关系表引擎（CREATE TABLE / B+Tree / UndoLog）。 */
    public ZdbEngine tables() {
        return tableEngine;
    }

    /** 执行对象数据面板 SQL，返回每条命令的结果。 */
    public List<SqlResult> dataSql(String sql) {
        List<SqlResult> results = new ArrayList<>();
        for (String statement : SqlStatements.split(sql)) {
            if (statement.trim().isEmpty()) continue;
            results.add(dataEngine.sql(statement));
        }
        return results;
    }

    /** 执行对象数据面板 SQL 并打印结果。 */
    public void dataSqlAndPrint(String sql, PrintStream out) {
        for (SqlResult result : dataSql(sql)) out.println(result.render());
    }

    /** 执行关系表 SQL 并打印结果。 */
    public void tableSqlAndPrint(String sql, PrintStream out) {
        tableEngine.executeAndPrint(sql, out);
    }

    /** 执行关系表 SQL，返回 zdb ResultSet 列表。 */
    public List<ResultSet> tableSql(String sql) {
        return tableEngine.execute(sql);
    }

    /** 数据面板 catalog 快照访问。 */
    public Catalog catalog() {
        return dataEngine.catalog();
    }

    /** 数据面板对象存储快照访问。 */
    public ObjectStore store() {
        return dataEngine.store();
    }

    @Override
    public void close() {
        tableEngine.close();
    }

    /** 默认运行目录：当前工作目录下的 .zrun。 */
    public static Path defaultRuntimeDir() {
        return Paths.get(System.getProperty("user.dir", "."), ".zrun");
    }
}
