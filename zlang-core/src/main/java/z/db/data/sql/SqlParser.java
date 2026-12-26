package z.db.data.sql;

import z.lang.ZType;
import z.db.data.sql.SqlAst.Command;

import java.util.ArrayList;
import java.util.List;

import static z.db.data.sql.SqlToken.Type.*;

/** SQL 解析器：解析设计文档定义的 DDL / DML / CALL / CTRL 子集。 */
public final class SqlParser {
    private final List<SqlToken> tokens;
    private int pos = 0;

    public SqlParser(List<SqlToken> tokens) {
        this.tokens = tokens;
    }

    public static Command parseOne(String sql) {
        List<SqlToken> tokens = new SqlLexer(sql).scan();
        SqlParser parser = new SqlParser(tokens);
        Command command = parser.parseCommand();
        command.normalized = normalize(sql);
        return command;
    }

    private static String normalize(String sql) {
        return sql.trim().replaceAll("\\s+", " ");
    }

    public Command parseCommand() {
        Command cmd;
        if (match(CREATE)) cmd = parseCreate();
        else if (match(ALTER)) cmd = parseAlter();
        else if (match(DROP)) cmd = parseDrop();
        else if (match(DESCRIBE)) cmd = new SqlAst.DescribeClass(parseClassKeywordName());
        else if (match(SHOW)) cmd = parseShow();
        else if (match(INSERT)) cmd = parseInsert();
        else if (match(SELECT)) cmd = parseSelect();
        else if (match(UPDATE)) cmd = parseUpdate();
        else if (match(DELETE)) cmd = parseDelete();
        else if (match(CALL)) cmd = parseCall();
        else if (match(RUN)) cmd = parseRun();
        else if (match(EXPORT)) cmd = parseExport();
        else if (match(BEGIN)) cmd = new SqlAst.Begin();
        else if (match(COMMIT)) cmd = new SqlAst.Commit();
        else if (match(ROLLBACK)) cmd = new SqlAst.Rollback();
        else if (match(CHECKPOINT)) cmd = new SqlAst.Checkpoint();
        else if (match(EXIT)) cmd = new SqlAst.Exit();
        else throw error(peek(), "未知 SQL 命令");
        match(SEMI);
        if (!is(EOF)) throw error(peek(), "命令结束后有多余内容");
        return cmd;
    }

    private Command parseExport() {
        expect(PROJECT);
        expect(TO);
        String target = expect(STRING).text;
        boolean includeData = false;
        boolean overwrite = false;
        while (!is(SEMI) && !is(EOF)) {
            if (match(INCLUDE)) {
                expect(DATA);
                includeData = true;
            } else if (match(OVERWRITE)) {
                overwrite = true;
            } else {
                throw error(peek(), "未知的 EXPORT 选项");
            }
        }
        return new SqlAst.ExportProject(target, includeData, overwrite);
    }

    private Command parseCreate() {
        boolean replace = false;
        if (match(OSSQL_OR)) {
            expect(REPLACE);
            replace = true;
        }
        expect(CLASS);
        String name = identifier("类名");
        if (match(FROM)) {
            expect(SOURCE);
            String source = expect(STRING).text;
            return new SqlAst.CreateClass(name, replace, source, null);
        }
        expect(LPAREN);
        List<SqlAst.FieldSpec> fields = new ArrayList<>();
        do {
            String fieldName = identifier("名称");
            ZType type = parseType();
            Object defaultValue = null;
            if (match(DEFAULT)) defaultValue = parseLiteral();
            fields.add(new SqlAst.FieldSpec(fieldName, type, defaultValue));
        } while (match(COMMA));
        expect(RPAREN);
        return new SqlAst.CreateClass(name, replace, null, fields);
    }

    private Command parseAlter() {
        expect(CLASS);
        String className = identifier("类名");
        if (match(ADD)) {
            if (match(FIELD)) {
                String name = identifier("名称");
                ZType type = parseType();
                Object defaultValue = null;
                if (match(DEFAULT)) defaultValue = parseLiteral();
                return new SqlAst.AlterClass(className, SqlAst.AlterClass.Action.ADD_FIELD,
                        name, type, defaultValue, null);
            }
            if (match(METHOD)) {
                String name = identifier("方法名");
                expect(IDENT); // AS
                String source = expect(STRING).text;
                return new SqlAst.AlterClass(className, SqlAst.AlterClass.Action.ADD_METHOD,
                        name, null, null, source);
            }
            throw error(peek(), "ALTER ADD 仅支持 FIELD 或 METHOD");
        }
        if (match(REPLACE)) {
            expect(METHOD);
            String name = identifier("方法名");
            expect(IDENT); // AS
            String source = expect(STRING).text;
            return new SqlAst.AlterClass(className, SqlAst.AlterClass.Action.REPLACE_METHOD,
                    name, null, null, source);
        }
        if (match(DROP)) {
            if (match(FIELD)) {
                return new SqlAst.AlterClass(className, SqlAst.AlterClass.Action.DROP_FIELD,
                        identifier("名称"), null, null, null);
            }
            if (match(METHOD)) {
                return new SqlAst.AlterClass(className, SqlAst.AlterClass.Action.DROP_METHOD,
                        identifier("名称"), null, null, null);
            }
            throw error(peek(), "ALTER DROP 仅支持 FIELD 或 METHOD");
        }
        if (match(MODIFY)) {
            expect(FIELD);
            String name = identifier("名称");
            expect(FROM);
            parseType(); // 旧类型仅做语法占位，校验时以实际 schema 为准
            expect(TO);
            ZType newType = parseType();
            return new SqlAst.AlterClass(className, SqlAst.AlterClass.Action.MODIFY_FIELD,
                    name, newType, null, null);
        }
        throw error(peek(), "未知的 ALTER 动作");
    }

    private Command parseDrop() {
        expect(CLASS);
        return new SqlAst.DropClass(identifier("类名"));
    }

    private String parseClassKeywordName() {
        expect(CLASS);
        return identifier("类名");
    }

    private Command parseShow() {
        if (match(CLASSES)) return new SqlAst.ShowClasses();
        if (match(COMMANDS)) return new SqlAst.ShowCommands();
        if (match(STATUS)) return new SqlAst.ShowStatus();
        throw error(peek(), "SHOW 仅支持 CLASSES / COMMANDS / STATUS");
    }

    private Command parseInsert() {
        expect(INTO);
        String className = identifier("类名");
        expect(LPAREN);
        List<String> columns = new ArrayList<>();
        do { columns.add(identifier("列名")); } while (match(COMMA));
        expect(RPAREN);
        expect(VALUES);
        expect(LPAREN);
        List<Object> values = new ArrayList<>();
        do { values.add(parseLiteral()); } while (match(COMMA));
        expect(RPAREN);
        boolean returnOid = false;
        if (match(RETURN)) {
            if (!is(IDENT) || !peek().text.equalsIgnoreCase("OID")) throw error(peek(), "RETURN 仅支持 OID");
            advance();
            returnOid = true;
        }
        if (columns.size() != values.size()) throw error(peek(), "列数与值数不一致");
        return new SqlAst.Insert(className, columns, values, returnOid);
    }

    private Command parseSelect() {
        List<String> columns = new ArrayList<>();
        if (match(STAR)) {
            // 全部列
        } else {
            do {
                if (is(IDENT) && peek().text.equalsIgnoreCase("OID")) {
                    advance();
                    columns.add("OID");
                } else {
                    columns.add(identifier("名称"));
                }
            } while (match(COMMA));
        }
        expect(FROM);
        String className = identifier("名称");
        SqlAst.Expr where = null;
        if (match(WHERE)) where = parseWhere();
        return new SqlAst.Select(className, columns, where);
    }

    private Command parseUpdate() {
        String className = identifier("名称");
        expect(SET);
        List<SqlAst.Assignment> assignments = new ArrayList<>();
        do {
            String field = identifier("名称");
            expect(EQ);
            assignments.add(new SqlAst.Assignment(field, parseLiteral()));
        } while (match(COMMA));
        SqlAst.Expr where = null;
        if (match(WHERE)) where = parseWhere();
        return new SqlAst.Update(className, assignments, where);
    }

    private Command parseDelete() {
        expect(FROM);
        String className = expect(IDENT).text;
        SqlAst.Expr where = null;
        if (match(WHERE)) where = parseWhere();
        return new SqlAst.Delete(className, where);
    }

    private Command parseCall() {
        long oid = ((Number) expect(OID).literal).longValue();
        expect(DOT);
        String method = identifier("方法名");
        expect(LPAREN);
        List<Object> args = new ArrayList<>();
        if (!is(RPAREN)) {
            do { args.add(parseLiteral()); } while (match(COMMA));
        }
        expect(RPAREN);
        return new SqlAst.Call(oid, method, args);
    }

    private Command parseRun() {
        if (match(SOURCE)) {
            String source = expect(STRING).text;
            return new SqlAst.Run(SqlAst.Run.Kind.SOURCE, null, null, new ArrayList<>(), source);
        }
        expect(CLASS);
        String className = identifier("类名");
        String method = null;
        List<Object> args = new ArrayList<>();
        if (match(CALL)) {
            method = identifier("方法名");
            if (match(LPAREN)) {
                if (!is(RPAREN)) {
                    do { args.add(parseLiteral()); } while (match(COMMA));
                }
                expect(RPAREN);
            }
        }
        return new SqlAst.Run(SqlAst.Run.Kind.CLASS, className, method, args, null);
    }

    private SqlAst.Expr parseWhere() {
        SqlAst.Expr left = parsePredicate();
        while (match(AND) || match(OSSQL_OR)) {
            boolean and = previous().type == AND;
            left = new SqlAst.Logic(and, left, parsePredicate());
        }
        return left;
    }

    private SqlAst.Expr parsePredicate() {
        String field;
        if (is(IDENT) && peek().text.equalsIgnoreCase("OID")) {
            advance();
            field = "OID";
        } else {
            field = expect(IDENT).text;
        }
        if (match(IS)) {
            boolean negated = match(NOT);
            expect(NULL);
            return new SqlAst.IsNull(field, negated);
        }
        SqlToken.Type op = peek().type;
        if (op != EQ && op != NE && op != LT && op != LE && op != GT && op != GE) {
            throw error(peek(), "WHERE 需要比较运算符");
        }
        advance();
        Object value = parseLiteral();
        return new SqlAst.Compare(field, op, value);
    }

    private Object parseLiteral() {
        SqlToken t = advance();
        switch (t.type) {
            case NUMBER:
            case STRING:
            case CHAR:
                return normalizeRuntime(t);
            case OID:
                return new z.runtime.ZObject(((Number) t.literal).longValue(), "@ref");
            case TRUE:
                return true;
            case FALSE:
                return false;
            case NULL:
                return null;
            case MINUS: {
                Object inner = parseLiteral();
                if (inner instanceof Integer) return -((Integer) inner);
                if (inner instanceof Long) return -((Long) inner);
                if (inner instanceof Double) return -((Double) inner);
                if (inner instanceof Float) return -((Float) inner);
                throw error(t, "无法取负的字面量");
            }
            default:
                throw error(t, "期望字面量");
        }
    }

    /** 把 SQL 字面量转成 Z2 运行时值：整数按 int，带 L/f/d 后缀按对应类型。 */
    private Object normalizeRuntime(SqlToken t) {
        if (t.type == NUMBER) {
            String text = t.text;
            char last = text.charAt(text.length() - 1);
            if (last == 'L' || last == 'l') return Long.parseLong(text.substring(0, text.length() - 1));
            if (last == 'F' || last == 'f') return Float.parseFloat(text.substring(0, text.length() - 1));
            if (last == 'D' || last == 'd') return Double.parseDouble(text.substring(0, text.length() - 1));
            if (text.contains(".")) return Double.parseDouble(text);
            long value = Long.parseLong(text);
            if (value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) return (int) value;
            return value;
        }
        return t.literal;
    }

    private ZType parseType() {
        SqlToken t = advance();
        String name = t.text.toUpperCase(java.util.Locale.ROOT);
        switch (name) {
            case "BYTE": return ZType.BYTE;
            case "SHORT": return ZType.SHORT;
            case "INT": return ZType.INT;
            case "LONG": return ZType.LONG;
            case "FLOAT": return ZType.FLOAT;
            case "DOUBLE": return ZType.DOUBLE;
            case "CHAR": return ZType.CHAR;
            case "BOOLEAN": return ZType.BOOLEAN;
            default:
                if (t.type == IDENT) return ZType.ref(t.text);
                throw error(t, "未知类型: " + t.text);
        }
    }

    /** 名字位置允许关键字被当标识符（方法/字段常叫 add、set、from 等）。 */
    private String identifier(String what) {
        SqlToken t = peek();
        boolean nameLike = t.text != null && !t.text.isEmpty()
                && (Character.isLetter(t.text.charAt(0)) || t.text.charAt(0) == '_');
        if (t.type != IDENT && !nameLike) throw error(t, "期望 " + what + "，实际 " + t.type);
        advance();
        return t.text;
    }

    private boolean match(SqlToken.Type type) {
        if (is(type)) { advance(); return true; }
        return false;
    }

    private SqlToken expect(SqlToken.Type type) {
        if (!is(type)) throw error(peek(), "期望 " + type + "，实际 " + peek().type);
        return advance();
    }

    private boolean is(SqlToken.Type type) { return peek().type == type; }

    private SqlToken peek() { return tokens.get(pos); }

    private SqlToken previous() { return tokens.get(pos - 1); }

    private SqlToken advance() { return tokens.get(pos++); }

    private IllegalArgumentException error(SqlToken t, String msg) {
        return new IllegalArgumentException("SQL " + t.line + ":" + t.column + " " + msg);
    }
}