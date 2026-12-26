package z.db.data.sql;

public final class SqlToken {
    public enum Type {
        IDENT, NUMBER, STRING, CHAR, OID,
        CREATE, OR, REPLACE, CLASS, FROM, SOURCE, ALTER, ADD, DROP, MODIFY,
        FIELD, METHOD, TO, DEFAULT, USING, SHOW, CLASSES, DESCRIBE, INSERT,
        INTO, VALUES, RETURN, SELECT, UPDATE, SET, DELETE, WHERE, AND, OSSQL_OR,
        NOT, NULL, IS,         CALL, RUN, BEGIN, COMMIT, ROLLBACK, CHECKPOINT, COMMANDS,
        STATUS, EXIT, ASC, DESC, LIMIT, ORDER, BY, TRUE, FALSE,
        EXPORT, PROJECT, INCLUDE, DATA, OVERWRITE,
        EQ, NE, LT, LE, GT, GE, PLUS, MINUS, STAR, SLASH, PERCENT,
        LPAREN, RPAREN, COMMA, SEMI, DOT, EOF
    }

    public final Type type;
    public final String text;
    public final Object literal;
    public final int line;
    public final int column;

    public SqlToken(Type type, String text, Object literal, int line, int column) {
        this.type = type;
        this.text = text;
        this.literal = literal;
        this.line = line;
        this.column = column;
    }

    @Override
    public String toString() {
        return type + "(" + text + ")@" + line + ":" + column;
    }
}