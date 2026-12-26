package z.db.jdbc;

import z.db.api.ResultSet;
import z.db.common.DataType;
import z.db.common.Row;
import z.db.common.ZdbException;
import z.db.data.store.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 把 Z 语言数据库服务的 JSON 响应适配为 Java 侧 z.db.api.ResultSet，
 * 从而让既有 JdbcProxy 无需感知 SQL 实际由 Z 还是 Java 执行。
 */
public final class ZServiceSession implements SqlSession {
    private final String url;
    private boolean closed;
    private boolean transaction;

    public ZServiceSession(String url) {
        this.url = url;
        this.closed = false;
        this.transaction = false;
    }

    @Override
    public List<ResultSet> executeAll(String sql) {
        if (closed) throw new ZdbException("会话已关闭");
        String payload = "{\"url\":" + Json.stringify(url) + ",\"sql\":" + Json.stringify(sql) + "}";
        String response = DriverBridge.call("execute", payload);
        Object parsed = Json.parse(response);
        if (!(parsed instanceof Map)) throw new ZdbException("Z 数据库服务响应格式错误");
        Map<?, ?> envelope = (Map<?, ?>) parsed;
        if (!Boolean.TRUE.equals(envelope.get("ok"))) {
            throw new ZdbException(String.valueOf(envelope.get("error")));
        }
        transaction = Boolean.TRUE.equals(envelope.get("inTransaction"));
        Object rawResults = envelope.get("results");
        List<ResultSet> out = new ArrayList<>();
        if (rawResults instanceof List) {
            for (Object item : (List<?>) rawResults) {
                out.add(parseResult((Map<?, ?>) item));
            }
        }
        return out;
    }

    private static ResultSet parseResult(Map<?, ?> item) {
        Object rowsObj = item.get("rows");
        List<?> rows = rowsObj instanceof List ? (List<?>) rowsObj : new ArrayList<>();
        if (rows.isEmpty()) {
            return ResultSet.empty(((Number) item.get("updateCount")).intValue());
        }
        List<?> rawColumns = (List<?>) item.get("columns");
        List<String> names = new ArrayList<>();
        List<DataType> types = new ArrayList<>();
        for (Object c : rawColumns) {
            names.add(String.valueOf(c));
            types.add(DataType.VARCHAR);
        }
        List<Row> parsedRows = new ArrayList<>();
        for (Object r : rows) {
            Map<?, ?> fields = (Map<?, ?>) r;
            Object[] values = new Object[names.size()];
            for (int i = 0; i < names.size(); i++) {
                values[i] = fields.get(names.get(i));
            }
            parsedRows.add(new Row(values));
        }
        return new ResultSet(names, types, parsedRows);
    }

    @Override
    public boolean hasTransaction() {
        return transaction;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<String> listTables() {
        String response = DriverBridge.call("tables", "{\"url\":" + Json.stringify(url) + "}");
        Object parsed = Json.parse(response);
        if (parsed instanceof Map) {
            Object tables = ((Map<?, ?>) parsed).get("tables");
            if (tables instanceof List) return (List<String>) tables;
        }
        return new ArrayList<>();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        DriverBridge.call("close", "{\"url\":" + Json.stringify(url) + "}");
    }
}
