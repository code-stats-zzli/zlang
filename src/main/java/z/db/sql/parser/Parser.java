package z.db.sql.parser;

import z.db.common.Column;
import z.db.common.DataType;
import z.db.common.Value;
import z.db.common.ZdbException;
import z.db.sql.ast.BeginStmt;
import z.db.sql.ast.BinaryOp;
import z.db.sql.ast.ColumnRef;
import z.db.sql.ast.CommitStmt;
import z.db.sql.ast.CreateTableStmt;
import z.db.sql.ast.DeleteStmt;
import z.db.sql.ast.Expression;
import z.db.sql.ast.InsertStmt;
import z.db.sql.ast.Literal;
import z.db.sql.ast.RollbackStmt;
import z.db.sql.ast.SelectStmt;
import z.db.sql.ast.Statement;
import z.db.sql.ast.UpdateStmt;
import z.db.sql.lexer.Lexer;
import z.db.sql.lexer.Token;
import z.db.sql.lexer.TokenType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 递归下降 Parser。支持 zdb 0.1.0 的 SQL 子集：
 *
 * <pre>
 *   CREATE TABLE name (col type [PRIMARY KEY], ...)
 *   INSERT INTO name VALUES (v, ...)
 *   SELECT * | col, ... | COUNT(*) FROM name [WHERE expr]
 *   UPDATE name SET col = v, ... [WHERE expr]
 *   DELETE FROM name [WHERE expr]
 *   BEGIN | COMMIT | ROLLBACK
 *
 *   expr    := orExpr
 *   orExpr  := andExpr (OR andExpr)*
 *   andExpr := comparison (AND comparison)*
 *   compare := factor ((=|&lt;&gt;|!=|&lt;|&gt;|&lt;=|&gt;=) factor)?
 *   factor  := IDENT | LITERAL | ( expr )
 * </pre>
 *
 * <p>数字字面量统一解析成 BIGINT Value，INSERT 时由执行器按列类型 castTo；
 * 这样 Parser 不需要提前知道表结构。</p>
 */
public final class Parser {
    private final Lexer lexer;
    private Token current;
    private Token lookahead;

    public Parser(Lexer lexer) {
        this.lexer = lexer;
        this.current = lexer.next();
        this.lookahead = lexer.next();
    }

    /** 解析一段 SQL 文本中分号分隔的所有语句；空语句会被忽略。 */
    public List<Statement> parseAll() {
        List<Statement> statements = new ArrayList<>();
        while (!current.is(TokenType.EOF)) {
            if (current.is(TokenType.SEMI)) {
                advance();
                continue;
            }
            statements.add(parseStatement());
            if (current.is(TokenType.SEMI)) {
                advance();
            }
        }
        return statements;
    }

    /** 只解析一条语句，便于单元测试断言 AST。 */
    public Statement parseStatement() {
        if (current.isKeyword("CREATE")) {
            return parseCreateTable();
        }
        if (current.isKeyword("INSERT")) {
            return parseInsert();
        }
        if (current.isKeyword("SELECT")) {
            return parseSelect();
        }
        if (current.isKeyword("UPDATE")) {
            return parseUpdate();
        }
        if (current.isKeyword("DELETE")) {
            return parseDelete();
        }
        if (current.isKeyword("BEGIN")) {
            advance();
            return new BeginStmt();
        }
        if (current.isKeyword("COMMIT")) {
            advance();
            return new CommitStmt();
        }
        if (current.isKeyword("ROLLBACK")) {
            advance();
            return new RollbackStmt();
        }
        throw syntaxError("期望 CREATE/INSERT/SELECT/UPDATE/DELETE/BEGIN/COMMIT/ROLLBACK，实际是 " + current);
    }

    // ------------------------------------------------------------------ DDL / DML

    private Statement parseCreateTable() {
        expectKeyword("CREATE");
        expectKeyword("TABLE");
        String table = expectIdent().text();
        expect(TokenType.LPAREN, "(");
        List<Column> columns = new ArrayList<>();
        do {
            columns.add(parseColumnDef());
        } while (accept(TokenType.COMMA));
        expect(TokenType.RPAREN, ")");
        return new CreateTableStmt(table, columns);
    }

    private Column parseColumnDef() {
        String name = expectIdent().text();
        Token typeToken = current;
        advance();
        DataType type;
        int length = 0;
        if (typeToken.is(TokenType.KEYWORD)) {
            String word = typeToken.text().toUpperCase(Locale.ROOT);
            if ("VARCHAR".equals(word) || "STRING".equals(word)) {
                type = DataType.VARCHAR;
                expect(TokenType.LPAREN, "(");
                Token n = expect(TokenType.INT_LIT, "VARCHAR 长度");
                length = Integer.parseInt(n.text());
                expect(TokenType.RPAREN, ")");
                if (length <= 0) {
                    throw syntaxError("VARCHAR 长度必须为正整数");
                }
            } else {
                type = DataType.fromSql(word);
            }
        } else {
            throw syntaxError("期望数据类型，实际是 " + typeToken);
        }
        boolean primaryKey = false;
        if (acceptKeyword("PRIMARY")) {
            expectKeyword("KEY");
            primaryKey = true;
        }
        return new Column(name, type, length, primaryKey);
    }

    private Statement parseInsert() {
        expectKeyword("INSERT");
        expectKeyword("INTO");
        String table = expectIdent().text();
        expectKeyword("VALUES");
        expect(TokenType.LPAREN, "(");
        List<Value> values = new ArrayList<>();
        if (!current.is(TokenType.RPAREN)) {
            do {
                values.add(parseLiteral());
            } while (accept(TokenType.COMMA));
        }
        expect(TokenType.RPAREN, ")");
        return new InsertStmt(table, values);
    }

    private Statement parseSelect() {
        expectKeyword("SELECT");
        List<String> columns = new ArrayList<>();
        String aggregate = null;
        String aggregateArg = null;
        if (current.isKeyword("COUNT")) {
            advance();
            expect(TokenType.LPAREN, "(");
            if (current.is(TokenType.STAR)) {
                aggregateArg = "*";
                advance();
            } else {
                aggregateArg = expectIdent().text();
            }
            expect(TokenType.RPAREN, ")");
            aggregate = "COUNT";
        } else if (!current.is(TokenType.STAR)) {
            do {
                columns.add(expectIdent().text());
            } while (accept(TokenType.COMMA));
        } else {
            advance();
        }
        expectKeyword("FROM");
        String table = expectIdent().text();
        Expression where = null;
        if (acceptKeyword("WHERE")) {
            where = parseOr();
        }
        return new SelectStmt(columns, table, where, aggregate, aggregateArg);
    }

    private Statement parseUpdate() {
        expectKeyword("UPDATE");
        String table = expectIdent().text();
        expectKeyword("SET");
        Map<String, Value> assignments = new LinkedHashMap<>();
        do {
            String column = expectIdent().text();
            expect(TokenType.EQ, "=");
            assignments.put(column, parseLiteral());
        } while (accept(TokenType.COMMA));
        Expression where = null;
        if (acceptKeyword("WHERE")) {
            where = parseOr();
        }
        return new UpdateStmt(table, assignments, where);
    }

    private Statement parseDelete() {
        expectKeyword("DELETE");
        expectKeyword("FROM");
        String table = expectIdent().text();
        Expression where = null;
        if (acceptKeyword("WHERE")) {
            where = parseOr();
        }
        return new DeleteStmt(table, where);
    }

    // ------------------------------------------------------------------ expressions

    private Expression parseOr() {
        Expression expr = parseAnd();
        while (current.isKeyword("OR")) {
            advance();
            expr = new BinaryOp(BinaryOp.Op.OR, expr, parseAnd());
        }
        return expr;
    }

    private Expression parseAnd() {
        Expression expr = parseComparison();
        while (current.isKeyword("AND")) {
            advance();
            expr = new BinaryOp(BinaryOp.Op.AND, expr, parseComparison());
        }
        return expr;
    }

    private Expression parseComparison() {
        Expression left = parseFactor();
        BinaryOp.Op op = null;
        switch (current.type()) {
            case EQ:
                op = BinaryOp.Op.EQ;
                break;
            case NE:
                op = BinaryOp.Op.NE;
                break;
            case LT:
                op = BinaryOp.Op.LT;
                break;
            case GT:
                op = BinaryOp.Op.GT;
                break;
            case LE:
                op = BinaryOp.Op.LE;
                break;
            case GE:
                op = BinaryOp.Op.GE;
                break;
            default:
                break;
        }
        if (op != null) {
            advance();
            return new BinaryOp(op, left, parseFactor());
        }
        return left;
    }

    private Expression parseFactor() {
        if (current.is(TokenType.IDENT)) {
            String name = current.text();
            advance();
            return new ColumnRef(name);
        }
        if (current.is(TokenType.LPAREN)) {
            advance();
            Expression inner = parseOr();
            expect(TokenType.RPAREN, ")");
            return inner;
        }
        if (current.is(TokenType.INT_LIT) || current.is(TokenType.STR_LIT)
                || current.isKeyword("TRUE") || current.isKeyword("FALSE")) {
            return new Literal(parseLiteral());
        }
        throw syntaxError("期望标识符/字面量/(表达式)，实际是 " + current);
    }

    private Value parseLiteral() {
        Token t = current;
        switch (t.type()) {
            case INT_LIT:
                advance();
                try {
                    return Value.ofLong(Long.parseLong(t.text()));
                } catch (NumberFormatException e) {
                    throw syntaxError("整数字面量越界: " + t.text());
                }
            case STR_LIT:
                advance();
                return Value.ofVarchar(t.text());
            case KEYWORD:
                if (t.isKeyword("TRUE") || t.isKeyword("FALSE")) {
                    advance();
                    return Value.ofBoolean(t.isKeyword("TRUE"));
                }
                if (t.isKeyword("NULL")) {
                    throw syntaxError("0.1.0 暂不支持 NULL");
                }
                // 类型名等关键字可以在 WHERE 中当列名使用（如 column 名为 int 时）
                advance();
                return Value.ofVarchar(t.text());
            default:
                throw syntaxError("期望字面量，实际是 " + t);
        }
    }

    // ------------------------------------------------------------------ token helpers

    private void advance() {
        current = lookahead;
        lookahead = lexer.next();
    }

    private boolean accept(TokenType type) {
        if (current.is(type)) {
            advance();
            return true;
        }
        return false;
    }

    private boolean acceptKeyword(String word) {
        if (current.isKeyword(word)) {
            advance();
            return true;
        }
        return false;
    }

    private Token expect(TokenType type, String description) {
        Token t = current;
        if (!t.is(type)) {
            throw syntaxError("期望 " + description + "，实际是 " + t);
        }
        advance();
        return t;
    }

    private Token expectIdent() {
        return expect(TokenType.IDENT, "标识符");
    }

    private void expectKeyword(String word) {
        Token t = current;
        if (!t.isKeyword(word)) {
            throw syntaxError("期望关键字 " + word + "，实际是 " + t);
        }
        advance();
    }

    private ZdbException syntaxError(String message) {
        return new ZdbException("语法错误 @ " + current.pos() + ": " + message);
    }
}
