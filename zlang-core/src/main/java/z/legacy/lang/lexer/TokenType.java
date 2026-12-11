package z.legacy.lang.lexer;

public enum TokenType {
    // 关键字
    FN, VAR, CLASS, IF, ELSE, WHILE, RETURN, TRUE, FALSE, THIS, NEW,
    INT, BOOL, VOID, PRINT,
    // 标识符与字面量
    IDENT, INT_LIT,
    // 运算符
    PLUS, MINUS, STAR, SLASH, PERCENT,
    EQEQ, NEQ, LT, LE, GT, GE, ANDAND, OROR, BANG, ASSIGN, ARROW, DOT,
    // 分隔符
    LPAREN, RPAREN, LBRACE, RBRACE, SEMI, COMMA, COLON,
    // 结束
    EOF
}
