package z.db.data.sql;

import java.util.ArrayList;
import java.util.List;

/**
 * SQL 文本切分器：按顶层分号拆分命令。
 *
 * <p>不能简单 {@code split(";")}：Z 源码方法体里的分号、字符串/字符字面量里的分号、
 * {@code --} / {@code /* *\/} 注释里的分号，以及 {@code $$...$$} 美元块里的分号都不是语句边界。</p>
 *
 * <p>美元块把 Z 源码原样嵌入 SQL，内部引号、换行、分号都不需要转义。
 * 这是 {@code ALTER ... ADD METHOD AS $$...$$} 与 {@code RUN SOURCE $$...$$} 的基础。</p>
 */
public final class SqlStatements {
    private SqlStatements() {}

    public static List<String> split(String input) {
        List<String> commands = new ArrayList<>();
        if (input == null) return commands;
        StringBuilder current = new StringBuilder();
        int i = 0;
        int n = input.length();
        while (i < n) {
            char c = input.charAt(i);

            if (c == '-' && i + 1 < n && input.charAt(i + 1) == '-') {
                int end = input.indexOf('\n', i);
                if (end < 0) end = n;
                current.append(input, i, end);
                i = end;
                continue;
            }
            if (c == '/' && i + 1 < n && input.charAt(i + 1) == '*') {
                int end = input.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                current.append(input, i, end);
                i = end;
                continue;
            }
            if (c == '$' && i + 1 < n && input.charAt(i + 1) == '$') {
                int end = input.indexOf("$$", i + 2);
                end = end < 0 ? n : end + 2;
                current.append(input, i, end);
                i = end;
                continue;
            }
            if (c == '"' || c == '\'') {
                char quote = c;
                int j = i + 1;
                while (j < n) {
                    char d = input.charAt(j);
                    if (d == '\\' && j + 1 < n) { j += 2; continue; }
                    if (d == quote) { j++; break; }
                    j++;
                }
                current.append(input, i, j);
                i = j;
                continue;
            }
            if (c == ';') {
                String statement = current.toString().trim();
                if (!statement.isEmpty()) commands.add(statement);
                current.setLength(0);
                i++;
                continue;
            }
            current.append(c);
            i++;
        }
        String last = current.toString().trim();
        if (!last.isEmpty()) commands.add(last);
        return commands;
    }

    /** REPL 用它判断当前累积文本是否已经可以提交：美元块闭合且以分号结束。 */
    public static boolean isComplete(String buffer) {
        if (buffer == null || !buffer.trim().endsWith(";")) return false;
        return count(buffer, "$$") % 2 == 0;
    }

    private static int count(String text, String token) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(token, index)) >= 0) {
            count++;
            index += token.length();
        }
        return count;
    }
}
