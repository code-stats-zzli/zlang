package z.lang;

import z.lang.ast.Ast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public final class Parser {
    private static final AtomicInteger SWITCH_SEQ = new AtomicInteger();
    private final List<Token> tokens;
    private int pos = 0;
    /** 形如 obj.<T>method(...) 的显式类型实参，等待紧随的调用括号消费。 */
    private List<ZType> pendingCallTypeArgs = null;
    /** 当前编译单元的 package/import，用于匿名类体降级解析。 */
    private String activePackage = "";
    private List<String> activeImports = new ArrayList<>();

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
            boolean staticImport = match(TokenType.STATIC);
            String name = parseQualifiedName();
            if (is(TokenType.DOT) && peek(1).type == TokenType.STAR) {
                advance();
                advance();
                name += ".*";
            }
            expect(TokenType.SEMI);
            imports.add(staticImport ? "static " + name : name);
        }
        activePackage = packageName;
        activeImports = imports;
        List<Ast.ClassDecl> classes = new ArrayList<>();
        List<Ast.MethodDecl> functions = new ArrayList<>();
        List<Ast.ExternDecl> externs = new ArrayList<>();
        int entryCount = 0;
        while (!is(TokenType.EOF)) {
            List<Ast.Annotation> annotations = parseAnnotations();
            int modifiers = parseModifiers();
            if (is(TokenType.EXTERN)) {
                externs.add(parseExtern());
                continue;
            }
            if (is(TokenType.AT) && peek(1).type == TokenType.INTERFACE) {
                classes.add(parseAnnotationDecl(modifiers, packageName, annotations));
            } else if (is(TokenType.ENUM)) {
                classes.add(parseEnum(modifiers, packageName, annotations));
            } else if (is(TokenType.INTERFACE) || is(TokenType.CLASS)) {
                Ast.ClassDecl cls = parseClass(modifiers, packageName, annotations);
                classes.add(cls);
            } else if (is(TokenType.FN)) {
                // v1 兼容语法：fn name(params) -> type { ... }，顶层函数隐含 static
                Ast.MethodDecl fn = parseV1Function(modifiers | MOD_STATIC, annotations);
                functions.add(fn);
                if (fn.name.equals("main")) entryCount++;
            } else {
                Ast.MethodDecl fn = parseMethodOrFunction(null, modifiers, annotations);
                functions.add(fn);
                if (fn.name.equals("main") && fn.isStatic) entryCount++;
            }
        }
        if (entryCount > 1) throw error(previous(), "main 入口重复");
        return Desugar.before(new Ast.Program(packageName, imports, classes, functions, externs));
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

    /** 解析父类/接口名后的可选类型实参 <...>。 */
    private List<ZType> parseSuperTypeArgs() {
        if (!match(TokenType.LT)) return new ArrayList<>();
        List<ZType> args = new ArrayList<>();
        if (!is(TokenType.GT)) {
            do { args.add(parseTypeArg()); } while (match(TokenType.COMMA));
        }
        expect(TokenType.GT);
        return args;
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

    /** 解析声明或成员前的注解列表；@interface 留待专门分支处理。 */
    private List<Ast.Annotation> parseAnnotations() {
        List<Ast.Annotation> out = new ArrayList<>();
        while (is(TokenType.AT) && peek(1).type != TokenType.INTERFACE) {
            Token at = advance();
            String name = parseQualifiedName();
            Map<String, Ast.Expr> values = new LinkedHashMap<>();
            if (is(TokenType.LPAREN)) {
                advance();
                if (!is(TokenType.RPAREN)) {
                    do {
                        if (is(TokenType.IDENT) && peek(1).type == TokenType.ASSIGN) {
                            String key = advance().text;
                            advance();
                            values.put(key, parseAnnotationValue());
                        } else {
                            values.put("value", parseAnnotationValue());
                        }
                    } while (match(TokenType.COMMA));
                }
                expect(TokenType.RPAREN);
            }
            out.add(new Ast.Annotation(name, values, at));
        }
        return out;
    }

    private Ast.Expr parseAnnotationValue() {
        if (is(TokenType.LBRACE)) {
            Token t = advance();
            List<Ast.Expr> items = new ArrayList<>();
            if (!is(TokenType.RBRACE)) {
                do { items.add(parseAnnotationValue()); } while (match(TokenType.COMMA));
            }
            expect(TokenType.RBRACE);
            return new Ast.ArrayInit(t, ZType.STRING, items);
        }
        return parseExpression();
    }

    /** @interface Name { Type element() [default expr]; } */
    private Ast.ClassDecl parseAnnotationDecl(int modifiers, String packageName,
                                              List<Ast.Annotation> annotations) {
        expect(TokenType.AT);
        expect(TokenType.INTERFACE);
        Token name = expect(TokenType.IDENT);
        String qualified = packageName.isEmpty() ? name.text : packageName + "." + name.text;
        expect(TokenType.LBRACE);
        List<Ast.FieldDecl> fields = new ArrayList<>();
        List<Ast.MethodDecl> methods = new ArrayList<>();
        while (!is(TokenType.RBRACE)) {
            if (is(TokenType.EOF)) throw error(peek(), "@interface 缺少 }");
            List<Ast.Annotation> memberAnns = parseAnnotations();
            ZType type = parseType();
            Token member = expect(TokenType.IDENT);
            expect(TokenType.LPAREN);
            expect(TokenType.RPAREN);
            Ast.Expr defaultValue = match(TokenType.DEFAULT) ? parseAnnotationValue() : null;
            expect(TokenType.SEMI);
            methods.add(new Ast.MethodDecl(member.text, type, new ArrayList<Ast.Param>(), null,
                    true, false, member, false, null, new ArrayList<String>(), false, memberAnns, defaultValue));
        }
        expect(TokenType.RBRACE);
        return new Ast.ClassDecl(name.text, qualified, fields, methods, null,
                false, true, null, new ArrayList<String>(), new ArrayList<String>(),
                annotations, true);
    }

    /**
     * enum 语法降级为等价的 final 类：每个常量是一个 public static final 字段，
     * 在 &lt;clinit&gt; 中按声明顺序构造，附带 name()/ordinal()/values()/valueOf()。
     * 降级后解释器与编译器共享同一套语义，双模式天然一致。
     */
    private Ast.ClassDecl parseEnum(int modifiers, String packageName, List<Ast.Annotation> annotations) {
        Token kw = expect(TokenType.ENUM);
        Token name = expect(TokenType.IDENT);
        String qualified = packageName.isEmpty() ? name.text : packageName + "." + name.text;
        expect(TokenType.LBRACE);
        List<String> constants = new ArrayList<>();
        while (is(TokenType.IDENT)) {
            constants.add(advance().text);
            if (!match(TokenType.COMMA)) break;
        }
        if (constants.isEmpty()) throw error(peek(), "枚举至少需要 1 个常量");
        StringBuilder extra = new StringBuilder();
        if (match(TokenType.SEMI)) {
            int start = pos;
            int depth = 0;
            while (!is(TokenType.EOF)) {
                if (is(TokenType.LBRACE)) depth++;
                else if (is(TokenType.RBRACE)) {
                    if (depth == 0) break;
                    depth--;
                }
                advance();
            }
            extra.append(tokensToText(start, pos));
        }
        expect(TokenType.RBRACE);

        StringBuilder src = new StringBuilder();
        src.append("public final class ").append(name.text).append(" {\n");
        src.append("  private final String name;\n");
        src.append("  private final int ordinal;\n");
        src.append("  private ").append(name.text).append("(String name, int ordinal) {\n");
        src.append("    this.name = name;\n");
        src.append("    this.ordinal = ordinal;\n");
        src.append("  }\n");
        src.append("  public String name() { return this.name; }\n");
        src.append("  public int ordinal() { return this.ordinal; }\n");
        src.append("  public String toString() { return this.name; }\n");
        src.append("  public static ").append(name.text).append("[] values() { return new ")
                .append(name.text).append("[] { ");
        for (int i = 0; i < constants.size(); i++) {
            if (i > 0) src.append(", ");
            src.append(name.text).append('.').append(constants.get(i));
        }
        src.append(" }; }\n");
        src.append("  public static ").append(name.text).append(" valueOf(String value) {\n");
        for (String c : constants) {
            src.append("    if (").append(name.text).append('.').append(c)
                    .append(".name().equals(value)) { return ").append(name.text).append('.').append(c).append("; }\n");
        }
        src.append("    throw new IllegalArgumentException(\"No enum constant: \" + value);\n");
        src.append("  }\n");
        for (String c : constants) {
            src.append("  public static final ").append(name.text).append(' ').append(c).append(";\n");
        }
        src.append("  static {\n");
        for (int i = 0; i < constants.size(); i++) {
            src.append("    ").append(name.text).append('.').append(constants.get(i))
                    .append(" = new ").append(name.text).append("(\"").append(constants.get(i))
                    .append("\", ").append(i).append(");\n");
        }
        src.append("  }\n");
        src.append(extra).append("\n}\n");
        Ast.Program unit = Parser.parse(src.toString());
        if (unit.classes.size() != 1) throw error(kw, "枚举降级失败");
        Ast.ClassDecl generated = unit.classes.get(0);
        return new Ast.ClassDecl(generated.name, qualified, generated.fields, generated.methods,
                generated.constructor, false, true, null, generated.interfaces, generated.typeParams,
                annotations, false);
    }

    /** 将 token 区间还原为等价源码文本（用于语法降级）。 */
    private String tokensToText(int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to && i < tokens.size(); i++) {
            if (i > from) sb.append(' ');
            sb.append(tokens.get(i).text);
        }
        return sb.toString();
    }

    /** switch 降级为 if/else 链；支持 int/char/boolean/String 常量与枚举常量标签。 */
    private Ast.Stmt parseSwitch(Token kw) {
        expect(TokenType.LPAREN);
        int subjectStart = pos;
        parseExpression();
        String subject = tokensToText(subjectStart, pos);
        expect(TokenType.RPAREN);
        expect(TokenType.LBRACE);
        List<String> cases = new ArrayList<>();
        List<String> bodies = new ArrayList<>();
        String defaultBody = null;
        while (!is(TokenType.RBRACE)) {
            if (is(TokenType.CASE)) {
                advance();
                int labelStart = pos;
                parseExpression();
                String label = tokensToText(labelStart, pos).trim();
                expect(TokenType.COLON);
                StringBuilder body = new StringBuilder();
                while (!is(TokenType.CASE) && !is(TokenType.DEFAULT)
                        && !is(TokenType.RBRACE) && !is(TokenType.EOF)) {
                    int stStart = pos;
                    parseStatement();
                    String st = tokensToText(stStart, pos).trim();
                    if (!"break ;".equals(st) && !st.isEmpty()) body.append(st).append(' ');
                }
                cases.add(label);
                bodies.add(body.toString());
            } else if (is(TokenType.DEFAULT)) {
                advance();
                expect(TokenType.COLON);
                if (defaultBody != null) throw error(previous(), "default 分支重复");
                StringBuilder body = new StringBuilder();
                while (!is(TokenType.CASE) && !is(TokenType.RBRACE) && !is(TokenType.EOF)) {
                    int stStart = pos;
                    parseStatement();
                    body.append(tokensToText(stStart, pos).trim()).append(' ');
                }
                defaultBody = body.toString();
            } else {
                throw error(peek(), "switch 中只支持 case / default");
            }
        }
        expect(TokenType.RBRACE);
        // 合并 fall-through 的空 case 标签
        List<String> mergedCond = new ArrayList<>();
        List<String> mergedBody = new ArrayList<>();
        for (int i = 0; i < cases.size(); i++) {
            if (bodies.get(i).trim().isEmpty()) {
                int j = i + 1;
                while (j < cases.size() && bodies.get(j).trim().isEmpty()) j++;
                StringBuilder cond = new StringBuilder();
                for (int k = i; k <= Math.min(j, cases.size() - 1); k++) {
                    if (cond.length() > 0) cond.append(" || ");
                    cond.append(switchCondition(subject, cases.get(k)));
                }
                if (j < cases.size()) {
                    mergedCond.add(cond.toString());
                    mergedBody.add(bodies.get(j));
                } else {
                    mergedCond.add(cond.toString());
                    mergedBody.add("");
                }
                i = j;
            } else {
                mergedCond.add(switchCondition(subject, cases.get(i)));
                mergedBody.add(bodies.get(i));
            }
        }
        StringBuilder src = new StringBuilder("{ ");
        for (int i = 0; i < mergedCond.size(); i++) {
            src.append(i == 0 ? "if (" : "else if (").append(mergedCond.get(i)).append(") { ")
                    .append(mergedBody.get(i)).append("} ");
        }
        if (defaultBody != null) {
            src.append(mergedCond.isEmpty() ? "" : "else ").append("{ ").append(defaultBody).append("} ");
        }
        src.append('}');
        return new Parser(new Lexer(src.toString()).scan()).parseBlock();
    }

    private static String switchCondition(String subject, String label) {
        String s = "(" + subject + ")";
        if (label.startsWith("\"")) return s + ".equals(" + label + ")";
        if (label.startsWith("'")) return s + " == " + label;
        int dot = label.lastIndexOf('.');
        String name = dot < 0 ? label : label.substring(dot + 1);
        if (Character.isJavaIdentifierStart(name.charAt(0))) {
            return s + ".name().equals(\"" + name + "\")";
        }
        return s + " == " + label;
    }

    private Ast.ClassDecl parseClass(int modifiers, String packageName) {
        return parseClass(modifiers, packageName, new ArrayList<Ast.Annotation>());
    }

    private Ast.ClassDecl parseClass(int modifiers, String packageName, List<Ast.Annotation> annotations) {
        boolean isInterface = match(TokenType.INTERFACE);
        if (!isInterface) expect(TokenType.CLASS);
        Token name = expect(TokenType.IDENT);
        java.util.Map<String, ZType> typeBounds = new java.util.LinkedHashMap<>();
        List<String> typeParams = parseTypeParams(typeBounds);
        String superClass = null;
        List<String> interfaces = new ArrayList<>();
        List<ZType> superTypeArgs = new ArrayList<>();
        List<List<ZType>> interfaceTypeArgs = new ArrayList<>();
        if (match(TokenType.EXTENDS)) {
            if (isInterface) {
                String n = parseQualifiedName();
                List<ZType> ta = parseSuperTypeArgs();
                interfaces.add(n);
                interfaceTypeArgs.add(ta);
                while (match(TokenType.COMMA)) {
                    String ni = parseQualifiedName();
                    interfaces.add(ni);
                    interfaceTypeArgs.add(parseSuperTypeArgs());
                }
            } else {
                superClass = parseQualifiedName();
                superTypeArgs = parseSuperTypeArgs();
                if (match(TokenType.COMMA)) throw error(peek(), "只能继承一个父类");
            }
        }
        if (match(TokenType.IMPLEMENTS)) {
            String n = parseQualifiedName();
            interfaces.add(n);
            interfaceTypeArgs.add(parseSuperTypeArgs());
            while (match(TokenType.COMMA)) {
                String ni = parseQualifiedName();
                interfaces.add(ni);
                interfaceTypeArgs.add(parseSuperTypeArgs());
            }
        }
        String qualified = packageName.isEmpty() ? name.text : packageName + "." + name.text;
        expect(TokenType.LBRACE);
        boolean isAbstract = (modifiers & MOD_ABSTRACT) != 0 || isInterface;
        List<Ast.FieldDecl> fields = new ArrayList<>();
        List<Ast.MethodDecl> methods = new ArrayList<>();
        List<Ast.ConstructorDecl> constructors = new ArrayList<>();
        List<Ast.Stmt> staticInitStmts = new ArrayList<>();
        List<Ast.ClassDecl> nested = new ArrayList<>();
        while (!is(TokenType.RBRACE)) {
            if (is(TokenType.EOF)) throw error(peek(), "类缺少 }");
            List<Ast.Annotation> memberAnns = parseAnnotations();
            int memberMods = parseModifiers();
            if (is(TokenType.AT) && peek(1).type == TokenType.INTERFACE) {
                nested.add(parseAnnotationDecl(memberMods, qualified, memberAnns));
                continue;
            }
            if (is(TokenType.ENUM)) {
                nested.add(parseEnum(memberMods, qualified, memberAnns));
                continue;
            }
            if (is(TokenType.INTERFACE) || is(TokenType.CLASS)) {
                nested.add(parseClass(memberMods, qualified, memberAnns));
                continue;
            }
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
                        true, qualified + "." + memberName.text, new ArrayList<String>(),
                        false, memberAnns, null));
                continue;
            }
            if (is(TokenType.IDENT) && peek().text.equals(name.text) && peek(1).type == TokenType.LPAREN) {
                if (isInterface) throw error(peek(), "接口不能声明构造器");
                Ast.ConstructorDecl ctor = parseConstructor();
                for (Ast.ConstructorDecl prev : constructors) {
                    if (sameParamTypes(prev.params, ctor.params)) {
                        throw error(peek(), "构造器签名重复");
                    }
                }
                constructors.add(ctor);
                continue;
            }
            // v1 兼容语法：fn name(params) -> type { ... } 为实例方法
            if (is(TokenType.FN)) {
                Ast.MethodDecl m = parseV1Function(memberMods, memberAnns);
                methods.add(m);
                continue;
            }
            // v1 兼容语法：var name: type = init; 为字段
            if (is(TokenType.VAR)) {
                fields.add(moveStaticInit(parseV1Field(memberMods, memberAnns), qualified, staticInitStmts));
                continue;
            }
            List<String> methodTypeParams = new ArrayList<>();
            java.util.Map<String, ZType> methodTypeBounds = new java.util.LinkedHashMap<>();
            if (is(TokenType.LT)) methodTypeParams = parseTypeParams(methodTypeBounds);
            ZType type = parseType();
            Token memberName = expect(TokenType.IDENT);
            if (is(TokenType.LPAREN)) {
                Ast.MethodDecl method = parseMethodTail(memberName, type, memberMods, memberAnns,
                        methodTypeParams, methodTypeBounds);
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
                            new Ast.FieldDecl(memberName.text, type, init, isPrivate, isStatic, isFinal, memberAnns),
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
        if (isAbstract && (modifiers & MOD_FINAL) != 0) throw error(name, "abstract 类不能同时声明 final");
        Ast.ClassDecl decl = new Ast.ClassDecl(name.text, qualified, fields, methods, constructors,
                isInterface, (modifiers & MOD_FINAL) != 0, isAbstract, superClass, interfaces, typeParams,
                typeBounds, annotations, false);
        decl.superTypeArgs = superTypeArgs;
        decl.interfaceTypeArgs = interfaceTypeArgs;
        decl.nested.addAll(nested);
        decl.isStaticNested = (modifiers & MOD_STATIC) != 0;
        return decl;
    }

    private static boolean sameParamTypes(List<Ast.Param> a, List<Ast.Param> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).type.equals(b.get(i).type)) return false;
        }
        return true;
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
                field.isStatic, field.isFinal, field.annotations);
    }

    private List<String> parseTypeParams() {
        return parseTypeParams(new java.util.LinkedHashMap<String, ZType>());
    }

    /** 解析 <T, U extends Bound>；上界写入 bounds（未声明上界不写入，默认 Object）。 */
    private List<String> parseTypeParams(java.util.Map<String, ZType> bounds) {
        List<String> params = new ArrayList<>();
        if (!match(TokenType.LT)) return params;
        do {
            String name = expect(TokenType.IDENT).text;
            params.add(name);
            if (match(TokenType.EXTENDS)) bounds.put(name, parseType());
        } while (match(TokenType.COMMA));
        expect(TokenType.GT);
        return params;
    }

    // ---------- v1 兼容语法：fn / var / -> ----------

    /** fn name(p1: T1, ...) -> R { ... }；无 -> 时返回 void。 */
    private Ast.MethodDecl parseV1Function(int modifiers) {
        return parseV1Function(modifiers, new ArrayList<Ast.Annotation>());
    }

    private Ast.MethodDecl parseV1Function(int modifiers, List<Ast.Annotation> annotations) {
        expect(TokenType.FN);
        Token name = expect(TokenType.IDENT);
        List<Ast.Param> params = parseV1Params();
        ZType returnType = match(TokenType.ARROW) ? parseType() : ZType.VOID;
        Ast.Block body = parseBlock();
        return new Ast.MethodDecl(name.text, returnType, params, body,
                (modifiers & MOD_STATIC) != 0, (modifiers & MOD_PRIVATE) != 0, name,
                false, null, new ArrayList<String>(), false, annotations, null);
    }

    /** var name: type [= init]; */
    private Ast.FieldDecl parseV1Field(int modifiers) {
        return parseV1Field(modifiers, new ArrayList<Ast.Annotation>());
    }

    private Ast.FieldDecl parseV1Field(int modifiers, List<Ast.Annotation> annotations) {
        expect(TokenType.VAR);
        Token name = expect(TokenType.IDENT);
        expect(TokenType.COLON);
        ZType type = parseType();
        Ast.Expr init = match(TokenType.ASSIGN) ? parseExpression() : null;
        expect(TokenType.SEMI);
        return new Ast.FieldDecl(name.text, type, init, (modifiers & MOD_PRIVATE) != 0,
                false, false, annotations,
                (modifiers & MOD_VOLATILE) != 0, (modifiers & MOD_TRANSIENT) != 0);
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
        return parseMethodOrFunction(className, modifiers, new ArrayList<Ast.Annotation>());
    }

    private Ast.MethodDecl parseMethodOrFunction(String className, int modifiers,
                                                  List<Ast.Annotation> annotations) {
        List<String> typeParams = new ArrayList<>();
        java.util.Map<String, ZType> typeBounds = new java.util.LinkedHashMap<>();
        if (is(TokenType.LT)) typeParams = parseTypeParams(typeBounds);
        ZType type = parseType();
        Token name = expect(TokenType.IDENT);
        return parseMethodTail(name, type, modifiers, annotations, typeParams, typeBounds);
    }

    private Ast.MethodDecl parseMethodTail(Token name, ZType returnType, int modifiers) {
        return parseMethodTail(name, returnType, modifiers, new ArrayList<Ast.Annotation>());
    }

    private Ast.MethodDecl parseMethodTail(Token name, ZType returnType, int modifiers,
                                           List<Ast.Annotation> annotations) {
        return parseMethodTail(name, returnType, modifiers, annotations,
                new ArrayList<String>(), new java.util.LinkedHashMap<String, ZType>());
    }

    private Ast.MethodDecl parseMethodTail(Token name, ZType returnType, int modifiers,
                                           List<Ast.Annotation> annotations,
                                           List<String> typeParams,
                                           java.util.Map<String, ZType> typeBounds) {
        List<Ast.Param> params = parseParams();
        List<String> throwsTypes = new ArrayList<>();
        if (match(TokenType.THROWS)) {
            throwsTypes.add(parseQualifiedName());
            while (match(TokenType.COMMA)) throwsTypes.add(parseQualifiedName());
        }
        Ast.Block body = is(TokenType.SEMI) ? null : parseBlock();
        if (body == null) advance();
        Ast.MethodDecl md = new Ast.MethodDecl(name.text, returnType, params, body,
                (modifiers & MOD_STATIC) != 0, (modifiers & MOD_PRIVATE) != 0, name,
                false, null, throwsTypes, (modifiers & MOD_FINAL) != 0,
                (modifiers & MOD_ABSTRACT) != 0, annotations, null, typeParams, typeBounds);
        md.isDefault = (modifiers & MOD_DEFAULT) != 0;
        return md;
    }

    private Ast.ConstructorDecl parseConstructor() {
        Token kw = advance();
        List<Ast.Param> params = parseParams();
        List<String> throwsTypes = new ArrayList<>();
        if (match(TokenType.THROWS)) {
            throwsTypes.add(parseQualifiedName());
            while (match(TokenType.COMMA)) throwsTypes.add(parseQualifiedName());
        }
        Ast.Block body = parseBlock();
        return new Ast.ConstructorDecl(params, body, kw, throwsTypes);
    }

    private List<Ast.Param> parseParams() {
        expect(TokenType.LPAREN);
        List<Ast.Expr> ignored = new ArrayList<>();
        List<Ast.Param> params = new ArrayList<>();
        if (!is(TokenType.RPAREN)) {
            do {
                List<Ast.Annotation> paramAnns = parseAnnotations();
                int paramMods = parseModifiers();
                ZType type = parseType();
                boolean varargs = match(TokenType.ELLIPSIS);
                Token name = expect(TokenType.IDENT);
                params.add(new Ast.Param(name.text, varargs ? ZType.array(type) : type,
                        (paramMods & MOD_FINAL) != 0, varargs, paramAnns));
                if (varargs && !is(TokenType.RPAREN)) {
                    throw error(peek(), "可变参数必须是最后一个参数");
                }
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
        if (match(TokenType.SWITCH)) return parseSwitch(t);
        if (match(TokenType.SYNCHRONIZED)) {
            expect(TokenType.LPAREN);
            Ast.Expr lock = parseExpression();
            expect(TokenType.RPAREN);
            Ast.Block body = parseBlock();
            return new Ast.Synchronized(t, lock, body);
        }
        if (match(TokenType.TRY)) {
            // try (AutoCloseable r = expr; ...) 降级为资源声明 + 外层 try/finally 逆序 close()
            List<Ast.VarDecl> resources = new ArrayList<>();
            if (match(TokenType.LPAREN)) {
                do {
                    ZType type = parseType();
                    Token name = expect(TokenType.IDENT);
                    expect(TokenType.ASSIGN);
                    Ast.Expr init = parseExpression();
                    resources.add(new Ast.VarDecl(name, name.text, type, init, true));
                } while (match(TokenType.SEMI));
                expect(TokenType.RPAREN);
            }
            Ast.Block body = parseBlock();
            List<Ast.Catch> catches = new ArrayList<>();
            while (match(TokenType.CATCH)) {
                expect(TokenType.LPAREN);
                ZType first = parseType();
                List<ZType> types = new ArrayList<>();
                types.add(first);
                while (match(TokenType.BIT_OR)) types.add(parseType());
                Token name = expect(TokenType.IDENT);
                expect(TokenType.RPAREN);
                catches.add(new Ast.Catch(name, first, types, name.text, parseBlock()));
            }
            Ast.Block finallyBlock = match(TokenType.FINALLY) ? parseBlock() : null;
            if (resources.isEmpty() && catches.isEmpty() && finallyBlock == null) {
                throw error(t, "try 必须带 catch 或 finally");
            }
            if (resources.isEmpty()) return new Ast.Try(t, body, catches, finallyBlock);
            Ast.Stmt core = catches.isEmpty() ? body : new Ast.Try(t, body, catches, null);
            List<Ast.Stmt> lowered = new ArrayList<>();
            lowered.addAll(resources);
            List<Ast.Stmt> closers = new ArrayList<>();
            for (int i = resources.size() - 1; i >= 0; i--) {
                Token name = new Token(TokenType.IDENT, resources.get(i).name, null,
                        resources.get(i).token.line, resources.get(i).token.column);
                Ast.Expr var = new Ast.Var(name, name.text);
                Ast.Expr cond = new Ast.Binary(var,
                        new Token(TokenType.NE, "!=", null, name.line, name.column),
                        new Ast.Literal(name, null, ZType.OBJECT));
                Ast.Expr call = new Ast.Call(new Ast.FieldAccess(var, "close", name), name, new ArrayList<>());
                closers.add(new Ast.If(name, cond, new Ast.ExprStmt(name, call), null));
            }
            if (finallyBlock != null) closers.addAll(finallyBlock.statements);
            lowered.add(new Ast.Try(t, new Ast.Block(t, Collections.singletonList(core)),
                    new ArrayList<>(), new Ast.Block(t, closers)));
            return new Ast.Block(t, lowered);
        }
        if (match(TokenType.THROW)) {
            Ast.Expr value = parseExpression();
            expect(TokenType.SEMI);
            return new Ast.Throw(t, value);
        }
        if (match(TokenType.ASSERT)) {
            Ast.Expr cond = parseExpression();
            Ast.Expr msg = match(TokenType.COLON) ? parseExpression() : null;
            expect(TokenType.SEMI);
            return new Ast.Assert(t, cond, msg);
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
        if (is(TokenType.THIS) && peek(1).type == TokenType.LPAREN) {
            advance();
            expect(TokenType.LPAREN);
            List<Ast.Expr> args = new ArrayList<>();
            if (!is(TokenType.RPAREN)) {
                do { args.add(parseExpression()); } while (match(TokenType.COMMA));
            }
            expect(TokenType.RPAREN);
            expect(TokenType.SEMI);
            return new Ast.ThisCall(t, args);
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
                int mods = parseModifiers();
                Token typeToken = peek();
                ZType elemType = parseType();
                Token name = expect(TokenType.IDENT);
                if (match(TokenType.COLON)) {
                    Ast.Expr source = parseExpression();
                    expect(TokenType.RPAREN);
                    return new Ast.ForEach(t, name.text, elemType, source, parseStatement());
                }
                Ast.Expr initExpr = null;
                if (match(TokenType.ASSIGN)) initExpr = parseExpression();
                while (match(TokenType.COMMA)) throw error(previous(), "暂不支持逗号分隔的多变量声明");
                expect(TokenType.SEMI);
                init = new Ast.VarDecl(typeToken, name.text, elemType, initExpr, (mods & MOD_FINAL) != 0);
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
            case LT: case LE: case GT: case GE: case INSTANCEOF: return 7;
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
            if (op.type == TokenType.INSTANCEOF) {
                // instanceof 降级为原生 object.instanceOf(value, "TypeName")
                String typeName = Sema.qualifiedNameOf(right);
                if (typeName == null) throw error(op, "instanceof 右侧必须是类型名");
                List<Ast.Expr> args = new ArrayList<>();
                args.add(left);
                args.add(new Ast.Literal(op, typeName, ZType.STRING));
                left = new Ast.Call(new Ast.Var(op, "object.instanceOf"), op, args);
                continue;
            }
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
        if (isLambdaAhead()) return parseLambda();
        if (isCastAhead()) {
            advance();
            ZType type = parseType();
            expect(TokenType.RPAREN);
            return new Ast.Cast(op, type, parseUnary());
        }
        return parsePostfix();
    }

    /** 判断当前位置是否为 Lambda：x -> ... 或 (params) -> ... */
    private boolean isLambdaAhead() {
        if (is(TokenType.IDENT) && peek(1).type == TokenType.ARROW) return true;
        if (!is(TokenType.LPAREN)) return false;
        int depth = 0;
        for (int i = pos; i < tokens.size(); i++) {
            TokenType tt = tokens.get(i).type;
            if (tt == TokenType.LPAREN) depth++;
            else if (tt == TokenType.RPAREN) {
                depth--;
                if (depth == 0) return i + 1 < tokens.size() && tokens.get(i + 1).type == TokenType.ARROW;
            }
        }
        return false;
    }

    private Ast.Expr parseLambda() {
        Token start = peek();
        List<Ast.Param> params = new ArrayList<>();
        if (is(TokenType.IDENT)) {
            Token name = advance();
            params.add(new Ast.Param(name.text, ZType.OBJECT));
        } else {
            expect(TokenType.LPAREN);
            if (!is(TokenType.RPAREN)) {
                do {
                    Token first = peek();
                    ZType type = ZType.OBJECT;
                    if (isPrimitiveType(first.type)
                            || (first.type == TokenType.IDENT && peek(1).type == TokenType.IDENT)) {
                        type = parseType();
                    }
                    Token name = expect(TokenType.IDENT);
                    params.add(new Ast.Param(name.text, type));
                } while (match(TokenType.COMMA));
            }
            expect(TokenType.RPAREN);
        }
        expect(TokenType.ARROW);
        if (is(TokenType.LBRACE)) return new Ast.Lambda(start, params, null, parseBlock());
        return new Ast.Lambda(start, params, parseExpression(), null);
    }

    private boolean isCastAhead() {
        if (!is(TokenType.LPAREN)) return false;
        Token next = peek(1);
        if (isPrimitiveType(next.type)) return peek(2).type == TokenType.RPAREN;
        // (Name) 既可能是强转也可能是括号表达式；只有其后紧跟表达式起始符号时才判为强转。
        if (next.type == TokenType.IDENT && peek(2).type == TokenType.RPAREN) {
            TokenType after = peek(3).type;
            switch (after) {
                case IDENT: case PRINT: case THIS: case SUPER: case NEW:
                case NULL: case TRUE: case FALSE: case LPAREN:
                case INT_LIT: case LONG_LIT: case FLOAT_LIT: case DOUBLE_LIT:
                case CHAR_LIT: case STRING_LIT: case PLUS: case MINUS: case BANG:
                    return true;
                default:
                    return false;
            }
        }
        return false;
    }

    private Ast.Expr parsePostfix() {
        Ast.Expr expr = parsePrimary();
        while (true) {
            if (match(TokenType.DOUBLE_COLON)) {
                Token name = expectMemberName();
                Token argName = new Token(TokenType.IDENT, "$$mr", null, name.line, name.column);
                Ast.Var arg = new Ast.Var(argName, "$$mr");
                Ast.Expr target = new Ast.FieldAccess(expr, name.text, name);
                List<Ast.Expr> args = new ArrayList<>();
                args.add(arg);
                Ast.Call call = new Ast.Call(target, name, args);
                List<Ast.Param> params = new ArrayList<>();
                params.add(new Ast.Param("$$mr", ZType.OBJECT));
                expr = new Ast.Lambda(name, params, call, null);
            } else if (is(TokenType.DOT) && peek(1).type == TokenType.NEW) {
                // 限定内部实例创建：outer.new Inner(args) { ... }
                advance();
                Token newTok = advance();
                Ast.New inner = (Ast.New) parseNewExpr(newTok);
                inner.enclosingInstance = expr;
                expr = inner;
            } else if (match(TokenType.DOT)) {
                if (is(TokenType.LT) && looksLikeCallTypeArgs(true)) {
                    expect(TokenType.LT);
                    List<ZType> typeArgs = new ArrayList<>();
                    do { typeArgs.add(parseType()); } while (match(TokenType.COMMA));
                    expect(TokenType.GT);
                    pendingCallTypeArgs = typeArgs;
                }
                Token name = expectMemberName();
                expr = new Ast.FieldAccess(expr, name.text, name);
            } else if (is(TokenType.LT) && looksLikeCallTypeArgs()) {
                expect(TokenType.LT);
                List<ZType> typeArgs = new ArrayList<>();
                do { typeArgs.add(parseType()); } while (match(TokenType.COMMA));
                expect(TokenType.GT);
                Token open = expect(TokenType.LPAREN);
                List<Ast.Expr> args = new ArrayList<>();
                if (!is(TokenType.RPAREN)) {
                    do { args.add(parseExpression()); } while (match(TokenType.COMMA));
                }
                expect(TokenType.RPAREN);
                expr = new Ast.Call(expr, open, args, typeArgs);
            } else if (is(TokenType.LPAREN)) {
                Token open = advance();
                List<Ast.Expr> args = new ArrayList<>();
                if (!is(TokenType.RPAREN)) {
                    do { args.add(parseExpression()); } while (match(TokenType.COMMA));
                }
                expect(TokenType.RPAREN);
                List<ZType> explicit = pendingCallTypeArgs;
                pendingCallTypeArgs = null;
                expr = new Ast.Call(expr, open, args, explicit);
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

    /** 解析 new 表达式：数组创建、对象创建、匿名类体与限定内部实例创建。 */
    private Ast.Expr parseNewExpr(Token t) {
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
            // 普通对象创建：new a.b.C(...) 或 new a.b.C<T>(...) 或 new a.b.C<>(...) (diamond)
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
            boolean diamond = elementType.typeArgs.size() == 1
                    && elementType.typeArgs.get(0).kind == ZType.Kind.WILDCARD;
            Ast.New created = new Ast.New(t, rawName, args,
                    diamond ? new ArrayList<ZType>() : elementType.typeArgs, diamond);
            if (is(TokenType.LBRACE)) created.anonymousBody = parseAnonymousBody();
            return created;
        }
        String className = parseQualifiedName();
        expect(TokenType.LPAREN);
        List<Ast.Expr> args = new ArrayList<>();
        if (!is(TokenType.RPAREN)) {
            do { args.add(parseExpression()); } while (match(TokenType.COMMA));
        }
        expect(TokenType.RPAREN);
        Ast.New created = new Ast.New(t, className, args);
        if (is(TokenType.LBRACE)) created.anonymousBody = parseAnonymousBody();
        return created;
    }

    /** 将匿名类体 { ... } 解析为等价类声明，复用类体解析逻辑。 */
    private Ast.ClassDecl parseAnonymousBody() {
        Token open = expect(TokenType.LBRACE);
        int start = pos;
        int depth = 1;
        while (!is(TokenType.EOF) && depth > 0) {
            if (is(TokenType.LBRACE)) depth++;
            else if (is(TokenType.RBRACE)) depth--;
            if (depth > 0) advance();
        }
        int end = pos;
        expect(TokenType.RBRACE);
        StringBuilder src = new StringBuilder();
        if (!activePackage.isEmpty()) src.append("package ").append(activePackage).append(";\n");
        for (String imp : activeImports) src.append("import ").append(imp).append(";\n");
        src.append("public class __Anon { ").append(tokensToText(start, end)).append(" }");
        Ast.Program unit = Parser.parse(src.toString());
        if (unit.classes.size() != 1) throw error(open, "匿名类体解析失败");
        Ast.ClassDecl anon = unit.classes.get(0);
        anon.isAnonymous = true;
        return anon;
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
        if (t.type == TokenType.NEW) return parseNewExpr(t);
        if (t.type == TokenType.LPAREN) {
            Ast.Expr inner = parseExpression();
            expect(TokenType.RPAREN);
            return inner;
        }
        throw error(t, "无法解析表达式: " + t.text);
    }

    /** 仅当 <类型列表> 后紧跟 ( 或 .method( 时视为显式泛型实参，避免与小于比较混淆。 */
    private boolean looksLikeCallTypeArgs() {
        return looksLikeCallTypeArgs(false);
    }

    private boolean looksLikeCallTypeArgs(boolean afterDot) {
        int i = pos + 1;
        int depth = 1;
        while (i < tokens.size() && depth > 0) {
            TokenType tt = tokens.get(i).type;
            if (tt == TokenType.LT) depth++;
            else if (tt == TokenType.GT) depth--;
            else if (tt != TokenType.IDENT && tt != TokenType.COMMA && tt != TokenType.DOT
                    && tt != TokenType.LBRACKET && tt != TokenType.RBRACKET) return false;
            i++;
        }
        if (depth != 0) return false;
        if (afterDot) return i + 1 < tokens.size()
                && tokens.get(i).type == TokenType.IDENT
                && tokens.get(i + 1).type == TokenType.LPAREN;
        return i < tokens.size() && tokens.get(i).type == TokenType.LPAREN;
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
                if (!is(TokenType.GT)) {
                    do { args.add(parseTypeArg()); } while (match(TokenType.COMMA));
                }
                expect(TokenType.GT);
                // 空 <> 表示 diamond：标记为待推断（用空实参 + 特判），由 Sema 用目标类型推断。
                if (args.isEmpty()) {
                    base = ZType.generic(rawName, java.util.Collections.singletonList(ZType.UNBOUNDED_WILDCARD));
                } else {
                    base = ZType.generic(rawName, args);
                }
            } else {
                base = "Object".equals(rawName) ? ZType.OBJECT : ZType.ref(rawName);
            }
        } else if (t.type == TokenType.QUESTION) {
            base = parseWildcard();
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

    /** 类型实参：具体类型或通配符（? / ? extends T / ? super T）。 */
    private ZType parseTypeArg() {
        if (is(TokenType.QUESTION)) {
            advance();
            return parseWildcardTail();
        }
        return parseType();
    }

    /** 已消费 ?，解析通配符的 extends / super 约束。 */
    private ZType parseWildcard() {
        return parseWildcardTail();
    }

    private ZType parseWildcardTail() {
        if (match(TokenType.EXTENDS)) {
            return ZType.wildcard(parseType(), null);
        }
        if (match(TokenType.SUPER)) {
            return ZType.wildcard(null, parseType());
        }
        return ZType.UNBOUNDED_WILDCARD;
    }

    private int parseModifiers() {
        int mods = 0;
        while (true) {
            if (match(TokenType.PUBLIC)) mods |= MOD_PUBLIC;
            else if (match(TokenType.PRIVATE)) mods |= MOD_PRIVATE;
            else if (match(TokenType.PROTECTED)) mods |= MOD_PROTECTED;
            else if (match(TokenType.STATIC)) mods |= MOD_STATIC;
            else if (match(TokenType.FINAL)) mods |= MOD_FINAL;
            else if (match(TokenType.ABSTRACT)) mods |= MOD_ABSTRACT;
            else if (match(TokenType.VOLATILE)) mods |= MOD_VOLATILE;
            else if (match(TokenType.TRANSIENT)) mods |= MOD_TRANSIENT;
            else if (match(TokenType.DEFAULT)) mods |= MOD_DEFAULT;
            else return mods;
        }
    }

    private static final int MOD_PUBLIC = 1;
    private static final int MOD_PRIVATE = 2;
    private static final int MOD_PROTECTED = 4;
    private static final int MOD_STATIC = 8;
    private static final int MOD_FINAL = 16;
    private static final int MOD_ABSTRACT = 32;
    private static final int MOD_VOLATILE = 64;
    private static final int MOD_TRANSIENT = 128;
    private static final int MOD_DEFAULT = 256;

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
