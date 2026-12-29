package z.db.jdbc;

import z.runtime.Values;
import z.runtime.ZObject;
import z.runtime.ZString;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Z 侧连接池与 JdbcTemplate 使用的底层 JDBC 句柄原生能力。
 *
 * <p>只暴露句柄（long），禁止 Z 层反射触达任意 Java 对象；结果统一编码为与
 * {@link JavaDriverDelegate} 一致的 JSON 结果数组协议。SQLException 统一包装为
 * RuntimeException，由 Z 解释器转换为 std.lang.* 异常供 catch(Exception) 捕获。</p>
 */
public final class NativeJdbc {
    private static final AtomicLong SEQ = new AtomicLong(1);
    private static final Map<Long, Connection> CONNECTIONS = new ConcurrentHashMap<>();
    private static final Map<Long, PreparedStatement> STATEMENTS = new ConcurrentHashMap<>();

    private NativeJdbc() {}

    private static IllegalStateException failure(SQLException e) {
        return new IllegalStateException("JDBC 失败: " + e.getMessage(), e);
    }

    public static long open(String url, String user, String password) {
        try {
            String u = user == null || user.isEmpty() ? null : user;
            String p = password == null || password.isEmpty() ? null : password;
            Connection conn = u == null ? DriverManager.getConnection(url)
                    : DriverManager.getConnection(url, u, p);
            long handle = SEQ.getAndIncrement();
            CONNECTIONS.put(handle, conn);
            return handle;
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    public static void close(long handle) {
        try {
            Connection conn = CONNECTIONS.remove(handle);
            if (conn != null) conn.close();
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    public static boolean isValid(long handle) {
        Connection conn = CONNECTIONS.get(handle);
        if (conn == null) return false;
        try {
            return !conn.isClosed() && conn.isValid(1);
        } catch (SQLException e) {
            return false;
        }
    }

    public static long prepare(long handle, String sql) {
        try {
            PreparedStatement stmt = require(handle).prepareStatement(sql);
            long sh = SEQ.getAndIncrement();
            STATEMENTS.put(sh, stmt);
            return sh;
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    public static void closeStatement(long stmtHandle) {
        try {
            PreparedStatement stmt = STATEMENTS.remove(stmtHandle);
            if (stmt != null) stmt.close();
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    public static void setObject(long stmtHandle, int index, Object value) {
        try {
            PreparedStatement stmt = requireStatement(stmtHandle);
            Object javaValue = toJava(value);
            if (javaValue == null) stmt.setNull(index, java.sql.Types.NULL);
            else stmt.setObject(index, javaValue);
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    public static void setNull(long stmtHandle, int index) {
        try {
            requireStatement(stmtHandle).setNull(index, java.sql.Types.NULL);
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    public static void setQueryTimeout(long stmtHandle, int seconds) {
        try {
            requireStatement(stmtHandle).setQueryTimeout(seconds);
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    public static void clearParameters(long stmtHandle) {
        try {
            requireStatement(stmtHandle).clearParameters();
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    public static void addBatch(long stmtHandle) {
        try {
            requireStatement(stmtHandle).addBatch();
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    public static String executeBatch(long stmtHandle) {
        try {
            int[] counts = requireStatement(stmtHandle).executeBatch();
            List<Integer> out = new ArrayList<>();
            for (int c : counts) out.add(c);
            return z.db.data.store.Json.stringify(out);
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    public static String execute(long stmtHandle) {
        try {
            PreparedStatement stmt = requireStatement(stmtHandle);
            List<Object> results = new ArrayList<>();
            boolean hasResultSet = stmt.execute();
            while (hasResultSet) {
                try (ResultSet rs = stmt.getResultSet()) {
                    results.add(resultMap(rs));
                }
                hasResultSet = stmt.getMoreResults();
            }
            int updateCount = stmt.getUpdateCount();
            while (updateCount != -1) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("updateCount", updateCount);
                item.put("columns", new ArrayList<>());
                item.put("rows", new ArrayList<>());
                results.add(item);
                hasResultSet = stmt.getMoreResults();
                updateCount = stmt.getUpdateCount();
            }
            return z.db.data.store.Json.stringify(results);
        } catch (SQLException e) {
            throw failure(e);
        }
    }

    private static Connection require(long handle) throws SQLException {
        Connection conn = CONNECTIONS.get(handle);
        if (conn == null) throw new SQLException("JDBC 连接句柄无效: " + handle);
        return conn;
    }

    private static PreparedStatement requireStatement(long handle) throws SQLException {
        PreparedStatement stmt = STATEMENTS.get(handle);
        if (stmt == null) throw new SQLException("JDBC 语句句柄无效: " + handle);
        return stmt;
    }

    private static Object toJava(Object value) {
        Object unwrapped = Values.unbox(value);
        if (unwrapped == null) return null;
        if (unwrapped instanceof ZString) return ((ZString) unwrapped).value();
        if (unwrapped instanceof ZObject) return unwrapped.toString();
        return unwrapped;
    }

    private static Map<String, Object> resultMap(ResultSet rs) throws SQLException {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("updateCount", -1);
        ResultSetMetaData meta = rs.getMetaData();
        int count = meta.getColumnCount();
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= count; i++) columns.add(meta.getColumnLabel(i));
        item.put("columns", columns);
        List<Object> rows = new ArrayList<>();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= count; i++) {
                Object v = rs.getObject(i);
                row.put(columns.get(i - 1), v == null ? null : String.valueOf(v));
            }
            rows.add(row);
        }
        item.put("rows", rows);
        return item;
    }
}
