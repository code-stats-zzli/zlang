package z.legacy.lang.parser;

import z.legacy.compiler.ZCompileException;
import z.legacy.lang.ast.*;
import z.legacy.lang.lexer.Token;
import z.legacy.lang.lexer.TokenType;
import z.legacy.lang.sema.Type;

import java.util.ArrayList;
import java.util.List;

/**
 * 递归下降语法分析器。
 * 表达式优先级链完全沿用 omni-dev 表达式框架的结构：
 * LogicOr -> LogicAnd -> Equality -> Relational -> Additive -> Multiplicative -> Unary -> Postfix -> Primary
 * 优先级由文法层级保证，不显式维护优先级表。
 */
public final class Parser {
    private final List<Token> tokens;
    private int pos = 0;

    public Parser(List<Token> tokens) {
        this.tokens = tokens;
    }

    // ---------------- 顶层声明 ----------------

    public Program parseProgram() {
        List<ClassDecl> classes = new ArrayList<>();
        List<FnDecl> functions = new ArrayList<>();
        Token first = peek();
        while (!check(TokenType.EOF)) {
            if (check(TokenType.CLASS)) {
                advance();
                classes.add(parseClassDecl());
            } else if (check(TokenType.FN)) {
                advance();
                functions.add(parseFnDecl(false));
            } else {
                throw error("顶层只允许 class 或 fn 声明", peek());
            }
        }
        return new Program(classes, functions, first.line, first.col);
    }

    private ClassDecl parseClassDecl() {
        Token kw = previous(); // class
        Token name = expect(TokenType.IDENT);
        expect(TokenType.LBRACE);
        List<FieldDecl> fields = new ArrayList<>();
        List<FnDecl> methods = new ArrayList<>();
        while (!check(TokenType.RBRACE)) {
            if (check(TokenType.EOF)) throw error("类定义缺少 '}'", peek());
            if (check(TokenType.VAR)) {
                advance();
                fields.add(parseFieldDecl());
            } else if (check(TokenType.FN)) {
                advance();
                FnDecl m = parseFnDecl(true);
                m.ownerClass = name.text;
                methods.add(m);
            } else {
                throw error("类成员只允许 var 字段或 fn 方法", peek());
            }
        }
        expect(TokenType.RBRACE);
        return new ClassDecl(name.text, fields, methods, kw.line, kw.col);
    }

    private FieldDecl parseFieldDecl() {
        Token name = expect(TokenType.IDENT); // var 已消耗
        expect(TokenType.COLON);
        Type type = parseType();
        expect(TokenType.SEMI);
        return new FieldDecl(name.text, type, name.line, name.col);
    }

    private FnDecl parseFnDecl(boolean isMethod) {
        Token kw = previous(); // fn
        Token name = expect(TokenType.IDENT);
        expect(TokenType.LPAREN);
        List<Param> params = new ArrayList<>();
        if (!check(TokenType.RPAREN)) {
            do {
                Token pname = expect(TokenType.IDENT);
                expect(TokenType.COLON);
                Type ptype = parseType();
                params.add(new Param(pname.text, ptype, pname.line, pname.col));
            } while (match(TokenType.COMMA));
        }
        expect(TokenType.RPAREN);
        Type retType = Type.VOID;
        if (match(TokenType.ARROW)) {
            retType = parseType();
        }
        Stmt.Block body = parseBlock();
        return new FnDecl(name.text, retType, params, body, isMethod, kw.line, kw.col);
    }

    private Type parseType() {
        Token t = peek();
        if (match(TokenType.INT)) return Type.INT;
        if (match(TokenType.BOOL)) return Type.BOOL;
        if (match(TokenType.VOID)) return Type.VOID;
        if (match(TokenType.IDENT)) return Type.clazz(t.text);
        throw error("期望类型名（int / bool / void / 类名）", t);
    }

    // ---------------- 语句 ----------------

    private Stmt.Block parseBlock() {
        Token lbrace = expect(TokenType.LBRACE);
        List<Stmt> statements = new ArrayList<>();
        while (!check(TokenType.RBRACE)) {
            if (check(TokenType.EOF)) throw error("代码块缺少 '}'", peek());
            statements.add(parseStmt());
        }
        expect(TokenType.RBRACE);
        return new Stmt.Block(statements, lbrace.line, lbrace.col);
    }

    private Stmt parseStmt() {
        Token t = peek();
        if (check(TokenType.LBRACE)) return parseBlock();
        if (match(TokenType.VAR)) return parseVarDecl(t);
        if (match(TokenType.IF)) return parseIf(t);
        if (match(TokenType.WHILE)) return parseWhile(t);
        if (match(TokenType.RETURN)) return parseReturn(t);
        if (match(TokenType.PRINT)) {
            expect(TokenType.LPAREN);
            Expr e = parseExpr();
            expect(TokenType.RPAREN);
            expect(TokenType.SEMI);
            return new Stmt.PrintStmt(e, t.line, t.col);
        }

        Expr expr = parseExpr();
        if (match(TokenType.ASSIGN)) {
            if (!(expr instanceof Expr.VarRef) && !(expr instanceof Expr.FieldAccess)) {
                throw error("赋值目标必须是变量或字段", t);
            }
            Expr value = parseExpr();
            expect(TokenType.SEMI);
            return new Stmt.Assign(expr, value, t.line, t.col);
        }
        if (!(expr instanceof Expr.Call)) {
            throw error("表达式语句只允许方法调用", t);
        }
        expect(TokenType.SEMI);
        return new Stmt.ExprStmt(expr, t.line, t.col);
    }

    private Stmt.VarDecl parseVarDecl(Token kw) {
        Token name = expect(TokenType.IDENT);
        expect(TokenType.COLON);
        Type type = parseType();
        Expr init = null;
        if (match(TokenType.ASSIGN)) {
            init = parseExpr();
        }
        expect(TokenType.SEMI);
        return new Stmt.VarDecl(name.text, type, init, kw.line, kw.col);
    }

    private Stmt.If parseIf(Token kw) {
        expect(TokenType.LPAREN);
        Expr cond = parseExpr();
        expect(TokenType.RPAREN);
        Stmt thenBranch = parseStmt();
        Stmt elseBranch = null;
        if (match(TokenType.ELSE)) {
            elseBranch = parseStmt();
        }
        return new Stmt.If(cond, thenBranch, elseBranch, kw.line, kw.col);
    }

    private Stmt.While parseWhile(Token kw) {
        expect(TokenType.LPAREN);
        Expr cond = parseExpr();
        expect(TokenType.RPAREN);
        Stmt body = parseStmt();
        return new Stmt.While(cond, body, kw.line, kw.col);
    }

    private Stmt.Return parseReturn(Token kw) {
        Expr value = null;
        if (!check(TokenType.SEMI)) {
            value = parseExpr();
        }
        expect(TokenType.SEMI);
        return new Stmt.Return(value, kw.line, kw.col);
    }

    // ---------------- 表达式（递归下降优先级链） ----------------

    private Expr parseExpr() { return parseLogicOr(); }

    private Expr parseLogicOr() {
        Expr node = parseLogicAnd();
        while (match(TokenType.OROR)) {
            Token op = previous();
            node = new Expr.Binary(node, op.text, parseLogicAnd(), op.line, op.col);
        }
        return node;
    }

    private Expr parseLogicAnd() {
        Expr node = parseEquality();
        while (match(TokenType.ANDAND)) {
            Token op = previous();
            node = new Expr.Binary(node, op.text, parseEquality(), op.line, op.col);
        }
        return node;
    }

    private Expr parseEquality() {
        Expr node = parseRelational();
        while (check(TokenType.EQEQ) || check(TokenType.NEQ)) {
            Token op = peek();
            advance();
            node = new Expr.Binary(node, op.text, parseRelational(), op.line, op.col);
        }
        return node;
    }

    private Expr parseRelational() {
        Expr node = parseAdditive();
        while (check(TokenType.LT) || check(TokenType.LE) || check(TokenType.GT) || check(TokenType.GE)) {
            Token op = peek();
            advance();
            node = new Expr.Binary(node, op.text, parseAdditive(), op.line, op.col);
        }
        return node;
    }

    private Expr parseAdditive() {
        Expr node = parseMultiplicative();
        while (check(TokenType.PLUS) || check(TokenType.MINUS)) {
            Token op = peek();
            advance();
            node = new Expr.Binary(node, op.text, parseMultiplicative(), op.line, op.col);
        }
        return node;
    }

    private Expr parseMultiplicative() {
        Expr node = parseUnary();
        while (check(TokenType.STAR) || check(TokenType.SLASH) || check(TokenType.PERCENT)) {
            Token op = peek();
            advance();
            node = new Expr.Binary(node, op.text, parseUnary(), op.line, op.col);
        }
        return node;
    }

    private Expr parseUnary() {
        if (check(TokenType.BANG) || check(TokenType.MINUS)) {
            Token op = peek();
            advance();
            return new Expr.Unary(op.text, parseUnary(), op.line, op.col);
        }
        return parsePostfix();
    }

    /** 支持字段访问、方法调用链 a.f().g()、直接函数调用 f(...)。 */
    private Expr parsePostfix() {
        Expr node = parsePrimary();
        while (true) {
            if (match(TokenType.DOT)) {
                Token name = expect(TokenType.IDENT);
                if (match(TokenType.LPAREN)) {
                    List<Expr> args = parseArgs();
                    expect(TokenType.RPAREN);
                    node = new Expr.Call(node, name.text, args, name.line, name.col);
                } else {
                    node = new Expr.FieldAccess(node, name.text, name.line, name.col);
                }
                continue;
            }
            if (match(TokenType.LPAREN)) {
                List<Expr> args = parseArgs();
                expect(TokenType.RPAREN);
                if (!(node instanceof Expr.VarRef)) {
                    throw error("非法调用目标", node);
                }
                String fname = ((Expr.VarRef) node).name;
                node = new Expr.Call(null, fname, args, node.line, node.col);
                continue;
            }
            break;
        }
        return node;
    }

    private Expr parsePrimary() {
        Token t = peek();
        if (match(TokenType.INT_LIT)) return new Expr.IntLit(t.intValue, t.line, t.col);
        if (match(TokenType.TRUE)) return new Expr.BoolLit(true, t.line, t.col);
        if (match(TokenType.FALSE)) return new Expr.BoolLit(false, t.line, t.col);
        if (match(TokenType.THIS)) return new Expr.This(t.line, t.col);
        if (match(TokenType.IDENT)) return new Expr.VarRef(t.text, t.line, t.col);
        if (match(TokenType.LPAREN)) {
            Expr inner = parseExpr();
            expect(TokenType.RPAREN);
            return inner;
        }
        if (match(TokenType.NEW)) {
            Token cls = expect(TokenType.IDENT);
            expect(TokenType.LPAREN);
            expect(TokenType.RPAREN);
            return new Expr.New(cls.text, t.line, t.col);
        }
        throw error("期望表达式，实际遇到 '" + t.text + "'", t);
    }

    private List<Expr> parseArgs() {
        List<Expr> args = new ArrayList<>();
        if (!check(TokenType.RPAREN)) {
            do {
                args.add(parseExpr());
            } while (match(TokenType.COMMA));
        }
        return args;
    }

    // ---------------- 辅助 ----------------

    private Token peek() {
        return tokens.get(pos);
    }

    private Token previous() {
        return tokens.get(pos - 1);
    }

    private void advance() {
        pos++;
    }

    private boolean check(TokenType type) {
        return peek().type == type;
    }

    private boolean match(TokenType type) {
        if (check(type)) {
            pos++;
            return true;
        }
        return false;
    }

    private Token expect(TokenType type) {
        if (check(type)) return tokens.get(pos++);
        throw error("期望 " + type + "，实际遇到 '" + peek().text + "'", peek());
    }

    private ZCompileException error(String message, Token token) {
        return new ZCompileException(message, token.line, token.col);
    }

    private ZCompileException error(String message, Node node) {
        return new ZCompileException(message, node.line, node.col);
    }
}
