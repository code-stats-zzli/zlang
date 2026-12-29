package z.db.jdbc;

import z.db.api.Database;
import z.db.api.ResultSet;
import z.db.api.Session;
import z.db.common.Column;
import z.db.common.DataType;
import z.db.common.Row;
import z.db.common.Schema;
import z.db.common.ZdbException;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 基于 JDK 动态代理的最小 JDBC 适配层。
 *
 * <p>JDBC 接口方法极多（ResultSet 超过 200 个），逐个手写实现会把 0.1.0 的规模撑大数倍。
 * 这里用动态代理只实现一个白名单：连接生命周期、事务控制、Statement/PreparedStatement、
 * 顺序 ResultSet 与前视元数据；其余方法统一抛 SQLFeatureNotSupportedException。
 * 代理本身对调用方完全透明，DriverManager / 普通 JDBC 代码无需感知。</p>
 */
public final class JdbcProxy {
    private JdbcProxy() {
    }

    public static Connection connection(Database database, Session session, String url) {
        return connection(new JavaSqlSession(database, session), url);
    }

    /** 基于可替换 SQL 会话（Java 内存库或 Z 语言数据库服务）创建 JDBC 连接代理。 */
    public static Connection connection(SqlSession session, String url) {
        ConnectionState state = new ConnectionState(session, url);
        Connection proxy = (Connection) Proxy.newProxyInstance(
                JdbcProxy.class.getClassLoader(), new Class<?>[]{Connection.class},
                new ConnectionHandler(state));
        state.proxy = proxy;
        return proxy;
    }

    /** 取回 zdb JDBC 连接代理底层的 SQL 会话（支持多语句 executeAll）。 */
    public static SqlSession sessionOf(Connection connection) {
        if (connection instanceof Proxy) {
            InvocationHandler handler = Proxy.getInvocationHandler(connection);
            if (handler instanceof ConnectionHandler) return ((ConnectionHandler) handler).state.session;
        }
        throw new IllegalArgumentException("不是 zdb JDBC 连接: " + connection);
    }

    private static Statement statement(ConnectionState connection, boolean prepared, String sql) {
        StatementState state = new StatementState(connection, prepared, sql);
        Class<?> iface = prepared ? PreparedStatement.class : Statement.class;
        Statement proxy = (Statement) Proxy.newProxyInstance(
                JdbcProxy.class.getClassLoader(), new Class<?>[]{iface},
                new StatementHandler(state));
        state.proxy = proxy;
        return proxy;
    }

    private static java.sql.ResultSet resultSet(ResultSet result, StatementState statement) {
        ResultSetState state = new ResultSetState(result, statement);
        return (java.sql.ResultSet) Proxy.newProxyInstance(
                JdbcProxy.class.getClassLoader(), new Class<?>[]{java.sql.ResultSet.class},
                new ResultSetHandler(state));
    }

    private static java.sql.ResultSetMetaData resultSetMetaData(ResultSet result) {
        return (java.sql.ResultSetMetaData) Proxy.newProxyInstance(
                JdbcProxy.class.getClassLoader(), new Class<?>[]{java.sql.ResultSetMetaData.class},
                new ResultSetMetaDataHandler(result));
    }

    private static DatabaseMetaData databaseMetaData(ConnectionState connection) {
        return (DatabaseMetaData) Proxy.newProxyInstance(
                JdbcProxy.class.getClassLoader(), new Class<?>[]{DatabaseMetaData.class},
                new DatabaseMetaDataHandler(connection));
    }

    // ------------------------------------------------------------------ 状态对象

    private static final class JavaSqlSession implements SqlSession {
        final Database database;
        final Session session;

        JavaSqlSession(Database database, Session session) {
            this.database = database;
            this.session = session;
        }

        @Override public List<ResultSet> executeAll(String sql) {
            return session.executeAll(sql);
        }
        @Override public boolean hasTransaction() {
            return session.currentTransaction() != null;
        }
        @Override public List<String> listTables() {
            return database.engine().catalog().listTables();
        }
        @Override public void close() {
            session.close();
            database.close();
        }
    }

    private static final class ConnectionState {
        final SqlSession session;
        final String url;
        boolean closed;
        boolean autoCommit = true;
        boolean readOnly;
        int isolation = Connection.TRANSACTION_READ_COMMITTED;
        Connection proxy;

        ConnectionState(SqlSession session, String url) {
            this.session = session;
            this.url = url;
        }
    }

    private static final class StatementState {
        final ConnectionState connection;
        final boolean prepared;
        String sql;
        final List<Object> params = new ArrayList<>();
        java.sql.ResultSet lastResultSet;
        int updateCount = -1;
        boolean closed;
        int maxRows;
        int fetchSize;
        int queryTimeout;
        boolean closeOnCompletion;
        final java.util.List<String> batch = new java.util.ArrayList<>();
        Statement proxy;

        StatementState(ConnectionState connection, boolean prepared, String sql) {
            this.connection = connection;
            this.prepared = prepared;
            this.sql = sql;
        }
    }

    private static final class ResultSetState {
        final ResultSet result;
        final StatementState statement;
        Object lastValue;
        boolean closed;

        ResultSetState(ResultSet result, StatementState statement) {
            this.result = result;
            this.statement = statement;
        }
    }

    // ------------------------------------------------------------------ Handler 基类

    private abstract static class BaseHandler implements InvocationHandler {
        @Override
        public final Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            switch (method.getName()) {
                case "toString":
                    return describe();
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "equals":
                    return proxy == args[0];
                default:
                    return dispatch(method.getName(), args, method, proxy);
            }
        }

        protected abstract Object dispatch(String name, Object[] args, Method method, Object proxy)
                throws Throwable;

        protected Object unsupported(Method method) throws SQLException {
            throw new SQLFeatureNotSupportedException("zdb 0.1.0 不支持 JDBC 方法: " + method.getName());
        }

        protected Object unwrap(Class<?> iface, Object proxy) throws SQLException {
            if (iface.isInstance(proxy)) {
                return proxy;
            }
            throw new SQLException("无法 unwrap 为 " + iface.getName());
        }

        protected String describe() {
            return "zdb-JDBC-proxy";
        }
    }

    // ------------------------------------------------------------------ Connection

    private static final class ConnectionHandler extends BaseHandler {
        private final ConnectionState state;

        ConnectionHandler(ConnectionState state) {
            this.state = state;
        }

        @Override
        protected Object dispatch(String name, Object[] args, Method method, Object proxy) throws Throwable {
            switch (name) {
                case "createStatement":
                    return statement(state, false, null);
                case "prepareStatement":
                    return statement(state, true, stringArg(args, 0));
                case "close":
                    if (!state.closed) {
                        state.session.close();
                        state.closed = true;
                    }
                    return null;
                case "isClosed":
                    return state.closed;
                case "isValid":
                    return !state.closed;
                case "commit":
                    requireOpen();
                    if (state.session.hasTransaction()) {
                        state.session.executeAll("COMMIT");
                    }
                    return null;
                case "rollback":
                    requireOpen();
                    if (state.session.hasTransaction()) {
                        state.session.executeAll("ROLLBACK");
                    }
                    return null;
                case "setAutoCommit": {
                    boolean value = (Boolean) args[0];
                    if (state.autoCommit && !value && !state.session.hasTransaction()) {
                        state.session.executeAll("BEGIN");
                    }
                    if (!state.autoCommit && value && state.session.hasTransaction()) {
                        state.session.executeAll("COMMIT");
                    }
                    state.autoCommit = value;
                    return null;
                }
                case "getAutoCommit":
                    return state.autoCommit;
                case "setReadOnly":
                    state.readOnly = (Boolean) args[0];
                    return null;
                case "getReadOnly":
                    return state.readOnly;
                case "setTransactionIsolation":
                    state.isolation = (Integer) args[0];
                    return null;
                case "getTransactionIsolation":
                    return state.isolation;
                case "getCatalog":
                    return "ZDB";
                case "setCatalog":
                    return null;
                case "getMetaData":
                    return databaseMetaData(state);
                case "nativeSQL":
                    return args[0];
                case "clearWarnings":
                    return null;
                case "getWarnings":
                    return null;
                case "getTypeMap":
                    return Collections.emptyMap();
                case "setTypeMap":
                    return null;
                case "getHoldability":
                    return java.sql.ResultSet.CLOSE_CURSORS_AT_COMMIT;
                case "setHoldability":
                    return null;
                case "getNetworkTimeout":
                    return 0;
                case "setNetworkTimeout":
                    return null;
                case "setClientInfo":
                    return null;
                case "getClientInfo":
                    return args != null && args.length == 1 ? null : new java.util.Properties();
                case "unwrap":
                    return unwrap((Class<?>) args[0], proxy);
                case "isWrapperFor":
                    return ((Class<?>) args[0]).isInstance(proxy);
                default:
                    return unsupported(method);
            }
        }

        private void requireOpen() throws SQLException {
            if (state.closed) {
                throw new SQLException("Connection 已关闭");
            }
        }

        @Override
        protected String describe() {
            return "zdb Connection(" + state.url + ")";
        }
    }

    // ------------------------------------------------------------------ Statement / PreparedStatement

    private static final class StatementHandler extends BaseHandler {
        private final StatementState state;

        StatementHandler(StatementState state) {
            this.state = state;
        }

        @Override
        protected Object dispatch(String name, Object[] args, Method method, Object proxy) throws Throwable {
            switch (name) {
                case "executeQuery":
                    return executeQuery(resolveSql(sqlArg(args)));
                case "executeUpdate":
                    return executeUpdate(resolveSql(sqlArg(args)));
                case "executeLargeUpdate":
                    return (long) executeUpdate(resolveSql(sqlArg(args)));
                case "execute": {
                    return executeGeneric(resolveSql(sqlArg(args)));
                }
                case "getResultSet":
                    return state.lastResultSet;
                case "getUpdateCount":
                    return state.updateCount;
                case "getLargeUpdateCount":
                    return (long) state.updateCount;
                case "getMoreResults":
                    state.lastResultSet = null;
                    state.updateCount = -1;
                    return false;
                case "close":
                    if (state.lastResultSet != null && !state.lastResultSet.isClosed()) {
                        state.lastResultSet.close();
                    }
                    state.closed = true;
                    return null;
                case "isClosed":
                    return state.closed;
                case "getConnection":
                    return state.connection.proxy;
                case "setMaxRows":
                    state.maxRows = (Integer) args[0];
                    return null;
                case "getMaxRows":
                    return state.maxRows;
                case "setFetchSize":
                    state.fetchSize = (Integer) args[0];
                    return null;
                case "getFetchSize":
                    return state.fetchSize;
                case "setFetchDirection":
                    return null;
                case "getFetchDirection":
                    return java.sql.ResultSet.FETCH_FORWARD;
                case "closeOnCompletion":
                    state.closeOnCompletion = true;
                    return null;
                case "isCloseOnCompletion":
                    return state.closeOnCompletion;
                case "clearWarnings":
                    return null;
                case "getWarnings":
                    return null;
                case "clearParameters":
                    state.params.clear();
                    return null;
                case "setQueryTimeout":
                    state.queryTimeout = (Integer) args[0];
                    return null;
                case "getQueryTimeout":
                    return state.queryTimeout;
                case "addBatch":
                    state.batch.add(resolveSql(args != null && args.length > 0 ? stringArg(args, 0) : state.sql));
                    return null;
                case "clearBatch":
                    state.batch.clear();
                    return null;
                case "executeBatch": {
                    int[] counts = new int[state.batch.size()];
                    for (int i = 0; i < counts.length; i++) {
                        counts[i] = executeUpdate(state.batch.get(i));
                    }
                    state.batch.clear();
                    return counts;
                }
                case "setNull":
                    setParam((Integer) args[0], null);
                    return null;
                case "setInt":
                case "setLong":
                case "setString":
                case "setBoolean":
                case "setShort":
                case "setByte":
                case "setFloat":
                case "setDouble":
                case "setObject":
                    setParam((Integer) args[0], args[1]);
                    return null;
                case "unwrap":
                    return unwrap((Class<?>) args[0], proxy);
                case "isWrapperFor":
                    return ((Class<?>) args[0]).isInstance(proxy);
                default:
                    return unsupported(method);
            }
        }

        /** PreparedStatement 的 execute* 无参调用使用建 stmt 时的 SQL。 */
        private String sqlArg(Object[] args) throws SQLException {
            return args != null && args.length > 0 ? stringArg(args, 0) : state.sql;
        }

        private void setParam(int oneBased, Object value) throws SQLException {
            if (oneBased < 1) {
                throw new SQLException("参数下标从 1 开始");
            }
            while (state.params.size() < oneBased) {
                state.params.add(null);
            }
            state.params.set(oneBased - 1, value);
        }

        private String resolveSql(String sql) throws SQLException {
            if (sql == null) {
                throw new SQLException("没有可执行的 SQL");
            }
            if (state.params.isEmpty() || sql.indexOf('?') < 0) {
                return sql;
            }
            StringBuilder sb = new StringBuilder();
            boolean inString = false;
            int paramIndex = 0;
            for (int i = 0; i < sql.length(); i++) {
                char c = sql.charAt(i);
                if (c == '\'') {
                    if (inString && i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                        sb.append("''");
                        i++;
                    } else {
                        inString = !inString;
                        sb.append(c);
                    }
                } else if (c == '?' && !inString) {
                    if (paramIndex >= state.params.size()) {
                        throw new SQLException("参数数量不足，缺少第 " + (paramIndex + 1) + " 个参数");
                    }
                    sb.append(toLiteral(state.params.get(paramIndex++)));
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }

        private String toLiteral(Object value) throws SQLException {
            if (value == null) {
                return "NULL";
            }
            if (value instanceof Number || value instanceof Boolean) {
                return String.valueOf(value);
            }
            return "'" + String.valueOf(value).replace("'", "''") + "'";
        }

        private java.sql.ResultSet executeQuery(String sql) throws SQLException {
            try {
                ResultSet result = state.connection.session.execute(sql);
                state.updateCount = -1;
                state.lastResultSet = resultSet(result, state);
                return state.lastResultSet;
            } catch (ZdbException e) {
                throw new SQLException(e.getMessage(), e);
            }
        }

        private int executeUpdate(String sql) throws SQLException {
            try {
                ResultSet result = state.connection.session.execute(sql);
                state.lastResultSet = null;
                int count = result.getUpdateCount();
                state.updateCount = count < 0 ? 0 : count;
                return state.updateCount;
            } catch (ZdbException e) {
                throw new SQLException(e.getMessage(), e);
            }
        }

        private boolean executeGeneric(String sql) throws SQLException {
            try {
                ResultSet result = state.connection.session.execute(sql);
                if (result.getUpdateCount() >= 0) {
                    state.lastResultSet = null;
                    state.updateCount = result.getUpdateCount();
                    return false;
                }
                state.updateCount = -1;
                state.lastResultSet = resultSet(result, state);
                return true;
            } catch (ZdbException e) {
                throw new SQLException(e.getMessage(), e);
            }
        }

        @Override
        protected String describe() {
            return "zdb " + (state.prepared ? "PreparedStatement" : "Statement")
                    + "(" + state.sql + ")";
        }
    }

    // ------------------------------------------------------------------ ResultSet

    private static final class ResultSetHandler extends BaseHandler {
        private final ResultSetState state;

        ResultSetHandler(ResultSetState state) {
            this.state = state;
        }

        @Override
        protected Object dispatch(String name, Object[] args, Method method, Object proxy) throws Throwable {
            switch (name) {
                case "next":
                    return state.result.next();
                case "close":
                    state.closed = true;
                    return null;
                case "isClosed":
                    return state.closed;
                case "wasNull":
                    return state.lastValue == null;
                case "getRow":
                    return state.result.isOnRow() ? currentRowNumber() : 0;
                case "isBeforeFirst":
                    return state.result.getRowNumber() == 0 && state.result.rowCount() > 0;
                case "isAfterLast":
                    return state.result.getRowNumber() > state.result.rowCount();
                case "isFirst":
                    return currentRowNumber() == 1;
                case "isLast":
                    return currentRowNumber() == state.result.rowCount();
                case "findColumn":
                    return state.result.columnIndex(stringArg(args, 0)) + 1;
                case "getMetaData":
                    return resultSetMetaData(state.result);
                case "getStatement":
                    return state.statement == null ? null : state.statement.proxy;
                case "getFetchSize":
                    return state.statement == null ? 0 : state.statement.fetchSize;
                case "setFetchSize":
                    if (state.statement != null) {
                        state.statement.fetchSize = (Integer) args[0];
                    }
                    return null;
                case "getFetchDirection":
                    return java.sql.ResultSet.FETCH_FORWARD;
                case "setFetchDirection":
                    return null;
                case "getType":
                    return java.sql.ResultSet.TYPE_FORWARD_ONLY;
                case "getConcurrency":
                    return java.sql.ResultSet.CONCUR_READ_ONLY;
                case "getInt":
                case "getLong":
                case "getShort":
                case "getByte":
                case "getFloat":
                case "getDouble":
                case "getBoolean":
                case "getString":
                case "getObject":
                    return convert(value(args), name);
                case "unwrap":
                    return unwrap((Class<?>) args[0], proxy);
                case "isWrapperFor":
                    return ((Class<?>) args[0]).isInstance(proxy);
                default:
                    return unsupported(method);
            }
        }

        private int currentRowNumber() {
            return state.result.getRowNumber();
        }

        private Object value(Object[] args) throws SQLException {
            if (args == null || args.length == 0) {
                throw new SQLException("缺少列参数");
            }
            int index;
            Object arg = args[0];
            if (arg instanceof Number) {
                index = ((Number) arg).intValue() - 1;
            } else if (arg instanceof String) {
                index = state.result.columnIndex((String) arg);
            } else {
                throw new SQLException("不支持的列定位方式: " + arg);
            }
            if (index < 0 || index >= state.result.columnNames().size()) {
                throw new SQLException("列下标越界: " + (index + 1));
            }
            if (!state.result.isOnRow()) {
                throw new SQLException("游标不在有效行上");
            }
            state.lastValue = state.result.getRow().get(index);
            return state.lastValue;
        }

        private Object convert(Object v, String method) throws SQLException {
            if (v == null) {
                return null;
            }
            switch (method) {
                case "getInt":
                    return v instanceof Number ? ((Number) v).intValue() : Integer.parseInt(v.toString());
                case "getLong":
                    return v instanceof Number ? ((Number) v).longValue() : Long.parseLong(v.toString());
                case "getShort":
                    return v instanceof Number ? ((Number) v).shortValue() : Short.parseShort(v.toString());
                case "getByte":
                    return v instanceof Number ? ((Number) v).byteValue() : Byte.parseByte(v.toString());
                case "getFloat":
                    return v instanceof Number ? ((Number) v).floatValue() : Float.parseFloat(v.toString());
                case "getDouble":
                    return v instanceof Number ? ((Number) v).doubleValue() : Double.parseDouble(v.toString());
                case "getBoolean":
                    return v instanceof Boolean ? v : Boolean.parseBoolean(v.toString());
                default:
                    return v;
            }
        }

        @Override
        protected String describe() {
            return "zdb ResultSet(" + state.result.rowCount() + " rows)";
        }
    }

    // ------------------------------------------------------------------ ResultSetMetaData

    private static final class ResultSetMetaDataHandler extends BaseHandler {
        private final ResultSet result;

        ResultSetMetaDataHandler(ResultSet result) {
            this.result = result;
        }

        @Override
        protected Object dispatch(String name, Object[] args, Method method, Object proxy) throws Throwable {
            int oneBased = args != null && args.length > 0 && args[0] instanceof Number
                    ? ((Number) args[0]).intValue() : 1;
            int index = oneBased - 1;
            switch (name) {
                case "getColumnCount":
                    return result.columnNames().size();
                case "getColumnName":
                case "getColumnLabel":
                    return result.columnNames().get(index);
                case "getColumnType":
                    return sqlType(result.columnTypes().get(index));
                case "getColumnTypeName":
                    return result.columnTypes().get(index).name();
                case "getColumnClassName":
                    return result.columnTypes().get(index).javaClass().getName();
                case "getPrecision":
                case "getScale":
                case "getColumnDisplaySize":
                    return 0;
                case "isNullable":
                    return java.sql.ResultSetMetaData.columnNoNulls;
                case "isSigned":
                    return result.columnTypes().get(index).isNumeric();
                case "isCaseSensitive":
                    return result.columnTypes().get(index) == DataType.VARCHAR;
                case "getTableName":
                case "getSchemaName":
                case "getCatalogName":
                    return "";
                case "unwrap":
                    return unwrap((Class<?>) args[0], proxy);
                case "isWrapperFor":
                    return ((Class<?>) args[0]).isInstance(proxy);
                default:
                    return unsupported(method);
            }
        }

        private int sqlType(DataType type) {
            switch (type) {
                case INT:
                    return Types.INTEGER;
                case BIGINT:
                    return Types.BIGINT;
                case VARCHAR:
                    return Types.VARCHAR;
                case BOOLEAN:
                    return Types.BOOLEAN;
                default:
                    return Types.OTHER;
            }
        }
    }

    // ------------------------------------------------------------------ DatabaseMetaData

    private static final class DatabaseMetaDataHandler extends BaseHandler {
        private final ConnectionState connection;

        DatabaseMetaDataHandler(ConnectionState connection) {
            this.connection = connection;
        }

        @Override
        protected Object dispatch(String name, Object[] args, Method method, Object proxy) throws Throwable {
            switch (name) {
                case "getDatabaseProductName":
                    return "zdb";
                case "getDatabaseProductVersion":
                case "getDriverVersion":
                    return "0.1.0";
                case "getDriverName":
                    return "zdb JDBC Driver";
                case "getURL":
                    return connection.url;
                case "getUserName":
                    return "sa";
                case "getConnection":
                    return connection.proxy;
                case "supportsTransactions":
                    return true;
                case "supportsSavepoints":
                case "supportsBatchUpdates":
                    return false;
                case "getTables":
                    return tables();
                case "unwrap":
                    return unwrap((Class<?>) args[0], proxy);
                case "isWrapperFor":
                    return ((Class<?>) args[0]).isInstance(proxy);
                default:
                    return unsupported(method);
            }
        }

        private java.sql.ResultSet tables() {
            List<String> names = Arrays.asList("TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE", "REMARKS");
            List<DataType> types = Collections.nCopies(5, DataType.VARCHAR);
            List<Column> columns = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                columns.add(Column.of(names.get(i), DataType.VARCHAR));
            }
            Schema schema = new Schema("__metadata__", columns);
            List<Row> rows = new ArrayList<>();
            for (String table : connection.session.listTables()) {
                Row row = new Row(5);
                row.schema(schema);
                row.set(0, "ZDB");
                row.set(1, "");
                row.set(2, table);
                row.set(3, "TABLE");
                row.set(4, "");
                rows.add(row);
            }
            return resultSet(new ResultSet(names, types, rows), null);
        }

        @Override
        protected String describe() {
            return "zdb DatabaseMetaData";
        }
    }

    // ------------------------------------------------------------------ 通用工具

    private static String stringArg(Object[] args, int index) throws SQLException {
        if (args == null || args.length <= index || !(args[index] instanceof String)) {
            throw new SQLException("缺少字符串参数 #" + index);
        }
        return (String) args[index];
    }
}
