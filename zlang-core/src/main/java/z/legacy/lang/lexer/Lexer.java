package z.legacy.lang.lexer;

import z.legacy.compiler.ZCompileException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 字符流 -> Token 流。
 * 借鉴 omni-dev 表达式框架的分层设计：词法层独立、记录位置、显式 EOF。
 */
public final class Lexer {
    private static final Map<String, TokenType> KEYWORDS = new HashMap<>();

    static {
        KEYWORDS.put("fn", TokenType.FN);
        KEYWORDS.put("var", TokenType.VAR);
        KEYWORDS.put("class", TokenType.CLASS);
        KEYWORDS.put("if", TokenType.IF);
        KEYWORDS.put("else", TokenType.ELSE);
        KEYWORDS.put("while", TokenType.WHILE);
        KEYWORDS.put("return", TokenType.RETURN);
        KEYWORDS.put("true", TokenType.TRUE);
        KEYWORDS.put("false", TokenType.FALSE);
        KEYWORDS.put("this", TokenType.THIS);
        KEYWORDS.put("new", TokenType.NEW);
        KEYWORDS.put("int", TokenType.INT);
        KEYWORDS.put("bool", TokenType.BOOL);
        KEYWORDS.put("void", TokenType.VOID);
        KEYWORDS.put("print", TokenType.PRINT);
    }

    private final String src;
    private int pos = 0;
    private int line = 1;
    private int col = 1;

    public Lexer(String src) {
        this.src = src;
    }

    public List<Token> tokenize() {
        List<Token> tokens = new ArrayList<>();
        while (pos < src.length()) {
            char c = src.charAt(pos);

            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                advance();
                continue;
            }
            if (c == '/' && peek(1) == '/') {
                skipLineComment();
                continue;
            }
            if (c == '/' && peek(1) == '*') {
                skipBlockComment();
                continue;
            }

            int l = line;
            int cc = col;

            if (Character.isLetter(c) || c == '_') {
                tokens.add(scanIdentifier(l, cc));
                continue;
            }
            if (Character.isDigit(c)) {
                tokens.add(scanNumber(l, cc));
                continue;
            }

            String two = String.valueOf(c) + peek(1);
            TokenType twoType = twoChar(two);
            if (twoType != null) {
                advance();
                advance();
                tokens.add(new Token(twoType, two, l, cc));
                continue;
            }

            TokenType oneType = singleChar(c);
            if (oneType != null) {
                advance();
                tokens.add(new Token(oneType, String.valueOf(c), l, cc));
                continue;
            }

            throw new ZCompileException("未知字符 '" + c + "'", l, cc);
        }
        tokens.add(new Token(TokenType.EOF, "<EOF>", line, col));
        return tokens;
    }

    private static TokenType twoChar(String s) {
        switch (s) {
            case "==": return TokenType.EQEQ;
            case "!=": return TokenType.NEQ;
            case "<=": return TokenType.LE;
            case ">=": return TokenType.GE;
            case "&&": return TokenType.ANDAND;
            case "||": return TokenType.OROR;
            case "->": return TokenType.ARROW;
            default: return null;
        }
    }

    private static TokenType singleChar(char c) {
        switch (c) {
            case '+': return TokenType.PLUS;
            case '-': return TokenType.MINUS;
            case '*': return TokenType.STAR;
            case '/': return TokenType.SLASH;
            case '%': return TokenType.PERCENT;
            case '<': return TokenType.LT;
            case '>': return TokenType.GT;
            case '!': return TokenType.BANG;
            case '=': return TokenType.ASSIGN;
            case '.': return TokenType.DOT;
            case '(': return TokenType.LPAREN;
            case ')': return TokenType.RPAREN;
            case '{': return TokenType.LBRACE;
            case '}': return TokenType.RBRACE;
            case ';': return TokenType.SEMI;
            case ',': return TokenType.COMMA;
            case ':': return TokenType.COLON;
            default: return null;
        }
    }

    private Token scanIdentifier(int l, int cc) {
        int start = pos;
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (Character.isLetterOrDigit(c) || c == '_') {
                advance();
            } else {
                break;
            }
        }
        String text = src.substring(start, pos);
        TokenType type = KEYWORDS.get(text);
        return new Token(type == null ? TokenType.IDENT : type, text, l, cc);
    }

    private Token scanNumber(int l, int cc) {
        int start = pos;
        while (pos < src.length() && Character.isDigit(src.charAt(pos))) {
            advance();
        }
        String text = src.substring(start, pos);
        int value;
        try {
            value = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new ZCompileException("整数字面量超出 32 位有符号范围: " + text, l, cc);
        }
        return new Token(TokenType.INT_LIT, text, value, l, cc);
    }

    private void skipLineComment() {
        while (pos < src.length() && src.charAt(pos) != '\n') {
            advance();
        }
    }

    private void skipBlockComment() {
        int l = line;
        int cc = col;
        advance(); // '/'
        advance(); // '*'
        while (pos < src.length()) {
            if (src.charAt(pos) == '*' && peek(1) == '/') {
                advance();
                advance();
                return;
            }
            advance();
        }
        throw new ZCompileException("未闭合的块注释", l, cc);
    }

    private char peek(int offset) {
        int i = pos + offset;
        return i < src.length() ? src.charAt(i) : '\0';
    }

    private void advance() {
        char c = src.charAt(pos++);
        if (c == '\n') {
            line++;
            col = 1;
        } else {
            col++;
        }
    }
}
