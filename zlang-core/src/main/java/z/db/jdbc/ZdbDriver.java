package z.db.jdbc;

import z.db.api.Database;
import z.db.api.Session;
import z.db.data.store.Json;

import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * zdb JDBC 驱动（统一入口）。
 *
 * <p>URL 前缀：
 * <ul>
 *   <li>{@code jdbc:zdb:memory[:标识]} / {@code jdbc:zlang-zdb:memory[:标识]}：
 *       默认路由到 Z 语言实现的内存数据库服务（z.zdb.service.ZdbService）；
 *       若 Z 服务尚未注册，则回退到 Java 内存 zdb。</li>
 *   <li>{@code jdbc:zdb-java:memory[:标识]}：强制使用 Java 内存 zdb（code-stats-dev 兼容）。</li>
 * </ul>
 */
public final class ZdbDriver implements Driver {
    public static final String URL_PREFIX = "jdbc:zdb:";
    public static final String ZLANG_PREFIX = "jdbc:zlang-zdb:";
    public static final String JAVA_PREFIX = "jdbc:zdb-java:";

    static {
        try {
            DriverManager.registerDriver(new ZdbDriver());
        } catch (SQLException ignored) {
            // ServiceLoader 已注册时忽略重复注册
        }
    }

    @Override
    public Connection connect(String url, Properties info) throws SQLException {
        if (!acceptsURL(url)) return null;
        try {
            if (useZService(url)) {
                ZServiceSession session = new ZServiceSession(url);
                DriverBridge.call("open", "{\"url\":" + Json.stringify(url) + "}");
                return JdbcProxy.connection(session, url);
            }
            Database database = Database.openInMemory();
            Session session = database.createSession();
            return JdbcProxy.connection(database, session, url);
        } catch (RuntimeException e) {
            throw new SQLException("zdb 连接失败: " + e.getMessage(), e);
        }
    }

    private static boolean useZService(String url) {
        return DriverBridge.isRegistered() && !url.startsWith(JAVA_PREFIX);
    }

    /** 当前驱动实际使用的存储后端：z-service / java-memory。 */
    public static String backend() {
        return DriverBridge.isRegistered() ? "z-service" : "java-memory";
    }

    @Override
    public boolean acceptsURL(String url) {
        return url != null && (url.startsWith(URL_PREFIX)
                || url.startsWith(ZLANG_PREFIX) || url.startsWith(JAVA_PREFIX));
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
