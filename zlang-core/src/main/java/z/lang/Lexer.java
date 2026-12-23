package z.lang;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class Lexer {
    private static final Map<String, TokenType> KEYWORDS = new HashMap<>();
    private static final Map<String, TokenType> TWO_OPS = new HashMap<>();
    private static final Map<Character, TokenType> SINGLE_OPS = new HashMap<>();

    static {
        TWO_OPS.put("->", TokenType.ARROW);
        TWO_OPS.put("::", TokenType.DOUBLE_COLON);
        TWO_OPS.put("==", TokenType.EQ);
        TWO_OPS.put("!=", TokenType.NE);
        TWO_OPS.put("<=", TokenType.LE);
        TWO_OPS.put(">=", TokenType.GE);
        TWO_OPS.put("&&", TokenType.AND_AND);
        TWO_OPS.put("||", TokenType.OR_OR);
        TWO_OPS.put("<<", TokenType.SHL);
        TWO_OPS.put(">>", TokenType.SHR);
        TWO_OPS.put("+=", TokenType.PLUS_ASSIGN);
        TWO_OPS.put("-=", TokenType.MINUS_ASSIGN);
        TWO_OPS.put("*=", TokenType.STAR_ASSIGN);
        TWO_OPS.put("/=", TokenType.SLASH_ASSIGN);
        TWO_OPS.put("%=", TokenType.PERCENT_ASSIGN);
        TWO_OPS.put("&=", TokenType.AND_ASSIGN);
        TWO_OPS.put("|=", TokenType.OR_ASSIGN);
        TWO_OPS.put("^=", TokenType.XOR_ASSIGN);
        TWO_OPS.put("++", TokenType.INCREMENT);
        TWO_OPS.put("--", TokenType.DECREMENT);

        SINGLE_OPS.put('+', TokenType.PLUS);
        SINGLE_OPS.put('-', TokenType.MINUS);
        SINGLE_OPS.put('*', TokenType.STAR);
        SINGLE_OPS.put('/', TokenType.SLASH);
        SINGLE_OPS.put('%', TokenType.PERCENT);
        SINGLE_OPS.put('<', TokenType.LT);
        SINGLE_OPS.put('>', TokenType.GT);
        SINGLE_OPS.put('!', TokenType.BANG);
        SINGLE_OPS.put('&', TokenType.BIT_AND);
        SINGLE_OPS.put('|', TokenType.BIT_OR);
        SINGLE_OPS.put('^', TokenType.BIT_XOR);
        SINGLE_OPS.put('~', TokenType.BIT_NOT);
        SINGLE_OPS.put('=', TokenType.ASSIGN);
        SINGLE_OPS.put('(', TokenType.LPAREN);
        SINGLE_OPS.put(')', TokenType.RPAREN);
        SINGLE_OPS.put('{', TokenType.LBRACE);
        SINGLE_OPS.put('}', TokenType.RBRACE);
        SINGLE_OPS.put('[', TokenType.LBRACKET);
        SINGLE_OPS.put(']', TokenType.RBRACKET);
        SINGLE_OPS.put(';', TokenType.SEMI);
        SINGLE_OPS.put(',', TokenType.COMMA);
        SINGLE_OPS.put('.', TokenType.DOT);
        SINGLE_OPS.put('?', TokenType.QUESTION);
        SINGLE_OPS.put(':', TokenType.COLON);
        SINGLE_OPS.put('@', TokenType.AT);

        KEYWORDS.put("var", TokenType.VAR);
        KEYWORDS.put("fn", TokenType.FN);
        KEYWORDS.put("public", TokenType.PUBLIC);
        KEYWORDS.put("private", TokenType.PRIVATE);
        KEYWORDS.put("protected", TokenType.PROTECTED);
        KEYWORDS.put("static", TokenType.STATIC);
        KEYWORDS.put("final", TokenType.FINAL);
        KEYWORDS.put("abstract", TokenType.ABSTRACT);
        KEYWORDS.put("volatile", TokenType.VOLATILE);
        KEYWORDS.put("transient", TokenType.TRANSIENT);
        KEYWORDS.put("assert", TokenType.ASSERT);
        KEYWORDS.put("instanceof", TokenType.INSTANCEOF);
        KEYWORDS.put("package", TokenType.PACKAGE);
        KEYWORDS.put("import", TokenType.IMPORT);
        KEYWORDS.put("class", TokenType.CLASS);
        KEYWORDS.put("interface", TokenType.INTERFACE);
        KEYWORDS.put("enum", TokenType.ENUM);
        KEYWORDS.put("switch", TokenType.SWITCH);
        KEYWORDS.put("case", TokenType.CASE);
        KEYWORDS.put("default", TokenType.DEFAULT);
        KEYWORDS.put("extends", TokenType.EXTENDS);
        KEYWORDS.put("implements", TokenType.IMPLEMENTS);
        KEYWORDS.put("extern", TokenType.EXTERN);
        KEYWORDS.put("try", TokenType.TRY);
        KEYWORDS.put("catch", TokenType.CATCH);
        KEYWORDS.put("finally", TokenType.FINALLY);
        KEYWORDS.put("synchronized", TokenType.SYNCHRONIZED);
        KEYWORDS.put("throw", TokenType.THROW);
        KEYWORDS.put("throws", TokenType.THROWS);
        KEYWORDS.put("new", TokenType.NEW);
        KEYWORDS.put("this", TokenType.THIS);
        KEYWORDS.put("super", TokenType.SUPER);
        KEYWORDS.put("null", TokenType.NULL);
        KEYWORDS.put("true", TokenType.TRUE);
        KEYWORDS.put("false", TokenType.FALSE);
        KEYWORDS.put("if", TokenType.IF);
        KEYWORDS.put("else", TokenType.ELSE);
        KEYWORDS.put("while", TokenType.WHILE);
        KEYWORDS.put("for", TokenType.FOR);
        KEYWORDS.put("do", TokenType.DO);
        KEYWORDS.put("break", TokenType.BREAK);
        KEYWORDS.put("continue", TokenType.CONTINUE);
        KEYWORDS.put("return", TokenType.RETURN);
        KEYWORDS.put("print", TokenType.PRINT);
        KEYWORDS.put("byte", TokenType.BYTE);
        KEYWORDS.put("short", TokenType.SHORT);
        KEYWORDS.put("int", TokenType.INT);
        KEYWORDS.put("long", TokenType.LONG);
        KEYWORDS.put("float", TokenType.FLOAT);
        KEYWORDS.put("double", TokenType.DOUBLE);
        KEYWORDS.put("char", TokenType.CHAR);
        KEYWORDS.put("boolean", TokenType.BOOLEAN);
        KEYWORDS.put("void", TokenType.VOID);
    }

    private final String src;
    private int pos = 0;
    private int line = 1;
    private int col = 1;

    public Lexer(String src) {
        this.src = src;
    }

    public List<Token> scan() {
        List<Token> out = new ArrayList<>();
        while (true) {
            skipTrivia();
            if (pos >= src.length()) {
                out.add(new Token(TokenType.EOF, "<eof>", null, line, col));
                return out;
            }
            int startLine = line;
            int startCol = col;
            char c = peek();

            if (Character.isJavaIdentifierStart(c)) {
                int start = pos;
                advance();
                while (pos < src.length() && Character.isJavaIdentifierPart(peek())) advance();
                String word = src.substring(start, pos);
                TokenType type = KEYWORDS.getOrDefault(word, TokenType.IDENT);
                Object lit = null;
                if (type == TokenType.TRUE) lit = Boolean.TRUE;
                if (type == TokenType.FALSE) lit = Boolean.FALSE;
                out.add(new Token(type, word, lit, startLine, startCol));
                continue;
            }

            if (Character.isDigit(c) || (c == '.' && pos + 1 < src.length() && Character.isDigit(src.charAt(pos + 1)))) {
                out.add(readNumber(startLine, startCol));
                continue;
            }

            if (c == '\'') {
                out.add(readChar(startLine, startCol));
                continue;
            }

            if (c == '"') {
                out.add(readString(startLine, startCol));
                continue;
            }

            out.add(readOperator(startLine, startCol));
        }
    }

    private Token readNumber(int sl, int sc) {
        int start = pos;
        boolean isDouble = false;
        boolean isFloat = false;
        boolean isLong = false;

        if (peek() == '0' && pos + 1 < src.length() && (src.charAt(pos + 1) == 'x' || src.charAt(pos + 1) == 'X')) {
            advance();
            advance();
            while (pos < src.length() && (isHex(peek()) || peek() == '_')) advance();
            String text = src.substring(start, pos);
            if (pos < src.length() && (peek() == 'L' || peek() == 'l')) {
                advance();
                isLong = true;
            }
            long value = Long.parseLong(stripUnderscores(text, sl, sc).substring(2), 16);
            return new Token(isLong ? TokenType.LONG_LIT : TokenType.INT_LIT,
                    src.substring(start, pos), isLong ? value : (int) value, sl, sc);
        }

        if (peek() == '0' && pos + 1 < src.length() && (src.charAt(pos + 1) == 'b' || src.charAt(pos + 1) == 'B')) {
            advance();
            advance();
            while (pos < src.length() && (peek() == '0' || peek() == '1' || peek() == '_')) advance();
            String text = src.substring(start, pos);
            if (pos < src.length() && (peek() == 'L' || peek() == 'l')) {
                advance();
                isLong = true;
            }
            long value = Long.parseLong(stripUnderscores(text, sl, sc).substring(2), 2);
            return new Token(isLong ? TokenType.LONG_LIT : TokenType.INT_LIT,
                    src.substring(start, pos), isLong ? value : (int) value, sl, sc);
        }

        if (peek() == '0' && pos + 1 < src.length() && (Character.isDigit(src.charAt(pos + 1)) || src.charAt(pos + 1) == '_')) {
            advance();
            while (pos < src.length() && ((peek() >= '0' && peek() <= '7') || peek() == '_')) advance();
            String text = src.substring(start, pos);
            if (pos < src.length() && (peek() == '8' || peek() == '9')) {
                throw error("非法八进制数字: " + peek(), sl, sc);
            }
            if (pos < src.length() && (peek() == 'L' || peek() == 'l')) {
                advance();
                isLong = true;
            }
            long value = Long.parseLong(stripUnderscores(text, sl, sc).substring(1), 8);
            return new Token(isLong ? TokenType.LONG_LIT : TokenType.INT_LIT,
                    src.substring(start, pos), isLong ? value : (int) value, sl, sc);
        }

        while (pos < src.length() && (Character.isDigit(peek()) || peek() == '_')) advance();
        if (pos < src.length() && peek() == '.') {
            isDouble = true;
            advance();
            while (pos < src.length() && (Character.isDigit(peek()) || peek() == '_')) advance();
        }
        if (pos < src.length() && (peek() == 'e' || peek() == 'E')) {
            isDouble = true;
            advance();
            if (pos < src.length() && (peek() == '+' || peek() == '-')) advance();
            while (pos < src.length() && (Character.isDigit(peek()) || peek() == '_')) advance();
        }
        if (pos < src.length() && (peek() == 'f' || peek() == 'F')) {
            advance();
            isFloat = true;
            isDouble = false;
        } else if (pos < src.length() && (peek() == 'd' || peek() == 'D')) {
            advance();
            isDouble = true;
        } else if (pos < src.length() && (peek() == 'L' || peek() == 'l')) {
            advance();
            isLong = true;
        }

        String text = src.substring(start, pos);
        String numeric = text;
        if (numeric.endsWith("f") || numeric.endsWith("F") || numeric.endsWith("d") || numeric.endsWith("D")
                || numeric.endsWith("l") || numeric.endsWith("L")) {
            numeric = numeric.substring(0, numeric.length() - 1);
        }
        numeric = stripUnderscores(numeric, sl, sc);
        if (isFloat) {
            return new Token(TokenType.FLOAT_LIT, text, Float.parseFloat(numeric), sl, sc);
        }
        if (isDouble) {
            return new Token(TokenType.DOUBLE_LIT, text, Double.parseDouble(numeric), sl, sc);
        }
        if (isLong) {
            return new Token(TokenType.LONG_LIT, text, Long.parseLong(numeric), sl, sc);
        }
        return new Token(TokenType.INT_LIT, text, Integer.parseInt(numeric), sl, sc);
    }

    /** 校验并移除数字字面量中的下划线（Java 规则：只能位于数字之间，不可连续）。 */
    private static String stripUnderscores(String s, int sl, int sc) {
        if (s.indexOf('_') < 0) return s;
        StringBuilder out = new StringBuilder(s.length());
        boolean prevUnderscore = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '_') {
                char before = i > 0 ? s.charAt(i - 1) : 0;
                char after = i + 1 < s.length() ? s.charAt(i + 1) : 0;
                boolean prefixMarker = before == 'x' || before == 'X' || before == 'b' || before == 'B';
                if (i == 0 || i == s.length() - 1 || prevUnderscore || prefixMarker
                        || !Character.isLetterOrDigit(before) || !Character.isLetterOrDigit(after)) {
                    throw new IllegalArgumentException("LEX " + sl + ":" + sc + " 非法的数字下划线: " + s);
                }
                prevUnderscore = true;
            } else {
                out.append(c);
                prevUnderscore = false;
            }
        }
        return out.toString();
    }

    private Token readChar(int sl, int sc) {
        int start = pos;
        advance();
        if (pos >= src.length()) throw error("未闭合的字符字面量", sl, sc);
        char value;
        if (peek() == '\\') {
            advance();
            if (pos >= src.length()) throw error("未闭合的转义字符", sl, sc);
            char e = advance();
            switch (e) {
                case 'n': value = '\n'; break;
                case 't': value = '\t'; break;
                case 'r': value = '\r'; break;
                case '0': value = '\0'; break;
                case '\\': value = '\\'; break;
                case '\'': value = '\''; break;
                case '"': value = '"'; break;
                case 'u':
                    if (pos + 4 > src.length()) throw error("unicode 转义不完整", sl, sc);
                    String hex = src.substring(pos, pos + 4);
                    pos += 4;
                    col += 4;
                    value = (char) Integer.parseInt(hex, 16);
                    break;
                default: value = e;
            }
        } else {
            value = advance();
        }
        if (pos >= src.length() || peek() != '\'') throw error("字符字面量缺少结尾引号", sl, sc);
        advance();
        return new Token(TokenType.CHAR_LIT, src.substring(start, pos), value, sl, sc);
    }

    private Token readString(int sl, int sc) {
        int start = pos;
        advance();
        StringBuilder value = new StringBuilder();
        while (pos < src.length() && peek() != '"') {
            if (peek() == '\\') {
                advance();
                if (pos >= src.length()) throw error("未闭合的转义字符", sl, sc);
                char e = advance();
                switch (e) {
                    case 'n': value.append('\n'); break;
                    case 't': value.append('\t'); break;
                    case 'r': value.append('\r'); break;
                    case '\\': value.append('\\'); break;
                    case '"': value.append('"'); break;
                    default: value.append(e);
                }
            } else {
                value.append(advance());
            }
        }
        if (pos >= src.length()) throw error("未闭合的字符串字面量", sl, sc);
        advance();
        return new Token(TokenType.STRING_LIT, src.substring(start, pos), value.toString(), sl, sc);
    }

    private Token readOperator(int sl, int sc) {
        String three = pos + 3 <= src.length() ? src.substring(pos, pos + 3) : "";
        if (three.equals("...")) return op(three, TokenType.ELLIPSIS, sl, sc, 3);
        if (three.equals(">>>=")) return op(three, TokenType.USHR_ASSIGN, sl, sc, 4);
        if (three.equals(">>>")) return op(three, TokenType.USHR, sl, sc, 3);

        String two = pos + 2 <= src.length() ? src.substring(pos, pos + 2) : "";
        TokenType t = TWO_OPS.get(two);
        if (t != null) return op(two, t, sl, sc, 2);

        char c = advance();
        TokenType single = SINGLE_OPS.get(c);
        if (single == null) throw error("未知字符 '" + c + "'", sl, sc);
        return new Token(single, String.valueOf(c), null, sl, sc);
    }

    private Token op(String text, TokenType type, int sl, int sc, int length) {
        for (int i = 0; i < length; i++) advance();
        return new Token(type, text, null, sl, sc);
    }

    private void skipTrivia() {
        while (pos < src.length()) {
            char c = peek();
            if (Character.isWhitespace(c)) {
                advance();
            } else if (c == '/' && pos + 1 < src.length() && src.charAt(pos + 1) == '/') {
                while (pos < src.length() && peek() != '\n') advance();
            } else if (c == '/' && pos + 1 < src.length() && src.charAt(pos + 1) == '*') {
                advance();
                advance();
                while (pos + 1 < src.length() && !(peek() == '*' && src.charAt(pos + 1) == '/')) advance();
                if (pos + 1 >= src.length()) throw error("未闭合的块注释", line, col);
                advance();
                advance();
            } else {
                return;
            }
        }
    }

    private boolean isHex(char c) {
        return Character.isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    private char peek() {
        return src.charAt(pos);
    }

    private char advance() {
        char c = src.charAt(pos++);
        if (c == '\n') {
            line++;
            col = 1;
        } else {
            col++;
        }
        return c;
    }

    private IllegalArgumentException error(String message, int l, int c) {
        return new IllegalArgumentException("LEX " + l + ":" + c + " " + message);
    }
}
