package z.db.data.sql;

import java.util.*;

import static z.db.data.sql.SqlToken.Type.*;

/** SQL 词法分析器：支持字符串中的 Z2 源码、八类型字面量与 @oid 引用。 */
public final class SqlLexer {
    private static final Map<String, SqlToken.Type> KEYWORDS = new HashMap<>();

    static {
        String[] words = {
                "CREATE", "OR", "REPLACE", "CLASS", "FROM", "SOURCE", "ALTER", "ADD", "DROP", "MODIFY",
                "FIELD", "METHOD", "TO", "DEFAULT", "USING", "SHOW", "CLASSES", "DESCRIBE", "INSERT",
                "INTO", "VALUES", "RETURN", "SELECT", "UPDATE", "SET", "DELETE", "WHERE", "AND", "OR",
                "NOT", "NULL", "IS", "CALL", "RUN", "BEGIN", "COMMIT", "ROLLBACK", "CHECKPOINT", "COMMANDS",
                "STATUS", "EXIT", "ASC", "DESC", "LIMIT", "ORDER", "BY", "TRUE", "FALSE",
                "EXPORT", "PROJECT", "INCLUDE", "DATA", "OVERWRITE"
        };
        for (String w : words) KEYWORDS.put(w, SqlToken.Type.valueOf(w.equals("OR") ? "OSSQL_OR" : w));
    }

    private final String src;
    private int pos = 0;
    private int line = 1;
    private int col = 1;

    public SqlLexer(String src) {
        this.src = src;
    }

    public List<SqlToken> scan() {
        List<SqlToken> tokens = new ArrayList<>();
        while (true) {
            skipTrivia();
            if (pos >= src.length()) {
                tokens.add(new SqlToken(EOF, "", null, line, col));
                return tokens;
            }
            tokens.add(next());
        }
    }

    private void skipTrivia() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (Character.isWhitespace(c)) {
                advance();
            } else if (c == '-' && pos + 1 < src.length() && src.charAt(pos + 1) == '-') {
                while (pos < src.length() && src.charAt(pos) != '\n') advance();
            } else if (c == '/' && pos + 1 < src.length() && src.charAt(pos + 1) == '*') {
                advance(); advance();
                while (pos + 1 < src.length() && !(src.charAt(pos) == '*' && src.charAt(pos + 1) == '/')) advance();
                advance(); advance();
            } else {
                return;
            }
        }
    }

    private SqlToken next() {
        int sl = line, sc = col;
        char c = src.charAt(pos);

        if (c == '@') {
            advance();
            int start = pos;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) advance();
            if (start == pos) throw err("oid 缺少数字", sl, sc);
            String num = src.substring(start, pos);
            return new SqlToken(OID, num, Long.parseLong(num), sl, sc);
        }

        if (c == '$' && pos + 1 < src.length() && src.charAt(pos + 1) == '$') {
            return dollarBlock(sl, sc);
        }
        if (c == '"') return stringLiteral(sl, sc);
        if (c == '\'') return charLiteral(sl, sc);

        if (Character.isDigit(c)) return numberLiteral(sl, sc);

        if (Character.isLetter(c) || c == '_' || c == '$') {
            int start = pos;
            while (pos < src.length()) {
                char n = src.charAt(pos);
                if (Character.isLetterOrDigit(n) || n == '_' || n == '$') advance();
                else break;
            }
            String word = src.substring(start, pos);
            SqlToken.Type keyword = KEYWORDS.get(word.toUpperCase(Locale.ROOT));
            if (keyword != null) return new SqlToken(keyword, word, null, sl, sc);
            return new SqlToken(IDENT, word, null, sl, sc);
        }

        // 双字符运算符
        String two = pos + 1 < src.length() ? src.substring(pos, pos + 2) : "";
        SqlToken.Type tt = null;
        if (two.equals(">=")) tt = GE;
        else if (two.equals("<=")) tt = LE;
        else if (two.equals("!=") || two.equals("<>")) tt = NE;
        if (tt != null) {
            advance(); advance();
            return new SqlToken(tt, two, null, sl, sc);
        }

        advance();
        SqlToken.Type single = null;
        switch (c) {
            case '=': single = EQ; break;
            case '<': single = LT; break;
            case '>': single = GT; break;
            case '+': single = PLUS; break;
            case '-': single = MINUS; break;
            case '*': single = STAR; break;
            case '/': single = SLASH; break;
            case '%': single = PERCENT; break;
            case '(': single = LPAREN; break;
            case ')': single = RPAREN; break;
            case ',': single = COMMA; break;
            case ';': single = SEMI; break;
            case '.': single = DOT; break;
            default: break;
        }
        if (single == null) throw err("未知字符 '" + c + "'", sl, sc);
        return new SqlToken(single, String.valueOf(c), null, sl, sc);
    }

    /**
     * 美元引用块 $$...$$：源码原样传递，不解释反斜杠，可包含引号、分号、换行。
     * 这是把 Z 源码（类/方法）嵌进 SQL 的唯一可靠方式——字符串字面量做不到。
     */
    private SqlToken dollarBlock(int sl, int sc) {
        advance(); advance(); // 吃掉开头 $$
        int start = pos;
        while (pos + 1 < src.length()) {
            if (src.charAt(pos) == '$' && src.charAt(pos + 1) == '$') {
                String body = src.substring(start, pos);
                advance(); advance();
                return new SqlToken(STRING, body, body, sl, sc);
            }
            advance();
        }
        throw err("美元引用块未闭合（缺少结尾 $$）", sl, sc);
    }

    private SqlToken stringLiteral(int sl, int sc) {        advance(); // 开引号
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == '"') {
                advance();
                return new SqlToken(STRING, sb.toString(), sb.toString(), sl, sc);
            }
            if (c == '\\' && pos + 1 < src.length()) {
                advance();
                char e = src.charAt(pos);
                advance();
                if (e == 'n') sb.append('\n');
                else if (e == 'r') sb.append('\r');
                else if (e == 't') sb.append('\t');
                else if (e == '"') sb.append('"');
                else if (e == '\\') sb.append('\\');
                else sb.append('\\').append(e); // 保留 Windows 路径中的单个反斜杠
            } else {
                sb.append(c);
                advance();
            }
        }
        throw err("字符串未闭合", sl, sc);
    }

    private SqlToken charLiteral(int sl, int sc) {
        advance();
        if (pos >= src.length()) throw err("字符字面量未闭合", sl, sc);
        char c = src.charAt(pos);
            if (c == '\\' && pos + 1 < src.length()) {
                advance();
                char e = src.charAt(pos);
                if (e == 'n') c = '\n';
                else if (e == 't') c = '\t';
                else if (e == 'r') c = '\r';
                else if (e == '0') c = '\0';
                else c = e;
            }
        advance();
        if (pos >= src.length() || src.charAt(pos) != '\'') throw err("字符字面量缺少引号", sl, sc);
        advance();
        return new SqlToken(CHAR, String.valueOf(c), c, sl, sc);
    }

    private SqlToken numberLiteral(int sl, int sc) {
        int start = pos;
        while (pos < src.length() && Character.isDigit(src.charAt(pos))) advance();
        boolean floating = false;
        if (pos < src.length() && src.charAt(pos) == '.') {
            floating = true;
            advance();
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) advance();
        }
        char suffix = 0;
        if (pos < src.length()) {
            char s = src.charAt(pos);
            if (s == 'L' || s == 'l' || s == 'F' || s == 'f' || s == 'D' || s == 'd') {
                suffix = s;
                advance();
            }
        }
        String text = src.substring(start, pos);
        Object value;
        if (suffix == 'L' || suffix == 'l') value = Long.parseLong(text.substring(0, text.length() - 1));
        else if (suffix == 'F' || suffix == 'f') value = Float.parseFloat(text.substring(0, text.length() - 1));
        else if (suffix == 'D' || suffix == 'd') value = Double.parseDouble(text.substring(0, text.length() - 1));
        else if (floating) value = Double.parseDouble(text);
        else value = Integer.parseInt(text);
        return new SqlToken(NUMBER, text, value, sl, sc);
    }

    private void advance() {
        if (pos >= src.length()) return;
        char c = src.charAt(pos++);
        if (c == '\n') { line++; col = 1; }
        else col++;
    }

    private IllegalArgumentException err(String msg, int line, int col) {
        return new IllegalArgumentException("SQL " + line + ":" + col + " " + msg);
    }
}