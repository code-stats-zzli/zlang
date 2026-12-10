package z.db.sql.lexer;

/** 词法单元：类型 + 文本 + 在原始 SQL 中的起始位置。 */
public final class Token {
    private final TokenType type;
    private final String text;
    private final int pos;

    public Token(TokenType type, String text, int pos) {
        this.type = type;
        this.text = text;
        this.pos = pos;
    }

    public TokenType type() {
        return type;
    }

    public String text() {
        return text;
    }

    public int pos() {
        return pos;
    }

    public boolean is(TokenType t) {
        return type == t;
    }

    public boolean isKeyword(String word) {
        return type == TokenType.KEYWORD && text.equalsIgnoreCase(word);
    }

    @Override
    public String toString() {
        return type + "(" + text + ")@" + pos;
    }
}
