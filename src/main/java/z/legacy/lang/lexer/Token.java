package z.legacy.lang.lexer;

/** 词法单元：记录类型、原文、整数字面量值与源码位置。 */
public final class Token {
    public final TokenType type;
    public final String text;
    public final int intValue;
    public final int line;
    public final int col;

    public Token(TokenType type, String text, int line, int col) {
        this(type, text, 0, line, col);
    }

    public Token(TokenType type, String text, int intValue, int line, int col) {
        this.type = type;
        this.text = text;
        this.intValue = intValue;
        this.line = line;
        this.col = col;
    }

    @Override
    public String toString() {
        return type + "(" + text + ")@" + line + ":" + col;
    }
}
