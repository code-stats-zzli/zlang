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
        String packageName = "";
        List<String> imports = new ArrayList<>();
        if (match(TokenType.PACKAGE)) {
            packageName = parseQualifiedName();
            expect(TokenType.SEMI);
        }
        while (match(TokenType.IMPORT)) {
            String name = parseQualifiedName();
            if (is(TokenType.DOT) && peek(1).type == TokenType.STAR) {
                advance();
                advance();
                name += ".*";
            }
            expect(TokenType.SEMI);
            imports.add(name);
        }
        List<Ast.ClassDecl> classes = new ArrayList<>();
        List<Ast.MethodDecl> functions = new ArrayList<>();
        List<Ast.ExternDecl> externs = new ArrayList<>();
        int entryCount = 0;
        while (!is(TokenType.EOF)) {
            int modifiers = parseModifiers();
            if (is(TokenType.EXTERN)) {
                externs.add(parseExtern());
                continue;
            }
            if (is(TokenType.INTERFACE) || is(TokenType.CLASS)) {
                Ast.ClassDecl cls = parseClass(modifiers, packageName);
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
        return new Ast.Program(packageName, imports, classes, functions, externs);
    }

    /** 成员名：允许关键字 print 作为原生函数名（如 io.print）。 */
    private Token expectMemberName() {
        if (is(TokenType.IDENT) || is(TokenType.PRINT)) return advance();
        return expect(TokenType.IDENT);
    }

    /** 解析 a.b.C 形式的分段名称。 */
    private String parseQualifiedName() {
        StringBuilder sb = new StringBuilder(expectMemberName().text);
        while (is(TokenType.DOT) && (peek(1).type == TokenType.IDENT || peek(1).type == TokenType.PRINT)) {
            advance();
            sb.append('.').append(expectMemberName().text);
        }
        return sb.toString();
    }

    private Ast.ExternDecl parseExtern() {
        Token kw = expect(TokenType.EXTERN);
        ZType returnType = parseType();
        String name = parseQualifiedName();
        List<Ast.Param> params = parseParams();
        expect(TokenType.SEMI);
        int dot = name.lastIndexOf('.');
        String namespace = dot < 0 ? "" : name.substring(0, dot);
        String simple = dot < 0 ? name : name.substring(dot + 1);
        return new Ast.ExternDecl(namespace, simple, returnType, params, kw);
    }

    private Ast.ClassDecl parseClass(int modifiers, String packageName) {
        boolean isInterface = match(TokenType.INTERFACE);
        if (!isInterface) expect(TokenType.CLASS);
        Token name = expect(TokenType.IDENT);
        List<String> typeParams = parseTypeParams();
        String superClass = null;
        List<String> interfaces = new ArrayList<>();
        if (match(TokenType.EXTENDS)) {
            superClass = parseQualifiedName();
            if (match(TokenType.COMMA)) throw error(peek(), "只能继承一个父类");
        }
        if (match(TokenType.IMPLEMENTS)) {
            interfaces.add(parseQualifiedName());
            while (match(TokenType.COMMA)) interfaces.add(parseQualifiedName());
        }
        String qualified = packageName.isEmpty() ? name.text : packageName + "." + name.text;
        expect(TokenType.LBRACE);
        List<Ast.FieldDecl> fields = new ArrayList<>();
        List<Ast.MethodDecl> methods = new ArrayList<>();
        Ast.ConstructorDecl constructor = null;
        List<Ast.Stmt> staticInitStmts = new ArrayList<>();
        while (!is(TokenType.RBRACE)) {
            if (is(TokenType.EOF)) throw error(peek(), "类缺少 }");
            int memberMods = parseModifiers();
            if ((memberMods & MOD_STATIC) != 0 && is(TokenType.LBRACE)) {
                Ast.Block block = parseBlock();
                staticInitStmts.addAll(block.statements);
                continue;
            }
            if (match(TokenType.EXTERN)) {
                Token kw = previous();
                ZType returnType = parseType();
                Token memberName = expect(TokenType.IDENT);
                List<Ast.Param> params = parseParams();
                expect(TokenType.SEMI);
                methods.add(new Ast.MethodDecl(memberName.text, returnType, params, null,
                        (memberMods & MOD_STATIC) != 0, (memberMods & MOD_PRIVATE) != 0, kw,
                        true, qualified + "." + memberName.text, new ArrayList<String>()));
                continue;
            }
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
                fields.add(moveStaticInit(parseV1Field(memberMods), qualified, staticInitStmts));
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
                boolean isStatic = (memberMods & MOD_STATIC) != 0;
                boolean isFinal = (memberMods & MOD_FINAL) != 0;
                do {
                    Ast.Expr init = null;
                    if (match(TokenType.ASSIGN)) init = parseExpression();
                    fields.add(moveStaticInit(
                            new Ast.FieldDecl(memberName.text, type, init, isPrivate, isStatic, isFinal),
                            qualified, staticInitStmts));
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
        if (!staticInitStmts.isEmpty()) {
            Token brace = previous();
            methods.add(new Ast.MethodDecl("<clinit>", ZType.VOID, new ArrayList<Ast.Param>(),
                    new Ast.Block(brace, staticInitStmts), true, false, brace, false, null,
                    new ArrayList<String>(), true));
        }
        return new Ast.ClassDecl(name.text, qualified, fields, methods, constructor,
                isInterface, (modifiers & MOD_FINAL) != 0, superClass, interfaces, typeParams);
    }

    /** 把静态字段初始值转为 <clinit> 中的赋值语句，确保与 static {} 块严格按源码顺序执行。 */
    private Ast.FieldDecl moveStaticInit(Ast.FieldDecl field, String qualified,
                                         List<Ast.Stmt> staticInitStmts) {
        if (!field.isStatic || field.initializer == null) return field;
        Token at = field.initializer.token;
        Token assign = new Token(TokenType.ASSIGN, "=", null, at.line, at.column);
        Ast.Expr target = new Ast.FieldAccess(new Ast.Var(at, qualified), field.name, at);
        staticInitStmts.add(new Ast.ExprStmt(at, new Ast.Assign(target, assign, field.initializer)));
        return new Ast.FieldDecl(field.name, field.type, null, field.isPrivate,
                field.isStatic, field.isFinal);
    }

    private List<String> parseTypeParams() {
        List<String> params = new ArrayList<>();
        if (!match(TokenType.LT)) return params;
        do {
            params.add(expect(TokenType.IDENT).text);
        } while (match(TokenType.COMMA));
        expect(TokenType.GT);
        return params;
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
        int mods = parseModifiers();
        Token kw = expect(TokenType.VAR);
        Token name = expect(TokenType.IDENT);
        expect(TokenType.COLON);
        ZType type = parseType();
        Ast.Expr init = match(TokenType.ASSIGN) ? parseExpression() : null;
        expect(TokenType.SEMI);
        return new Ast.VarDecl(kw, name.text, type, init, (mods & MOD_FINAL) != 0);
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
        List<String> throwsTypes = new ArrayList<>();
        if (match(TokenType.THROWS)) {
            throwsTypes.add(parseQualifiedName());
            while (match(TokenType.COMMA)) throwsTypes.add(parseQualifiedName());
        }
        Ast.Block body = is(TokenType.SEMI) ? null : parseBlock();
        if (body == null) advance();
        return new Ast.MethodDecl(name.text, returnType, params, body,
                (modifiers & MOD_STATIC) != 0, (modifiers & MOD_PRIVATE) != 0, name,
                false, null, throwsTypes, (modifiers & MOD_FINAL) != 0);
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
                int paramMods = parseModifiers();
                ZType type = parseType();
                Token name = expect(TokenType.IDENT);
                params.add(new Ast.Param(name.text, type, (paramMods & MOD_FINAL) != 0));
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
        if (match(TokenType.SYNCHRONIZED)) {
            expect(TokenType.LPAREN);
            Ast.Expr lock = parseExpression();
            expect(TokenType.RPAREN);
            Ast.Block body = parseBlock();
            return new Ast.Synchronized(t, lock, body);
        }
        if (match(TokenType.TRY)) {
            Ast.Block body = parseBlock();
            List<Ast.Catch> catches = new ArrayList<>();
            while (match(TokenType.CATCH)) {
                expect(TokenType.LPAREN);
                ZType type = parseType();
                Token name = expect(TokenType.IDENT);
                expect(TokenType.RPAREN);
                catches.add(new Ast.Catch(name, type, name.text, parseBlock()));
            }
            Ast.Block finallyBlock = match(TokenType.FINALLY) ? parseBlock() : null;
            if (catches.isEmpty() && finallyBlock == null) throw error(t, "try 必须带 catch 或 finally");
            return new Ast.Try(t, body, catches, finallyBlock);
        }
        if (match(TokenType.THROW)) {
            Ast.Expr value = parseExpression();
            expect(TokenType.SEMI);
            return new Ast.Throw(t, value);
        }
        if (is(TokenType.SUPER) && peek(1).type == TokenType.LPAREN) {
            advance();
            expect(TokenType.LPAREN);
            List<Ast.Expr> args = new ArrayList<>();
            if (!is(TokenType.RPAREN)) {
                do { args.add(parseExpression()); } while (match(TokenType.COMMA));
            }
            expect(TokenType.RPAREN);
            expect(TokenType.SEMI);
            return new Ast.SuperCall(t, args);
        }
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
            } else if (isVarDeclAhead()) {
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
        if (isVarDeclAhead()) {
            return parseVarDecl();
        }
        Ast.Expr expr = parseExpression();
        expect(TokenType.SEMI);
        return new Ast.ExprStmt(t, expr);
    }

    private Ast.VarDecl parseVarDecl() {
        int mods = parseModifiers();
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
        return new Ast.VarDecl(typeToken, name.text, type, init, (mods & MOD_FINAL) != 0);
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
                Token name = expectMemberName();
                expr = new Ast.FieldAccess(expr, name.text, name);
            } else if (is(TokenType.LPAREN)) {
                Token open = advance();
                List<Ast.Expr> args = new ArrayList<>();
                if (!is(TokenType.RPAREN)) {
                    do { args.add(parseExpression()); } while (match(TokenType.COMMA));
                }
                expect(TokenType.RPAREN);
                expr = new Ast.Call(expr, open, args);
            } else if (is(TokenType.LBRACKET)) {
                Token open = advance();
                Ast.Expr index = parseExpression();
                expect(TokenType.RBRACKET);
                expr = new Ast.Index(open, expr, index);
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
        if (t.type == TokenType.SUPER) return new Ast.Super(t);
        if (t.type == TokenType.NEW) {
            Token first = peek();
            if (isPrimitiveType(first.type) || first.type == TokenType.IDENT) {
                ZType elementType = parseType();
                if (elementType.isArray() && is(TokenType.LBRACE)) {
                    expect(TokenType.LBRACE);
                    List<Ast.Expr> elements = new ArrayList<>();
                    if (!is(TokenType.RBRACE)) {
                        do { elements.add(parseExpression()); } while (match(TokenType.COMMA));
                    }
                    expect(TokenType.RBRACE);
                    return new Ast.ArrayInit(t, elementType.elementType, elements);
                }
                if (is(TokenType.LBRACKET)) {
                    expect(TokenType.LBRACKET);
                    if (is(TokenType.RBRACKET)) {
                        expect(TokenType.RBRACKET);
                        expect(TokenType.LBRACE);
                        List<Ast.Expr> elements = new ArrayList<>();
                        if (!is(TokenType.RBRACE)) {
                            do { elements.add(parseExpression()); } while (match(TokenType.COMMA));
                        }
                        expect(TokenType.RBRACE);
                        return new Ast.ArrayInit(t, elementType, elements);
                    }
                    Ast.Expr size = parseExpression();
                    expect(TokenType.RBRACKET);
                    return new Ast.ArrayNew(t, elementType, size);
                }
                // 普通对象创建：new a.b.C(...)
                String className = elementType.descriptor();
                expect(TokenType.LPAREN);
                List<Ast.Expr> args = new ArrayList<>();
                if (!is(TokenType.RPAREN)) {
                    do { args.add(parseExpression()); } while (match(TokenType.COMMA));
                }
                expect(TokenType.RPAREN);
                String rawName = className;
                int gen = rawName.indexOf('<');
                if (gen >= 0) rawName = rawName.substring(0, gen);
                return new Ast.New(t, rawName, args, elementType.typeArgs);
            }
            String className = parseQualifiedName();
            expect(TokenType.LPAREN);
            List<Ast.Expr> args = new ArrayList<>();
            if (!is(TokenType.RPAREN)) {
                do { args.add(parseExpression()); } while (match(TokenType.COMMA));
            }
            expect(TokenType.RPAREN);
            return new Ast.New(t, className, args);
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
        ZType base;
        if (isPrimitiveType(t.type)) {
            base = ZType.from(t.type);
        } else if (t.type == TokenType.IDENT) {
            StringBuilder name = new StringBuilder(t.text);
            while (is(TokenType.DOT) && peek(1).type == TokenType.IDENT) {
                advance();
                name.append('.').append(advance().text);
            }
            String rawName = name.toString();
            if (match(TokenType.LT)) {
                List<ZType> args = new ArrayList<>();
                do { args.add(parseType()); } while (match(TokenType.COMMA));
                expect(TokenType.GT);
                base = ZType.generic(rawName, args);
            } else {
                base = "Object".equals(rawName) ? ZType.OBJECT : ZType.ref(rawName);
            }
        } else {
            throw error(t, "期望类型，实际为 " + t.type);
        }
        while (is(TokenType.LBRACKET) && peek(1).type == TokenType.RBRACKET) {
            advance();
            advance();
            base = ZType.array(base);
        }
        return base;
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

    /** 从当前位置向前试探是否为 type name = ... 形式的变量声明（含全限定名、泛型、数组）。 */
    private boolean isVarDeclAhead() {
        int i = pos;
        if (i >= tokens.size()) return false;
        while (i < tokens.size() && (tokens.get(i).type == TokenType.FINAL
                || tokens.get(i).type == TokenType.PUBLIC || tokens.get(i).type == TokenType.PRIVATE
                || tokens.get(i).type == TokenType.PROTECTED)) i++;
        if (i >= tokens.size()) return false;
        if (isPrimitiveType(tokens.get(i).type)) {
            i++;
        } else if (tokens.get(i).type == TokenType.IDENT) {
            i++;
            while (i + 1 < tokens.size() && tokens.get(i).type == TokenType.DOT
                    && tokens.get(i + 1).type == TokenType.IDENT) i += 2;
            if (i < tokens.size() && tokens.get(i).type == TokenType.LT) {
                int depth = 0;
                while (i < tokens.size()) {
                    TokenType type = tokens.get(i).type;
                    if (type == TokenType.LT) depth++;
                    if (type == TokenType.GT) {
                        depth--;
                        i++;
                        if (depth == 0) break;
                        continue;
                    }
                    i++;
                }
            }
        } else {
            return false;
        }
        while (i + 1 < tokens.size() && tokens.get(i).type == TokenType.LBRACKET
                && tokens.get(i + 1).type == TokenType.RBRACKET) i += 2;
        return i < tokens.size() && tokens.get(i).type == TokenType.IDENT;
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
