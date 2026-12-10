package z.db.jdbc;

import z.db.api.Database;
import z.db.api.Session;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * zdb JDBC 驱动。URL 格式：{@code jdbc:zdb:memory[:任意标识]}，
 * 每个连接对应一个独立的内存数据库实例。
 */
public final class ZdbDriver implements Driver {
    public static final String URL_PREFIX = "jdbc:zdb:";

    static {
        try {
            DriverManager.registerDriver(new ZdbDriver());
        } catch (SQLException ignored) {
            // ServiceLoader 已注册时忽略重复注册
        }
    }

    @Override
    public Connection connect(String url, Properties info) throws SQLException {
        if (!acceptsURL(url)) {
            return null;
        }
        Database database = Database.openInMemory();
        Session session = database.createSession();
        return JdbcProxy.connection(database, session, url);
    }

    @Override
    public boolean acceptsURL(String url) {
        return url != null && url.startsWith(URL_PREFIX);
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
        return new DriverPropertyInfo[0];
    }

    @Override
    public int getMajorVersion() {
        return 0;
    }

    @Override
    public int getMinorVersion() {
        return 1;
    }

    @Override
    public boolean jdbcCompliant() {
        return false;
    }

    @Override
    public Logger getParentLogger() {
        return Logger.getLogger("z.db.jdbc");
    }
}
