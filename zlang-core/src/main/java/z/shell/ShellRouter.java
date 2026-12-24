package z.shell;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 统一交互 shell 的命令分流器：按首个标识符判定输入属于 SQL 命令还是 Z 脚本。
 *
 * <p>这里只做路由，不解析 SQL 语法、不执行 Z 代码；SQL 动词集合与
 * {@code z.db.data.sql.SqlAst.Command} 的 16 种命令一一对应。</p>
 */
public final class ShellRouter {
    public enum Kind { EMPTY, COMMENT, EXIT, SQL, Z }

    private static final Set<String> SQL_VERBS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "SELECT", "INSERT", "UPDATE", "DELETE", "CREATE", "ALTER", "DROP", "SHOW",
            "DESCRIBE", "CALL", "RUN", "BEGIN", "COMMIT", "ROLLBACK", "CHECKPOINT", "EXIT")));

    private ShellRouter() {}

    public static Kind classify(String input) {
        if (input == null) return Kind.EMPTY;
        String[] lines = input.split("\n", -1);
        StringBuilder code = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--") || trimmed.startsWith("//")) continue;
            code.append(trimmed).append('\n');
        }
        String text = code.toString().trim();
        if (text.isEmpty()) return lines.length == 0 || input.trim().isEmpty() ? Kind.EMPTY : Kind.COMMENT;

        int end = 0;
        while (end < text.length() && (Character.isLetterOrDigit(text.charAt(end)) || text.charAt(end) == '_')) {
            end++;
        }
        String first = end == 0 ? "" : text.substring(0, end).toUpperCase(Locale.ROOT);
        if (SQL_VERBS.contains(first)) {
            return "EXIT".equals(first) ? Kind.EXIT : Kind.SQL;
        }
        return Kind.Z;
    }

    public static boolean isSql(String input) {
        return classify(input) == Kind.SQL;
    }
}
