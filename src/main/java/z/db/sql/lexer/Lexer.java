package z.db.sql.lexer;

import z.db.common.ZdbException;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 手写单字符前瞻词法分析器。
 *
 * <p>支持：标识符/关键字（大小写不敏感）、整数字面量、单引号字符串（'' 转义）、
 * 比较运算符（= &lt;&gt; != &lt; &gt; &lt;= &gt;=）、括号/逗号/星号/分号、
 * {@code --} 行注释与 C 风格块注释。字符串字面量的 text 已去掉外层引号。</p>
 */
public final class Lexer {
    private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
            "CREATE", "TABLE", "INSERT", "INTO", "VALUES", "SELECT", "FROM", "WHERE",
            "UPDATE", "SET", "DELETE", "PRIMARY", "KEY", "AND", "OR", "NOT",
            "INT", "INTEGER", "BIGINT", "VARCHAR", "BOOLEAN", "BOOL", "STRING",
            "BEGIN", "COMMIT", "ROLLBACK", "COUNT", "AS", "TRUE", "FALSE", "NULL"
    ));

    private final String sql;
    private int pos;

    public Lexer(String sql) {
        this.sql = sql == null ? "" : sql;
    }

    /** 返回下一个 Token；读到末尾后持续返回 EOF。 */
    public Token next() {
        skipIgnored();
        int start = pos;
        if (pos >= sql.length()) {
            return new Token(TokenType.EOF, "<EOF>", start);
        }
        char c = peek();
        if (Character.isLetter(c) || c == '_') {
            return readWord();
        }
        if (Character.isDigit(c)) {
            return readNumber();
        }
        if (c == '\'') {
            return readString();
        }
        if (c == '"') {
            return readQuotedIdent();
        }
        pos++;
        switch (c) {
            case '(':
                return new Token(TokenType.LPAREN, "(", start);
            case ')':
                return new Token(TokenType.RPAREN, ")", start);
            case ',':
                return new Token(TokenType.COMMA, ",", start);
            case '*':
                return new Token(TokenType.STAR, "*", start);
            case ';':
                return new Token(TokenType.SEMI, ";", start);
            case '=':
                return new Token(TokenType.EQ, "=", start);
            case '<':
                if (peek() == '=') {
                    pos++;
                    return new Token(TokenType.LE, "<=", start);
                }
                if (peek() == '>') {
                    pos++;
                    return new Token(TokenType.NE, "<>", start);
                }
                return new Token(TokenType.LT, "<", start);
            case '>':
                if (peek() == '=') {
                    pos++;
                    return new Token(TokenType.GE, ">=", start);
                }
                return new Token(TokenType.GT, ">", start);
            case '!':
                if (peek() == '=') {
                    pos++;
                    return new Token(TokenType.NE, "!=", start);
                }
                throw error(start, "孤立的 '!'，是否想写 '!=' ?");
            default:
                throw error(start, "无法识别的字符: '" + c + "'");
        }
    }

    private Token readWord() {
        int start = pos;
        while (pos < sql.length()) {
            char c = sql.charAt(pos);
            if (Character.isLetterOrDigit(c) || c == '_') {
                pos++;
            } else {
                break;
            }
        }
        String word = sql.substring(start, pos);
        String upper = word.toUpperCase(Locale.ROOT);
        if (KEYWORDS.contains(upper)) {
            return new Token(TokenType.KEYWORD, upper, start);
        }
        return new Token(TokenType.IDENT, word, start);
    }

    private Token readNumber() {
        int start = pos;
        while (pos < sql.length() && Character.isDigit(sql.charAt(pos))) {
            pos++;
        }
        // 0.1.0 暂不支持小数；遇到 '.' 时交由 Parser 报语法错误，而不是静默吞掉。
        return new Token(TokenType.INT_LIT, sql.substring(start, pos), start);
    }

    private Token readString() {
        int start = pos++;
        StringBuilder sb = new StringBuilder();
        boolean closed = false;
        while (pos < sql.length()) {
            char c = sql.charAt(pos++);
            if (c == '\'') {
                if (pos < sql.length() && sql.charAt(pos) == '\'') {
                    sb.append('\''); // SQL 标准转义：'' 表示一个单引号
                    pos++;
                } else {
                    closed = true;
                    break;
                }
            } else {
                sb.append(c);
            }
        }
        if (!closed) {
            throw error(start, "字符串字面量没有闭合的单引号");
        }
        return new Token(TokenType.STR_LIT, sb.toString(), start);
    }

    private Token readQuotedIdent() {
        int start = pos++;
        StringBuilder sb = new StringBuilder();
        boolean closed = false;
        while (pos < sql.length()) {
            char c = sql.charAt(pos++);
            if (c == '"') {
                if (pos < sql.length() && sql.charAt(pos) == '"') {
                    sb.append('"');
                    pos++;
                } else {
                    closed = true;
                    break;
                }
            } else {
                sb.append(c);
            }
        }
        if (!closed) {
            throw error(start, "引用标识符没有闭合的双引号");
        }
        return new Token(TokenType.IDENT, sb.toString(), start);
    }

    private void skipIgnored() {
        while (pos < sql.length()) {
            char c = sql.charAt(pos);
            if (Character.isWhitespace(c)) {
                pos++;
                continue;
            }
            if (c == '-' && pos + 1 < sql.length() && sql.charAt(pos + 1) == '-') {
                pos += 2;
                while (pos < sql.length() && sql.charAt(pos) != '\n' && sql.charAt(pos) != '\r') {
                    pos++;
                }
                continue;
            }
            if (c == '/' && pos + 1 < sql.length() && sql.charAt(pos + 1) == '*') {
                int begin = pos;
                pos += 2;
                boolean done = false;
                while (pos + 1 < sql.length()) {
                    if (sql.charAt(pos) == '*' && sql.charAt(pos + 1) == '/') {
                        pos += 2;
                        done = true;
                        break;
                    }
                    pos++;
                }
                if (!done) {
                    throw error(begin, "块注释没有闭合");
                }
                continue;
            }
            break;
        }
    }

    private char peek() {
        return sql.charAt(pos);
    }

    private ZdbException error(int pos, String message) {
        return new ZdbException("词法错误 @ " + pos + ": " + message);
    }
}
