package z.db.jdbc;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;

import static z.db.testutil.TestUtil.check;
import static z.db.testutil.TestUtil.eq;
import static z.db.testutil.TestUtil.run;

/** 最小 JDBC 驱动的冒烟测试。 */
public final class JdbcTest {
    public static void main(String[] args) {
        run("DriverManager 连接与基本 CRUD", () -> {
            try (Connection conn = DriverManager.getConnection("jdbc:zdb:mem:test");
                 Statement st = conn.createStatement()) {
                eq(0, st.executeUpdate("CREATE TABLE t (id INT PRIMARY KEY, name VARCHAR(20))"), "DDL 返回 0");
                eq(1, st.executeUpdate("INSERT INTO t VALUES (1, 'Alice')"), "插入一行");
                try (ResultSet rs = st.executeQuery("SELECT * FROM t")) {
                    check(rs.next(), "有结果行");
                    eq(1, rs.getInt("id"), "getInt by label");
                    eq("Alice", rs.getString("name"), "getString by label");
                    eq(1, rs.getInt(1), "getInt by index");
                    check(!rs.next(), "只有一行");
                }
            } catch (SQLException e) {
                check(false, "JDBC 异常: " + e);
            }
        });

        run("PreparedStatement 参数替换与引号转义", () -> {
            try (Connection conn = DriverManager.getConnection("jdbc:zdb:mem:prepared");
                 Statement st = conn.createStatement();
                 PreparedStatement ps = conn.prepareStatement("INSERT INTO t VALUES (?, ?)")) {
                st.executeUpdate("CREATE TABLE t (id INT PRIMARY KEY, name VARCHAR(30))");
                ps.setInt(1, 1);
                ps.setString(2, "O'Brien");
                eq(1, ps.executeUpdate(), "插入一行");
                try (ResultSet rs = st.executeQuery("SELECT name FROM t WHERE id = 1")) {
                    check(rs.next(), "有结果行");
                    eq("O'Brien", rs.getString(1), "引号转义正确");
                }
            } catch (SQLException e) {
                check(false, "JDBC 异常: " + e);
            }
        });

        run("ResultSetMetaData 与 DatabaseMetaData", () -> {
            try (Connection conn = DriverManager.getConnection("jdbc:zdb:mem:meta");
                 Statement st = conn.createStatement()) {
                st.executeUpdate("CREATE TABLE user (id INT PRIMARY KEY, name VARCHAR(20))");
                DatabaseMetaData dbMeta = conn.getMetaData();
                eq("zdb", dbMeta.getDatabaseProductName(), "产品名");
                eq("0.1.0", dbMeta.getDatabaseProductVersion(), "版本");
                check(dbMeta.supportsTransactions(), "支持事务");
                try (ResultSet tables = dbMeta.getTables(null, null, null, null)) {
                    boolean found = false;
                    while (tables.next()) {
                        if ("user".equals(tables.getString("TABLE_NAME"))) {
                            found = true;
                        }
                    }
                    check(found, "getTables 应包含 user");
                }
                try (ResultSet rs = st.executeQuery("SELECT * FROM user")) {
                    ResultSetMetaData meta = rs.getMetaData();
                    eq(2, meta.getColumnCount(), "列数");
                    eq("id", meta.getColumnLabel(1), "第一列名");
                    eq(Types.INTEGER, meta.getColumnType(1), "INT 映射");
                    eq(Types.VARCHAR, meta.getColumnType(2), "VARCHAR 映射");
                }
            } catch (SQLException e) {
                check(false, "JDBC 异常: " + e);
            }
        });

        run("JDBC 事务提交与回滚", () -> {
            try (Connection conn = DriverManager.getConnection("jdbc:zdb:mem:txn");
                 Statement st = conn.createStatement()) {
                st.executeUpdate("CREATE TABLE t (id INT PRIMARY KEY)");
                conn.setAutoCommit(false);
                st.executeUpdate("INSERT INTO t VALUES (1)");
                conn.rollback();
                conn.setAutoCommit(true);
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM t")) {
                    check(rs.next(), "有聚合结果");
                    eq(0L, rs.getLong(1), "回滚后为空");
                }
                st.executeUpdate("INSERT INTO t VALUES (2)");
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM t")) {
                    check(rs.next(), "有聚合结果");
                    eq(1L, rs.getLong(1), "自动提交生效");
                }
            } catch (SQLException e) {
                check(false, "JDBC 异常: " + e);
            }
        });
    }
}
