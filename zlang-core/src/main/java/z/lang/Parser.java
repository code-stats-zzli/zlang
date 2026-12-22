package z.lang;

import z.lang.ast.Ast;

import java.util.ArrayList;
import java.util.List;

public final class Parser {
    private final List<Token> tokens;
    private int pos = 0;

    public Parser(List<Token> tokens) {
        this.tokens = tokens;
    }

    public static Ast.Program parse(String source) {
        return new Parser(new Lexer(source).scan()).parseProgram();
    }

    public Ast.Program parseProgram() {
        List<Ast.ClassDecl> classes = new ArrayList<>();
        List<Ast.MethodDecl> functions = new ArrayList<>();
        int entryCount = 0;
        while (!is(TokenType.EOF)) {
            int modifiers = parseModifiers();
            if (is(TokenType.CLASS)) {
                Ast.ClassDecl cls = parseClass(modifiers);
                classes.add(cls);
            } else if (is(TokenType.FN)) {
                // v1 兼容语法：fn name(params) -> type { ... }，顶层函数隐含 static
                Ast.MethodDecl fn = parseV1Function(modifiers | MOD_STATIC);
                functions.add(fn);
                if (fn.name.equals("main")) entryCount++;
            } else {
                Ast.MethodDecl fn = parseMethodOrFunction(null, modifiers);
                functions.add(fn);
                if (fn.name.equals("main") && fn.isStatic) entryCount++;
            }
        }
        if (entryCount > 1) throw error(previous(), "main 入口重复");
        return new Ast.Program(classes, functions);
    }

    private Ast.ClassDecl parseClass(int modifiers) {
        expect(TokenType.CLASS);
        Token name = expect(TokenType.IDENT);
        expect(TokenType.LBRACE);
        List<Ast.FieldDecl> fields = new ArrayList<>();
        List<Ast.MethodDecl> methods = new ArrayList<>();
        Ast.ConstructorDecl constructor = null;
        while (!is(TokenType.RBRACE)) {
            if (is(TokenType.EOF)) throw error(peek(), "类缺少 }");
            int memberMods = parseModifiers();
            if (is(TokenType.IDENT) && peek().text.equals(name.text) && peek(1).type == TokenType.LPAREN) {
                if (constructor != null) throw error(peek(), "构造器重复");
                constructor = parseConstructor();
                continue;
            }
            // v1 兼容语法：fn name(params) -> type { ... } 为实例方法
            if (is(TokenType.FN)) {
                Ast.MethodDecl m = parseV1Function(memberMods);
                methods.add(m);
                continue;
            }
            // v1 兼容语法：var name: type = init; 为字段
            if (is(TokenType.VAR)) {
                Ast.FieldDecl f = parseV1Field(memberMods);
                fields.add(f);
                continue;
            }
            ZType type = parseType();
            Token memberName = expect(TokenType.IDENT);
            if (is(TokenType.LPAREN)) {
                Ast.MethodDecl method = parseMethodTail(memberName, type, memberMods);
                methods.add(method);
                if (method.name.equals("main")) throw error(memberName, "main 必须是顶层函数");
            } else {
                boolean isPrivate = (memberMods & MOD_PRIVATE) != 0;
                do {
                    Ast.Expr init = null;
                    if (match(TokenType.ASSIGN)) init = parseExpression();
                    fields.add(new Ast.FieldDecl(memberName.text, type, init, isPrivate));
                    if (match(TokenType.COMMA)) {
                        memberName = expect(TokenType.IDENT);
                    } else {
                        break;
                    }
                } while (true);
                expect(TokenType.SEMI);
            }
        }
        expect(TokenType.RBRACE);
        return new Ast.ClassDecl(name.text, fields, methods, constructor);
    }

    // ---------- v1 兼容语法：fn / var / -> ----------

    /** fn name(p1: T1, ...) -> R { ... }；无 -> 时返回 void。 */
    private Ast.MethodDecl parseV1Function(int modifiers) {
        expect(TokenType.FN);
        Token name = expect(TokenType.IDENT);
        List<Ast.Param> params = parseV1Params();
        ZType returnType = match(TokenType.ARROW) ? parseType() : ZType.VOID;
        Ast.Block body = parseBlock();
        return new Ast.MethodDecl(name.text, returnType, params, body,
                (modifiers & MOD_STATIC) != 0, (modifiers & MOD_PRIVATE) != 0, name);
    }

    /** var name: type [= init]; */
    private Ast.FieldDecl parseV1Field(int modifiers) {
        expect(TokenType.VAR);
        Token name = expect(TokenType.IDENT);
        expect(TokenType.COLON);
        ZType type = parseType();
        Ast.Expr init = match(TokenType.ASSIGN) ? parseExpression() : null;
        expect(TokenType.SEMI);
        return new Ast.FieldDecl(name.text, type, init, (modifiers & MOD_PRIVATE) != 0);
    }

    /** var name: type [= init];（语句级） */
    private Ast.VarDecl parseV1VarDecl() {
        Token kw = expect(TokenType.VAR);
        Token name = expect(TokenType.IDENT);
        expect(TokenType.COLON);
        ZType type = parseType();
        Ast.Expr init = match(TokenType.ASSIGN) ? parseExpression() : null;
        expect(TokenType.SEMI);
        return new Ast.VarDecl(kw, name.text, type, init);
    }

    /** v1 参数：name: type，同时兼容 Z2 的 type name。 */
    private List<Ast.Param> parseV1Params() {
        expect(TokenType.LPAREN);
        List<Ast.Param> params = new ArrayList<>();
        if (!is(TokenType.RPAREN)) {
            do {
                if (is(TokenType.IDENT) && peek(1).type == TokenType.COLON) {
                    Token name = advance();
                    advance(); // :
                    ZType type = parseType();
                    params.add(new Ast.Param(name.text, type));
                } else {
                    parseModifiers();
                    ZType type = parseType();
                    Token name = expect(TokenType.IDENT);
                    params.add(new Ast.Param(name.text, type));
                }
            } while (match(TokenType.COMMA));
        }
        expect(TokenType.RPAREN);
        return params;
    }

    private Ast.MethodDecl parseMethodOrFunction(String className, int modifiers) {
        ZType type = parseType();
        Token name = expect(TokenType.IDENT);
        return parseMethodTail(name, type, modifiers);
    }

    private Ast.MethodDecl parseMethodTail(Token name, ZType returnType, int modifiers) {
        List<Ast.Param> params = parseParams();
        Ast.Block body = parseBlock();
        return new Ast.MethodDecl(name.text, returnType, params, body,
                (modifiers & MOD_STATIC) != 0, (modifiers & MOD_PRIVATE) != 0, name);
    }

    private Ast.ConstructorDecl parseConstructor() {
        advance();
        List<Ast.Param> params = parseParams();
        Ast.Block body = parseBlock();
        return new Ast.ConstructorDecl(params, body);
    }

    private List<Ast.Param> parseParams() {
        expect(TokenType.LPAREN);
        List<Ast.Expr> ignored = new ArrayList<>();
        List<Ast.Param> params = new ArrayList<>();
        if (!is(TokenType.RPAREN)) {
            do {
                parseModifiers();
                ZType type = parseType();
                Token name = expect(TokenType.IDENT);
                params.add(new Ast.Param(name.text, type));
            } while (match(TokenType.COMMA));
        }
        expect(TokenType.RPAREN);
        return params;
    }

    private List<Ast.Expr> parseArgs() {
        List<Ast.Expr> args = new ArrayList<>();
        expect(TokenType.LPAREN);
        if (!is(TokenType.RPAREN)) {
            do {
                args.add(parseExpression());
            } while (match(TokenType.COMMA));
        }
        expect(TokenType.RPAREN);
        return args;
    }

    private Ast.Block parseBlock() {
        Token lbrace = expect(TokenType.LBRACE);
        List<Ast.Stmt> statements = new ArrayList<>();
        while (!is(TokenType.RBRACE)) {
            if (is(TokenType.EOF)) throw error(peek(), "块缺少 }");
            statements.add(parseStatement());
        }
        expect(TokenType.RBRACE);
        return new Ast.Block(lbrace, statements);
    }

    private Ast.Stmt parseStatement() {
        Token t = peek();
        if (is(TokenType.VAR)) return parseV1VarDecl();
        if (is(TokenType.LBRACE)) return parseBlock();
        if (match(TokenType.IF)) {
            expect(TokenType.LPAREN);
            Ast.Expr cond = parseExpression();
            expect(TokenType.RPAREN);
            Ast.Stmt thenBranch = parseStatement();
            Ast.Stmt elseBranch = match(TokenType.ELSE) ? parseStatement() : null;
            return new Ast.If(t, cond, thenBranch, elseBranch);
        }
        if (match(TokenType.WHILE)) {
            expect(TokenType.LPAREN);
            Ast.Expr cond = parseExpression();
            expect(TokenType.RPAREN);
            return new Ast.While(t, cond, parseStatement());
        }
        if (match(TokenType.FOR)) {
            expect(TokenType.LPAREN);
            Ast.Stmt init;
            if (is(TokenType.SEMI)) {
                advance();
                init = null;
            } else if (is(TokenType.VAR)) {
                init = parseV1VarDecl();
            } else if (isTypeStart(peek()) && peek(1).type == TokenType.IDENT) {
                init = parseVarDecl();
            } else {
                init = new Ast.ExprStmt(peek(), parseExpression());
                expect(TokenType.SEMI);
            }
            Ast.Expr condition = is(TokenType.SEMI) ? null : parseExpression();
            expect(TokenType.SEMI);
            Ast.Expr update = is(TokenType.RPAREN) ? null : parseExpression();
            expect(TokenType.RPAREN);
            return new Ast.For(t, init, condition, update, parseStatement());
        }
        if (match(TokenType.DO)) {
            Ast.Stmt body = parseStatement();
            expect(TokenType.WHILE);
            expect(TokenType.LPAREN);
            Ast.Expr condition = parseExpression();
            expect(TokenType.RPAREN);
            expect(TokenType.SEMI);
            return new Ast.DoWhile(t, body, condition);
        }
        if (match(TokenType.BREAK)) {
            expect(TokenType.SEMI);
            return new Ast.Break(t);
        }
        if (match(TokenType.CONTINUE)) {
            expect(TokenType.SEMI);
            return new Ast.Continue(t);
        }
        if (match(TokenType.RETURN)) {
            Ast.Expr value = is(TokenType.SEMI) ? null : parseExpression();
            expect(TokenType.SEMI);
            return new Ast.Return(t, value);
        }
        if (isTypeStart(peek()) && peek(1).type == TokenType.IDENT) {
            return parseVarDecl();
        }
        Ast.Expr expr = parseExpression();
        expect(TokenType.SEMI);
        return new Ast.ExprStmt(t, expr);
    }

    private Ast.VarDecl parseVarDecl() {
        Token typeToken = peek();
        ZType type = parseType();
        Token name = expect(TokenType.IDENT);
        Ast.Expr init = null;
        if (match(TokenType.ASSIGN)) init = parseExpression();
        while (match(TokenType.COMMA)) {
            // 简化：多变量声明展开为连续语句不支持，这里明确报错避免误解析
            throw error(previous(), "暂不支持逗号分隔的多变量声明");
        }
        expect(TokenType.SEMI);
        return new Ast.VarDecl(typeToken, name.text, type, init);
    }

    private Ast.Expr parseExpression() {
        Ast.Expr expr = parseTernary();
        Token op = peek();
        if (isAssignment(op.type)) {
            advance();
            Ast.Expr value = parseExpression();
            return new Ast.Assign(expr, op, value);
        }
        return expr;
    }

    private Ast.Expr parseTernary() {
        Ast.Expr cond = parseBinary(0);
        if (match(TokenType.QUESTION)) {
            Ast.Expr yes = parseExpression();
            expect(TokenType.COLON);
            Ast.Expr no = parseExpression();
            return new Ast.Ternary(cond.token, cond, yes, no);
        }
        return cond;
    }

    private static int precedence(TokenType t) {
        switch (t) {
            case OR_OR: return 1;
            case AND_AND: return 2;
            case BIT_OR: return 3;
            case BIT_XOR: return 4;
            case BIT_AND: return 5;
            case EQ: case NE: return 6;
            case LT: case LE: case GT: case GE: return 7;
            case SHL: case SHR: case USHR: return 8;
            case PLUS: case MINUS: return 9;
            case STAR: case SLASH: case PERCENT: return 10;
            default: return -1;
        }
    }

    private Ast.Expr parseBinary(int minPrec) {
        Ast.Expr left = parseUnary();
        while (true) {
            int prec = precedence(peek().type);
            if (prec < minPrec) return left;
            Token op = advance();
            Ast.Expr right = parseBinary(prec + 1);
            left = new Ast.Binary(left, op, right);
        }
    }

    private Ast.Expr parseUnary() {
        Token op = peek();
        if (op.type == TokenType.PLUS || op.type == TokenType.MINUS || op.type == TokenType.BANG
                || op.type == TokenType.BIT_NOT || op.type == TokenType.INCREMENT || op.type == TokenType.DECREMENT) {
            advance();
            return new Ast.Unary(op, parseUnary());
        }
        if (isCastAhead()) {
            advance();
            ZType type = parseType();
            expect(TokenType.RPAREN);
            return new Ast.Cast(op, type, parseUnary());
        }
        return parsePostfix();
    }

    private boolean isCastAhead() {
        if (!is(TokenType.LPAREN)) return false;
        Token next = peek(1);
        if (isPrimitiveType(next.type)) return peek(2).type == TokenType.RPAREN;
        return next.type == TokenType.IDENT && peek(2).type == TokenType.RPAREN;
    }

    private Ast.Expr parsePostfix() {
        Ast.Expr expr = parsePrimary();
        while (true) {
            if (match(TokenType.DOT)) {
                Token name = expect(TokenType.IDENT);
                expr = new Ast.FieldAccess(expr, name.text, name);
            } else if (is(TokenType.LPAREN)) {
                Token open = advance();
                List<Ast.Expr> args = new ArrayList<>();
                if (!is(TokenType.RPAREN)) {
                    do { args.add(parseExpression()); } while (match(TokenType.COMMA));
                }
                expect(TokenType.RPAREN);
                expr = new Ast.Call(expr, open, args);
            } else if (is(TokenType.INCREMENT) || is(TokenType.DECREMENT)) {
                Token op = advance();
                expr = new Ast.Postfix(expr, op);
            } else {
                return expr;
            }
        }
    }

    private Ast.Expr parsePrimary() {
        Token t = advance();
        if (t.type == TokenType.INT_LIT) return new Ast.Literal(t, t.literal, ZType.INT);
        if (t.type == TokenType.LONG_LIT) return new Ast.Literal(t, t.literal, ZType.LONG);
        if (t.type == TokenType.FLOAT_LIT) return new Ast.Literal(t, t.literal, ZType.FLOAT);
        if (t.type == TokenType.DOUBLE_LIT) return new Ast.Literal(t, t.literal, ZType.DOUBLE);
        if (t.type == TokenType.CHAR_LIT) return new Ast.Literal(t, t.literal, ZType.CHAR);
        if (t.type == TokenType.STRING_LIT) return new Ast.Literal(t, t.literal, ZType.STRING);
        if (t.type == TokenType.TRUE || t.type == TokenType.FALSE) return new Ast.Literal(t, t.literal, ZType.BOOLEAN);
        if (t.type == TokenType.NULL) return new Ast.Literal(t, null, ZType.NULL);
        if (t.type == TokenType.IDENT || t.type == TokenType.PRINT) return new Ast.Var(t, t.text);
        if (t.type == TokenType.THIS) return new Ast.This(t);
        if (t.type == TokenType.NEW) {
            Token name = expect(TokenType.IDENT);
            expect(TokenType.LPAREN);
            List<Ast.Expr> args = new ArrayList<>();
            if (!is(TokenType.RPAREN)) {
                do { args.add(parseExpression()); } while (match(TokenType.COMMA));
            }
            expect(TokenType.RPAREN);
            return new Ast.New(t, name.text, args);
        }
        if (t.type == TokenType.LPAREN) {
            Ast.Expr inner = parseExpression();
            expect(TokenType.RPAREN);
            return inner;
        }
        throw error(t, "无法解析表达式: " + t.text);
    }

    private ZType parseType() {
        Token t = advance();
        if (isPrimitiveType(t.type)) return ZType.from(t.type);
        if (t.type == TokenType.IDENT) return ZType.ref(t.text);
        throw error(t, "期望类型，实际为 " + t.type);
    }

    private int parseModifiers() {
        int mods = 0;
        while (true) {
            if (match(TokenType.PUBLIC)) mods |= MOD_PUBLIC;
            else if (match(TokenType.PRIVATE)) mods |= MOD_PRIVATE;
            else if (match(TokenType.PROTECTED)) mods |= MOD_PROTECTED;
            else if (match(TokenType.STATIC)) mods |= MOD_STATIC;
            else if (match(TokenType.FINAL)) mods |= MOD_FINAL;
            else return mods;
        }
    }

    private static final int MOD_PUBLIC = 1;
    private static final int MOD_PRIVATE = 2;
    private static final int MOD_PROTECTED = 4;
    private static final int MOD_STATIC = 8;
    private static final int MOD_FINAL = 16;

    private boolean isTypeStart(Token t) {
        return isPrimitiveType(t.type) || t.type == TokenType.IDENT;
    }

    private static boolean isPrimitiveType(TokenType t) {
        return t == TokenType.BYTE || t == TokenType.SHORT || t == TokenType.INT || t == TokenType.LONG
                || t == TokenType.FLOAT || t == TokenType.DOUBLE || t == TokenType.CHAR
                || t == TokenType.BOOLEAN || t == TokenType.VOID;
    }

    private static boolean isAssignment(TokenType t) {
        return t == TokenType.ASSIGN || t == TokenType.PLUS_ASSIGN || t == TokenType.MINUS_ASSIGN
                || t == TokenType.STAR_ASSIGN || t == TokenType.SLASH_ASSIGN || t == TokenType.PERCENT_ASSIGN
                || t == TokenType.AND_ASSIGN || t == TokenType.OR_ASSIGN || t == TokenType.XOR_ASSIGN
                || t == TokenType.SHL_ASSIGN || t == TokenType.SHR_ASSIGN || t == TokenType.USHR_ASSIGN;
    }

    private boolean is(TokenType type) { return peek().type == type; }
    private Token peek() { return tokens.get(pos); }
    private Token peek(int offset) { return tokens.get(Math.min(pos + offset, tokens.size() - 1)); }
    private Token previous() { return tokens.get(Math.max(0, pos - 1)); }
    private Token advance() { return tokens.get(pos++); }
    private boolean match(TokenType type) {
        if (is(type)) { advance(); return true; }
        return false;
    }
    private Token expect(TokenType type) {
        if (!is(type)) throw error(peek(), "期望 " + type + "，实际为 " + peek().type + " '" + peek().text + "'");
        return advance();
    }
    private IllegalArgumentException error(Token t, String message) {
        return new IllegalArgumentException("PARSE " + t.line + ":" + t.column + " " + message);
    }
}
