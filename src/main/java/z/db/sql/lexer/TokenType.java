package z.db.sql.lexer;

/** Token 类型一次性定死，Parser 只依赖这个枚举，不与具体 SQL 文本耦合。 */
public enum TokenType {
    IDENT,
    INT_LIT,
    STR_LIT,
    KEYWORD,
    LPAREN,
    RPAREN,
    COMMA,
    STAR,
    EQ,
    NE,
    LT,
    GT,
    LE,
    GE,
    SEMI,
    EOF
}
