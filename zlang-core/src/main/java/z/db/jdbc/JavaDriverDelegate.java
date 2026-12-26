package z.db.jdbc;

import z.db.data.store.Json;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Z 侧 JavaDriverAdapter 的宿主实现：通过 java.sql.DriverManager 调用外部 JDBC 驱动，
 * 将执行结果统一编码为 ZdbService JSON 协议。
 */
public final class JavaDriverDelegate {
    private static final Map<String, Connection> CONNECTIONS = new HashMap<>();

    private JavaDriverDelegate() {
    }

    public static String execute(String url, String sql) {
        try {
            Connection conn = CONNECTIONS.get(url);
            if (conn == null || conn.isClosed()) {
                conn = DriverManager.getConnection(url);
                CONNECTIONS.put(url, conn);
            }
            List<Object> results = new ArrayList<>();
            // zdb JDBC 连接直接走会话批量执行，保留多语句全部结果；外部 JDBC 驱动走标准 Statement 协议。
            if (conn instanceof java.lang.reflect.Proxy) {
                try {
                    for (z.db.api.ResultSet rs : JdbcProxy.sessionOf(conn).executeAll(sql)) {
                        results.add(resultMap(rs));
                    }
                    return Json.stringify(results);
                } catch (IllegalArgumentException notZdb) {
                    // 非 zdb 代理，继续走标准 Statement 协议
                }
            }
            try (Statement stmt = conn.createStatement()) {
                boolean hasResultSet = stmt.execute(sql);
                int updateCount = stmt.getUpdateCount();
                while (hasResultSet || updateCount != -1) {
                    if (hasResultSet) {
                        try (java.sql.ResultSet rs = stmt.getResultSet()) {
                            results.add(readResultSet(rs));
                        }
                    } else {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("updateCount", updateCount);
                        item.put("columns", new ArrayList<>());
                        item.put("rows", new ArrayList<>());
                        results.add(item);
                    }
                    hasResultSet = stmt.getMoreResults();
                    updateCount = stmt.getUpdateCount();
                }
            }
            return Json.stringify(results);
        } catch (SQLException e) {
            return Json.stringify(java.util.Collections.singletonList(
                    errorMap("JDBC 执行失败: " + e.getMessage())));
        }
    }

    /** 把 zdb 会话结果编码为与 JDBC 结果一致的 JSON 映射。 */
    private static Map<String, Object> resultMap(z.db.api.ResultSet rs) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("updateCount", rs.getUpdateCount());
        item.put("columns", new ArrayList<>(rs.columnNames()));
        List<Object> rows = new ArrayList<>();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 0; i < rs.columnNames().size(); i++) {
                Object value = rs.get(i);
                row.put(rs.columnNames().get(i), value == null ? "" : String.valueOf(value));
            }
            rows.add(row);
        }
        item.put("rows", rows);
        return item;
    }

    private static Map<String, Object> readResultSet(java.sql.ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int count = meta.getColumnCount();
        List<String> columns = new ArrayList<>();
        for (int i = 1; i <= count; i++) columns.add(meta.getColumnLabel(i));
        List<Object> rows = new ArrayList<>();
        while (rs.next()) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= count; i++) {
                Object value = rs.getObject(i);
                row.put(columns.get(i - 1), value == null ? "" : String.valueOf(value));
            }
            rows.add(row);
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("updateCount", -1);
        item.put("columns", columns);
        item.put("rows", rows);
        return item;
    }

    private static Map<String, Object> errorMap(String message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("error", message);
        return map;
    }

    public static void close(String url) {
        Connection conn = CONNECTIONS.remove(url);
        if (conn != null) {
            try { conn.close(); } catch (SQLException ignored) { }
        }
    }

    public static int openConnections() {
        return CONNECTIONS.size();
    }
}
