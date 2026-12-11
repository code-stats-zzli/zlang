package z.db.data.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** SQL 命令的结构化结果：状态、行集、消息、错误。 */
public final class SqlResult {
    public enum Status { OK, ERROR }

    public final Status status;
    public final String command;
    public final List<Map<String, Object>> rows;
    public final String message;
    public final String error;

    private SqlResult(Status status, String command, List<Map<String, Object>> rows,
                      String message, String error) {
        this.status = status;
        this.command = command;
        this.rows = rows == null ? Collections.emptyList() : rows;
        this.message = message;
        this.error = error;
    }

    public boolean ok() { return status == Status.OK; }

    public static SqlResult ok(String command, String message) {
        return new SqlResult(Status.OK, command, Collections.emptyList(), message, null);
    }

    public static SqlResult ok(String command, String message, Map<String, Object> extra) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(extra);
        return new SqlResult(Status.OK, command, rows, message, null);
    }

    public static SqlResult rows(String command, List<Map<String, Object>> rows) {
        return new SqlResult(Status.OK, command, rows, null, null);
    }

    public static SqlResult rows(String command, List<Map<String, Object>> rows, String message) {
        return new SqlResult(Status.OK, command, rows, message, null);
    }

    public static SqlResult error(String command, String message) {
        return new SqlResult(Status.ERROR, command, Collections.emptyList(), null, message);
    }

    /** 渲染成人类可读文本（REPL 输出）。 */
    public String render() {
        if (status == Status.ERROR) return "ERROR: " + error;
        StringBuilder sb = new StringBuilder();
        if (message != null && !message.isEmpty()) sb.append(message);
        if (!rows.isEmpty()) {
            if (sb.length() > 0) sb.append('\n');
            List<String> headers = new ArrayList<>(rows.get(0).keySet());
            sb.append(String.join(" | ", headers)).append('\n');
            for (Map<String, Object> row : rows) {
                List<String> cells = new ArrayList<>();
                for (String h : headers) cells.add(String.valueOf(row.get(h)));
                sb.append(String.join(" | ", cells)).append('\n');
            }
        }
        if (sb.length() == 0) sb.append("OK");
        return sb.toString().trim();
    }
}