package z.interop.j8;

import z.lang.Token;
import z.lang.TokenType;
import z.lang.ZType;
import z.lang.ast.Ast;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Java 8 字节码 → Z AST（TSL-J8 P2，单一 IR）。
 *
 * <p>解析 class 结构并把方法体中的 JVM 指令折叠为 Z AST 表达式与结构化语句
 * （if / while / break / continue / return / throw），结果直接交给 {@code Sema}
 * 静态检查并进入 Z 的 Catalog/ObjectStore，因此可参与 TSL 事务与实时改类。
 * 未覆盖的 JVM 特性给出明确诊断，不 silently 降级为宿主 JVM 执行。</p>
 */
public final class Java8ToZAst {
    private static final int ACC_PUBLIC = 0x0001;
    private static final int ACC_PRIVATE = 0x0002;
    private static final int ACC_STATIC = 0x0008;
    private static final int ACC_FINAL = 0x0010;
    private static final int ACC_INTERFACE = 0x0200;
    private static final int ACC_ABSTRACT = 0x0400;
    private static final int ACC_SYNTHETIC = 0x1000;

    private Java8ToZAst() {}

    public static final class Result {
        public final Ast.Program program;
        public final List<String> diagnostics;
        public final List<String> unsupported;
        public final List<String> externDowngrades;
        public final String mainClass;

        Result(Ast.Program program, List<String> diagnostics, List<String> unsupported,
               List<String> externDowngrades, String mainClass) {
            this.program = program;
            this.diagnostics = Collections.unmodifiableList(diagnostics);
            this.unsupported = Collections.unmodifiableList(unsupported);
            this.externDowngrades = Collections.unmodifiableList(externDowngrades);
            this.mainClass = mainClass;
        }

        /** 存在不兼容内容时拒绝导入，避免把不完整或错误语义安装进运行时。 */
        public void requireCompatible() {
            if (!unsupported.isEmpty()) {
                throw new IllegalArgumentException(
                        "导入失败：jar 含不兼容内容（仅支持 Java 8 及以下 major ≤ 52 与已映射子集），共 "
                        + unsupported.size() + " 项: " + String.join(" | ", unsupported));
            }
        }

        /** 兼容/不支持清单（供 CLI 与 Web 展示）。 */
        public Map<String, Object> coverage() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("mainClass", mainClass);
            m.put("classes", program.classes.size());
            m.put("diagnostics", diagnostics);
            m.put("unsupported", unsupported);
            m.put("externDowngrades", externDowngrades);
            m.put("transactionSafe", externDowngrades.isEmpty());
            return m;
        }
    }

    public static Result fromJar(Path jar) throws IOException {
        return fromClasses(JarImporter.readClasses(jar));
    }

    /** 从内存 jar 字节反编译（供 Web / 嵌入式导入，不写临时文件）。 */
    public static Result fromJarBytes(byte[] jarBytes) throws IOException {
        return fromClasses(JarImporter.readClasses(jarBytes));
    }

    public static Result fromClasses(List<BytecodeDecoder.ClassFile> files) {
        List<String> diagnostics = new ArrayList<>();
        List<String> unsupported = new ArrayList<>();
        List<String> externDowngrades = new ArrayList<>();
        List<Ast.ExternDecl> externs = new ArrayList<>();
        List<Ast.ClassDecl> classes = new ArrayList<>();
        String mainClass = null;
        for (BytecodeDecoder.ClassFile cf : files) {
            if (!"java/lang/Object".equals(cf.className) && (cf.access & ACC_SYNTHETIC) != 0) continue;
            String mapped = StdlibMapper.mapClass(cf.className);
            if (mapped == null) {
                unsupported.add("不支持的 Java 标准类: " + cf.className);
                continue;
            }
            if (cf.major > BytecodeDecoder.JAVA8_MAJOR) {
                unsupported.add("class 版本高于 Java 8（major > 52）: " + cf.className + " major=" + cf.major);
                continue;
            }
            classes.add(convertClass(cf, mapped, diagnostics, unsupported, externs, externDowngrades));
            if (mainClass == null && hasMain(cf)) mainClass = mapped;
        }
        List<Ast.MethodDecl> functions = new ArrayList<>();
        if (mainClass != null) {
            for (Ast.ClassDecl c : classes) {
                if (!mainClass.equals(c.qualifiedName())) continue;
                Ast.MethodDecl removed = null;
                for (Iterator<Ast.MethodDecl> it = c.methods.iterator(); it.hasNext();) {
                    Ast.MethodDecl m = it.next();
                    if (m.isStatic && "main".equals(m.name) && m.params.size() == 1
                            && m.params.get(0).type.isArray() && m.params.get(0).type.elementType.isString()) {
                        removed = m;
                        it.remove();
                        break;
                    }
                }
                if (removed != null) {
                    List<Ast.Stmt> mainBody = new ArrayList<>();
                    mainBody.add(new Ast.VarDecl(tok(TokenType.IDENT, removed.params.get(0).name),
                            removed.params.get(0).name, ZType.array(ZType.STRING),
                            new Ast.ArrayNew(tok(TokenType.NEW, "new"), ZType.STRING,
                                    new Ast.Literal(tok(TokenType.INT_LIT, "0"), 0, ZType.INT)), false));
                    mainBody.addAll(removed.body.statements);
                    functions.add(new Ast.MethodDecl("main", ZType.VOID,
                            new ArrayList<Ast.Param>(), new Ast.Block(null, mainBody),
                            true, false, null));
                }
                break;
            }
        }
        Ast.Program program = new Ast.Program("", new ArrayList<String>(), classes,
                functions, externs);
        return new Result(program, diagnostics, unsupported, externDowngrades, mainClass);
    }

    private static boolean hasMain(BytecodeDecoder.ClassFile cf) {
        for (BytecodeDecoder.Method m : cf.methods) {
            if ((m.access & (ACC_PUBLIC | ACC_STATIC)) == (ACC_PUBLIC | ACC_STATIC)
                    && "main".equals(m.name) && "([Ljava/lang/String;)V".equals(m.descriptor)) return true;
        }
        return false;
    }

    private static Ast.ClassDecl convertClass(BytecodeDecoder.ClassFile cf, String mapped,
                                              List<String> diagnostics, List<String> unsupported,
                                              List<Ast.ExternDecl> externs,
                                              List<String> externDowngrades) {
        String shortName = mapped.contains(".") ? mapped.substring(mapped.lastIndexOf('.') + 1) : mapped;
        Map<String, Ast.Expr> clinitInit = new LinkedHashMap<>();
        for (BytecodeDecoder.Method cm : cf.methods) {
            if (!"<clinit>".equals(cm.name) || cm.code == null) continue;
            Ast.Block cb = new MethodDecompiler(cf, cm, new ArrayList<Ast.Param>(), true,
                    diagnostics, unsupported, externs, externDowngrades).decompile();
            for (Ast.Stmt s : cb.statements) {
                if (s instanceof Ast.VarDecl || s instanceof Ast.Return) continue;
                if (s instanceof Ast.ExprStmt) {
                    Ast.Expr e = ((Ast.ExprStmt) s).expr;
                    if (e instanceof Ast.Assign) {
                        Ast.Assign as = (Ast.Assign) e;
                        if (as.target instanceof Ast.FieldAccess
                                && ((Ast.FieldAccess) as.target).object instanceof Ast.Var) {
                            clinitInit.put(((Ast.FieldAccess) as.target).name, as.value);
                            continue;
                        }
                    }
                }
                diagnostics.add(cf.className + " <clinit> 非静态字段赋值语句未转换");
            }
        }
        List<Ast.FieldDecl> fields = new ArrayList<>();
        List<Ast.Stmt> clinitStmts = new ArrayList<>();
        for (BytecodeDecoder.Field f : cf.fields) {
            if ((f.access & ACC_SYNTHETIC) != 0) continue;
            ZType type = StdlibMapper.descriptorToType(f.descriptor);
            boolean isStatic = (f.access & ACC_STATIC) != 0;
            Ast.Expr init = clinitInit.containsKey(f.name) ? clinitInit.get(f.name)
                    : (f.constantValue == null ? null : constantExpr(f.constantValue, type));
            if (isStatic && init != null) {
                Token at = init.token;
                Ast.Expr target = new Ast.FieldAccess(new Ast.Var(at, mapped), f.name, at);
                clinitStmts.add(new Ast.ExprStmt(at, new Ast.Assign(
                        target, tok(TokenType.ASSIGN, "="), init)));
                init = null;
            }
            fields.add(new Ast.FieldDecl(f.name, type, init,
                    (f.access & ACC_PRIVATE) != 0, isStatic, (f.access & ACC_FINAL) != 0));
        }
        List<Ast.ConstructorDecl> ctors = new ArrayList<>();
        List<Ast.MethodDecl> methods = new ArrayList<>();
        for (BytecodeDecoder.Method m : cf.methods) {
            if ((m.access & ACC_SYNTHETIC) != 0) continue;
            boolean isStatic = (m.access & ACC_STATIC) != 0;
            boolean isPrivate = (m.access & ACC_PRIVATE) != 0;
            List<Ast.Param> params = new ArrayList<>();
            List<ZType> ptypes = StdlibMapper.descriptorToParams(m.descriptor);
            for (int i = 0; i < ptypes.size(); i++) {
                params.add(new Ast.Param("p" + i, ptypes.get(i)));
            }
            if ("<init>".equals(m.name)) {
                if (m.code == null) {
                    unsupported.add(cf.className + ".<init> 无方法体");
                    continue;
                }
                Ast.Block body = new MethodDecompiler(cf, m, params, false, diagnostics,
                        unsupported, externs, externDowngrades).decompile();
                ctors.add(new Ast.ConstructorDecl(params, body, null, new ArrayList<String>(m.exceptions)));
            } else if ("<clinit>".equals(m.name)) {
                // 已在上方转为静态字段初始值
            } else {
                ZType ret = StdlibMapper.descriptorToReturn(m.descriptor);
                Ast.Block body = m.code == null ? null
                        : new MethodDecompiler(cf, m, params, isStatic, diagnostics,
                                unsupported, externs, externDowngrades).decompile();
                methods.add(new Ast.MethodDecl(m.name, ret, params, body, isStatic, isPrivate, null,
                        false, null, new ArrayList<String>(m.exceptions),
                        (m.access & ACC_FINAL) != 0, (m.access & ACC_ABSTRACT) != 0,
                        new ArrayList<Ast.Annotation>(), null));
            }
        }
        if (!clinitStmts.isEmpty()) {
            methods.add(new Ast.MethodDecl("<clinit>", ZType.VOID,
                    new ArrayList<Ast.Param>(), new Ast.Block(null, clinitStmts),
                    true, false, null, false, null, new ArrayList<String>(), true));
        }
        String superClass = null;
        if (cf.superClass != null && !"java.lang.Object".equals(cf.superClass)) {
            superClass = StdlibMapper.mapClass(cf.superClass);
            if (superClass == null) {
                unsupported.add("不支持的父类: " + cf.className + " extends " + cf.superClass);
                superClass = null;
            }
        }
        List<String> interfaces = new ArrayList<>();
        for (String i : cf.interfaces) {
            String mappedIface = StdlibMapper.mapClass(i);
            if (mappedIface == null) unsupported.add("不支持的接口: " + cf.className + " implements " + i);
            else interfaces.add(mappedIface);
        }
        return new Ast.ClassDecl(shortName, mapped, fields, methods, ctors,
                (cf.access & ACC_INTERFACE) != 0, (cf.access & ACC_FINAL) != 0,
                (cf.access & ACC_ABSTRACT) != 0, superClass, interfaces,
                new ArrayList<String>(), new ArrayList<Ast.Annotation>(), false);
    }

    private static Ast.Expr constantExpr(Object value, ZType type) {
        Token t = tok(TokenType.IDENT, "const");
        if (value instanceof String) return new Ast.Literal(t, value, ZType.STRING);
        if (value instanceof Integer) return new Ast.Literal(t, value, ZType.INT);
        if (value instanceof Long) return new Ast.Literal(t, value, ZType.LONG);
        if (value instanceof Float) return new Ast.Literal(t, value, ZType.FLOAT);
        if (value instanceof Double) return new Ast.Literal(t, value, ZType.DOUBLE);
        return null;
    }

    static Token tok(TokenType type, String text) {
        return new Token(type, text, null, 0, 0);
    }

    private static final Map<TokenType, String> OP_TEXT = new HashMap<>();
    static {
        OP_TEXT.put(TokenType.EQ, "==");
        OP_TEXT.put(TokenType.NE, "!=");
        OP_TEXT.put(TokenType.LT, "<");
        OP_TEXT.put(TokenType.LE, "<=");
        OP_TEXT.put(TokenType.GT, ">");
        OP_TEXT.put(TokenType.GE, ">=");
        OP_TEXT.put(TokenType.PLUS, "+");
        OP_TEXT.put(TokenType.MINUS, "-");
        OP_TEXT.put(TokenType.STAR, "*");
        OP_TEXT.put(TokenType.SLASH, "/");
        OP_TEXT.put(TokenType.PERCENT, "%");
        OP_TEXT.put(TokenType.BIT_AND, "&");
        OP_TEXT.put(TokenType.BIT_OR, "|");
        OP_TEXT.put(TokenType.BIT_XOR, "^");
        OP_TEXT.put(TokenType.SHL, "<<");
        OP_TEXT.put(TokenType.SHR, ">>");
        OP_TEXT.put(TokenType.USHR, ">>>");
    }

    private static Token opTok(TokenType type) {
        return tok(type, OP_TEXT.containsKey(type) ? OP_TEXT.get(type) : type.name());
    }

    /** 单方法结构化反编译器。 */
    private static final class MethodDecompiler {
        private final BytecodeDecoder.ClassFile cf;
        private final BytecodeDecoder.Method method;
        private final List<Ast.Param> params;
        private final boolean isStatic;
        private final List<String> diagnostics;
        private final List<String> unsupported;
        private final List<Ast.ExternDecl> externs;
        private final List<String> externDowngrades;
        private final List<Insn> insns = new ArrayList<>();
        private final Map<Integer, Integer> pcToIndex = new HashMap<>();
        private final Map<Integer, ZType> slotTypes = new LinkedHashMap<>();
        private final Map<Integer, String> slotNames = new LinkedHashMap<>();
        private final Set<Integer> paramSlots = new LinkedHashSet<>();
        private final Set<Integer> loopHeaders = new LinkedHashSet<>();
        private final Map<Integer, LoopInfo> loops = new LinkedHashMap<>();
        private final Map<Integer, TryRange> tries = new LinkedHashMap<>();
        private final Map<Integer, String> catchParamPc = new HashMap<>();
        private int synthCount = 0;

        MethodDecompiler(BytecodeDecoder.ClassFile cf, BytecodeDecoder.Method method,
                         List<Ast.Param> params, boolean isStatic,
                         List<String> diagnostics, List<String> unsupported,
                         List<Ast.ExternDecl> externs, List<String> externDowngrades) {
            this.cf = cf;
            this.method = method;
            this.params = params;
            this.isStatic = isStatic;
            this.diagnostics = diagnostics;
            this.unsupported = unsupported;
            this.externs = externs;
            this.externDowngrades = externDowngrades;
        }

        Ast.Block decompile() {
            decodeInsns();
            inferSlots();
            detectLoops();
            detectTries();
            List<Ast.Stmt> parsed = insns.isEmpty()
                    ? new ArrayList<Ast.Stmt>() : parseRegion(0, insns.size(), null, null);
            List<Ast.Stmt> body = new ArrayList<>();
            for (Map.Entry<Integer, ZType> e : slotTypes.entrySet()) {
                int slot = e.getKey();
                if (paramSlots.contains(slot)) continue;
                if (!isStatic && slot == 0) continue;
                body.add(new Ast.VarDecl(tok(TokenType.IDENT, slotNames.get(slot)),
                        slotNames.get(slot), e.getValue(), defaultValue(e.getValue()), false));
            }
            body.addAll(parsed);
            if (method.code != null && method.code.handlers.size() > tries.size()) {
                diagnostics.add(cf.className + "." + method.name + " 异常表 "
                        + method.code.handlers.size() + " 项，已结构化 " + tries.size() + " 项");
            }
            return new Ast.Block(null, body);
        }

        private void decodeInsns() {
            byte[] code = method.code.bytes;
            int pc = 0;
            while (pc < code.length) {
                int start = pc;
                int op = code[pc++] & 0xFF;
                int a = 0;
                Object c = null;
                int target = -1;
                switch (op) {
                    case 0x10: a = (byte) code[pc++]; break;
                    case 0x11: a = (short) (((code[pc] & 0xFF) << 8) | (code[pc + 1] & 0xFF)); pc += 2; break;
                    case 0x12: a = code[pc++] & 0xFF; c = cf.constant(a); break;
                    case 0x13: a = u2(code, pc); pc += 2; c = cf.constant(a); break;
                    case 0x14: a = u2(code, pc); pc += 2; c = cf.constant(a); break;
                    case 0x15: case 0x16: case 0x17: case 0x18: case 0x19:
                    case 0x36: case 0x37: case 0x38: case 0x39: case 0x3A:
                        a = code[pc++] & 0xFF; break;
                    case 0x84: a = code[pc++] & 0xFF; c = (int) code[pc++]; break;
                    case 0x99: case 0x9A: case 0x9B: case 0x9C: case 0x9D: case 0x9E:
                    case 0x9F: case 0xA0: case 0xA1: case 0xA2: case 0xA3: case 0xA4:
                    case 0xA5: case 0xA6:
                    case 0xC6: case 0xC7:
                        a = (short) (((code[pc] & 0xFF) << 8) | (code[pc + 1] & 0xFF));
                        target = start + a; pc += 2; break;
                    case 0xA7: case 0xA8:
                        a = (short) (((code[pc] & 0xFF) << 8) | (code[pc + 1] & 0xFF));
                        target = start + a; pc += 2; break;
                    case 0xC8: case 0xC9:
                        a = (int) (((code[pc] & 0xFF) << 24) | ((code[pc + 1] & 0xFF) << 16)
                                | ((code[pc + 2] & 0xFF) << 8) | (code[pc + 3] & 0xFF));
                        target = start + a; pc += 4; break;
                    case 0xB2: case 0xB3: case 0xB4: case 0xB5:
                    case 0xB6: case 0xB7: case 0xB8: case 0xBB:
                        a = u2(code, pc); pc += 2; c = cf.memberRef(a);
                        if (c == null) c = cf.className(a); break;
                    case 0xB9: case 0xBA: case 0xBD: case 0xC0: case 0xC1: case 0xC5:
                        a = u2(code, pc); pc += 2;
                        c = (op == 0xB9 || op == 0xBA) ? cf.memberRef(a) : cf.className(a);
                        if (op == 0xB9) pc += 2;
                        break;
                    case 0xBC: a = code[pc++] & 0xFF; break;
                    case 0xAA: {
                        int pad = (4 - ((pc + 1) % 4)) % 4;
                        pc += pad;
                        int def = i4(code, pc); pc += 4;
                        int low = i4(code, pc); pc += 4;
                        int high = i4(code, pc); pc += 4;
                        int n = high - low + 1;
                        target = start + def;
                        if (n > 0 && n < 1024) pc += n * 4;
                        unsupported.add(cf.className + "." + method.name + " tableswitch 暂不支持");
                        break;
                    }
                    case 0xAB: {
                        int pad = (4 - ((pc + 1) % 4)) % 4;
                        pc += pad;
                        int def = i4(code, pc); pc += 4;
                        int n = i4(code, pc); pc += 4;
                        target = start + def;
                        pc += n * 8;
                        unsupported.add(cf.className + "." + method.name + " lookupswitch 暂不支持");
                        break;
                    }
                    case 0xC4: {
                        int sub = code[pc++] & 0xFF;
                        a = u2(code, pc); pc += 2;
                        op = sub;
                        c = sub == 0x84 ? (int) (((code[pc] & 0xFF) << 8) | (code[pc + 1] & 0xFF)) : null;
                        if (sub == 0x84) pc += 2;
                        break;
                    }
                    default: break;
                }
                Insn insn = new Insn(start, op, a, c, target, pc - start);
                pcToIndex.put(start, insns.size());
                insns.add(insn);
            }
        }

        private void inferSlots() {
            int slot = isStatic ? 0 : 1;
            if (!isStatic) {
                slotTypes.put(0, ZType.ref(mappedThis()));
                slotNames.put(0, "this");
            }
            for (Ast.Param p : params) {
                // long / double 占两个槽
                paramSlots.add(slot);
                slotTypes.put(slot, p.type);
                slotNames.put(slot, p.name);
                slot += (p.type == ZType.LONG || p.type == ZType.DOUBLE) ? 2 : 1;
            }
            List<ZType> stack = new ArrayList<>();
            for (Insn insn : insns) {
                int op = insn.op;
                if ((op >= 0x02 && op <= 0x08) || (op == 0x10) || (op == 0x11)
                        || (op == 0x12 && insn.c instanceof String)
                        || (op == 0x13 && insn.c instanceof String)) {
                    pushTyped(stack, op == 0x12 || op == 0x13 ? ZType.STRING : ZType.INT);
                } else if (op == 0x09 || op == 0x0A || op == 0x14 && insn.c instanceof Long) {
                    pushTyped(stack, ZType.LONG);
                } else if (op >= 0x0B && op <= 0x0D) {
                    pushTyped(stack, ZType.FLOAT);
                } else if (op == 0x0E || op == 0x0F || op == 0x14 && insn.c instanceof Double) {
                    pushTyped(stack, ZType.DOUBLE);
                } else if (op == 0x01) {
                    pushTyped(stack, ZType.OBJECT);
                } else if (op >= 0x15 && op <= 0x19 || op >= 0x1A && op <= 0x2D) {
                    int s = slotOfLoad(op, insn.a);
                    pushTyped(stack, slotTypes.containsKey(s) ? slotTypes.get(s) : ZType.OBJECT);
                } else if (op >= 0x36 && op <= 0x3A || op >= 0x3B && op <= 0x4E) {
                    int s = slotOfStore(op, insn.a);
                    ZType vt = popTyped(stack, op);
                    if (!paramSlots.contains(s)) {
                        if (!slotTypes.containsKey(s) || slotTypes.get(s) == ZType.OBJECT) {
                            slotTypes.put(s, vt == null ? ZType.OBJECT : vt);
                        }
                        String lvt = lookupLocalName(s, insn.pc);
                        slotNames.put(s, lvt != null ? lvt : "v" + s);
                    }
                } else if (op == 0x84) {
                    slotTypes.putIfAbsent(insn.a, ZType.INT);
                } else if (op >= 0x2E && op <= 0x35) {
                    popTyped(stack, 0x15); popTyped(stack, 0x15);
                    pushTyped(stack, arrayElemType(op));
                } else if (op >= 0x4F && op <= 0x56) {
                    popTyped(stack, 0x15); popTyped(stack, 0x15); popTyped(stack, 0x15);
                } else if (op == 0x57 || op == 0x58) {
                    popTyped(stack, 0x15);
                } else if (op == 0x59) {
                    ZType t = popTyped(stack, 0x15); pushTyped(stack, t); pushTyped(stack, t);
                } else if (op >= 0x5A && op <= 0x5F) {
                    stack.clear();
                } else if ((op >= 0x60 && op <= 0x83) || op == 0x94 || op == 0x95
                        || op == 0x96 || op == 0x97 || op == 0x98) {
                    popTyped(stack, 0x15); popTyped(stack, 0x15);
                    pushTyped(stack, binaryType(op));
                } else if (op >= 0x85 && op <= 0x93) {
                    popTyped(stack, 0x15);
                    pushTyped(stack, convertType(op));
                } else if (op >= 0x99 && op <= 0xA6 || op == 0xC6 || op == 0xC7) {
                    int n = (op >= 0x9F && op <= 0xA6) ? 2 : 1;
                    for (int i = 0; i < n; i++) popTyped(stack, 0x15);
                } else if (op == 0xAC || op == 0xAE || op == 0xB0 || op == 0xBF || op == 0xC2 || op == 0xC3) {
                    popTyped(stack, 0x15);
                } else if (op == 0xAD || op == 0xAF || op == 0xB1 || op == 0xA7) {
                    // no stack effect (or end of region)
                } else if (op == 0xB2 || op == 0xB4 || op == 0xB6 || op == 0xB7 || op == 0xB8 || op == 0xB9) {
                    String[] ref = insn.c instanceof String[] ? (String[]) insn.c : null;
                    if (ref != null) {
                        if (op != 0xB2 && op != 0xB8) popTyped(stack, 0x15);
                        int n = paramCount(ref[2]);
                        for (int i = 0; i < n; i++) popTyped(stack, 0x15);
                        if (op != 0xB7 || !"<init>".equals(ref[1])) {
                            ZType ret = StdlibMapper.descriptorToReturn(ref[2]);
                            if (ret != ZType.VOID) pushTyped(stack, ret);
                        }
                    }
                } else if (op == 0xB3 || op == 0xB5) {
                    String[] ref = insn.c instanceof String[] ? (String[]) insn.c : null;
                    if (ref != null) {
                        popTyped(stack, 0x15);
                        if (op == 0xB5) popTyped(stack, 0x15);
                    }
                } else if (op == 0xBB) {
                    String cn = insn.c instanceof String ? (String) insn.c : null;
                    pushTyped(stack, cn == null ? ZType.OBJECT : StdlibMapper.descriptorToType("L" + cn.replace('.', '/') + ";"));
                } else if (op == 0xBC || op == 0xBD) {
                    popTyped(stack, 0x15);
                    ZType elem = op == 0xBC ? newarrayElem(insn.a)
                            : (insn.c instanceof String ? StdlibMapper.descriptorToType("L" + insn.c + ";") : ZType.OBJECT);
                    pushTyped(stack, ZType.array(elem));
                } else if (op == 0xBE || op == 0xC1) {
                    popTyped(stack, 0x15);
                    if (op == 0xBE) pushTyped(stack, ZType.INT);
                    else pushTyped(stack, insn.c instanceof String
                            ? StdlibMapper.descriptorToType("L" + insn.c + ";") : ZType.OBJECT);
                } else if (op == 0xC0) {
                    // checkcast keeps top type
                    if (!stack.isEmpty()) stack.set(stack.size() - 1, insn.c instanceof String
                            ? StdlibMapper.descriptorToType("L" + insn.c + ";") : ZType.OBJECT);
                } else if (op == 0x59) {
                    // handled above
                }
            }
        }

        private String mappedThis() {
            String mapped = StdlibMapper.mapClass(cf.className);
            return mapped == null ? cf.className : mapped;
        }

        private void pushTyped(List<ZType> stack, ZType t) {
            stack.add(t == null ? ZType.OBJECT : t);
        }

        private ZType popTyped(List<ZType> stack, int op) {
            if (stack.isEmpty()) return null;
            ZType t = stack.remove(stack.size() - 1);
            if ((op >= 0x37 && op <= 0x3A) || op == 0x3F || op == 0x40 || op == 0x41 || op == 0x42
                    || op == 0x47 || op == 0x48 || op == 0x49 || op == 0x4A
                    || op == 0x4B || op == 0x4C || op == 0x4D || op == 0x4E) {
                return t;
            }
            return t;
        }

        private String lookupLocalName(int slot, int pc) {
            if (method.code == null) return null;
            for (BytecodeDecoder.Local l : method.code.locals) {
                if (l.slot == slot && l.name != null && !l.name.isEmpty()
                        && l.start <= pc && pc < l.start + l.length && isValidIdent(l.name)) {
                    return l.name;
                }
            }
            return null;
        }

        private static boolean isValidIdent(String s) {
            if (s.isEmpty() || !Character.isJavaIdentifierStart(s.charAt(0))) return false;
            for (int i = 1; i < s.length(); i++) {
                if (!Character.isJavaIdentifierPart(s.charAt(i))) return false;
            }
            return true;
        }

        private int slotOfLoad(int op, int operand) {
            if (op >= 0x1A && op <= 0x1D) return op - 0x1A;
            if (op >= 0x1E && op <= 0x21) return op - 0x1E;
            if (op >= 0x22 && op <= 0x25) return op - 0x22;
            if (op >= 0x26 && op <= 0x29) return op - 0x26;
            if (op >= 0x2A && op <= 0x2D) return op - 0x2A;
            return operand;
        }

        private int slotOfStore(int op, int operand) {
            if (op >= 0x3B && op <= 0x3E) return op - 0x3B;
            if (op >= 0x3F && op <= 0x42) return op - 0x3F;
            if (op >= 0x43 && op <= 0x46) return op - 0x43;
            if (op >= 0x47 && op <= 0x4A) return op - 0x47;
            if (op >= 0x4B && op <= 0x4E) return op - 0x4B;
            return operand;
        }

        private void detectLoops() {
            for (Insn insn : insns) {
                if ((insn.op == 0xA7 || insn.op == 0xC8) && insn.target >= 0 && insn.target <= insn.pc) {
                    loopHeaders.add(insn.target);
                }
            }
            for (int header : loopHeaders) {
                int gotoIdx = -1;
                for (int i = 0; i < insns.size(); i++) {
                    Insn insn = insns.get(i);
                    if ((insn.op == 0xA7 || insn.op == 0xC8) && insn.target == header) gotoIdx = i;
                }
                if (gotoIdx < 0) continue;
                int headerIdx = pcIndex(header);
                int loopEndIdx = gotoIdx + 1;
                int exitIdx = loopEndIdx;
                for (int i = headerIdx; i < loopEndIdx; i++) {
                    Insn in = insns.get(i);
                    if (isCondJump(in.op) && in.target >= 0) {
                        int ti = pcIndex(in.target);
                        if (ti >= loopEndIdx || ti < headerIdx) {
                            exitIdx = ti >= 0 ? ti : loopEndIdx;
                            break;
                        }
                    }
                }
                loops.put(header, new LoopInfo(header, headerIdx, loopEndIdx,
                        exitIdx, insns.get(exitIdx).pc));
            }
        }

        /** 从异常表提取单 catch（无 finally）的 try/catch 结构化区间。 */
        private void detectTries() {
            if (method.code == null || method.code.handlers.isEmpty()) return;
            int endIdx = insns.size();
            for (BytecodeDecoder.Handler h : method.code.handlers) {
                if (h.catchType == 0) {
                    diagnostics.add(cf.className + "." + method.name + " finally 块暂未转换");
                    continue;
                }
                int startIdx = pcIndex(h.start);
                int bodyEndIdx = pcIndex(h.end);
                int catchIdx = pcIndex(h.handler);
                if (startIdx < 0 || bodyEndIdx <= startIdx || catchIdx < 0) continue;
                int mergeIdx = -1;
                int catchEndIdx = endIdx;
                for (int i = catchIdx; i < endIdx; i++) {
                    Insn in = insns.get(i);
                    if (in.op == 0xA7 || in.op == 0xC8) {
                        int mi = pcIndex(in.target);
                        if (mi >= bodyEndIdx && mi > i) {
                            mergeIdx = mi;
                            catchEndIdx = i;
                            break;
                        }
                    }
                    if ((in.op >= 0xAC && in.op <= 0xB1) || in.op == 0xBF) {
                        catchEndIdx = i + 1;
                        break;
                    }
                }
                if (mergeIdx < 0) {
                    for (int i = bodyEndIdx - 1; i >= startIdx; i--) {
                        Insn in = insns.get(i);
                        if (in.op == 0xA7 || in.op == 0xC8) {
                            int mi = pcIndex(in.target);
                            if (mi >= bodyEndIdx) { mergeIdx = mi; break; }
                        }
                    }
                    if (mergeIdx < 0) mergeIdx = catchEndIdx;
                }
                String rawType = cf.className(h.catchType);
                String mappedType = StdlibMapper.mapClass(rawType);
                if (mappedType == null) {
                    unsupported.add("不支持的 catch 异常类型: " + rawType);
                    continue;
                }
                String name = "_j8ex" + catchIdx;
                for (int i = catchIdx; i < catchEndIdx; i++) {
                    Insn in = insns.get(i);
                    if (in.op == 0x4B || (in.op >= 0x3A && in.op <= 0x3A)
                            || (in.op >= 0x4C && in.op <= 0x4E)) {
                        catchParamPc.put(in.pc, name);
                        break;
                    }
                }
                tries.put(h.start, new TryRange(h.start, startIdx, bodyEndIdx,
                        catchIdx, catchEndIdx, mergeIdx, ZType.ref(mappedType), name));
            }
        }

        private List<Ast.Stmt> parseRegion(int startIdx, int endIdx, LoopCtx loopCtx, List<Ast.Expr> stack) {
            List<Ast.Stmt> out = new ArrayList<>();
            if (stack == null) stack = new ArrayList<>();
            int idx = startIdx;
            while (idx < endIdx) {
                Insn insn = insns.get(idx);
                int pc = insn.pc;
                LoopInfo loop = loops.get(pc);
                if (loop != null && (loopCtx == null || loopCtx.header != pc)
                        && loop.loopEndIdx <= endIdx && loop.exitIdx <= endIdx) {
                    List<Ast.Stmt> body = parseRegion(loop.headerIdx, loop.loopEndIdx,
                            new LoopCtx(loop.header, loop.exitPc, loopCtx), stack);
                    out.add(new Ast.While(tok(TokenType.WHILE, "while"),
                            new Ast.Literal(tok(TokenType.TRUE, "true"), Boolean.TRUE, ZType.BOOLEAN),
                            new Ast.Block(null, body)));
                    idx = loop.exitIdx;
                    continue;
                }

                TryRange tr = tries.get(pc);
                if (tr != null && tr.mergeIdx <= endIdx) {
                    List<Ast.Stmt> body = parseRegion(tr.startIdx, tr.bodyEndIdx, loopCtx, stack);
                    if (!stack.isEmpty() && tr.bodyEndIdx < endIdx) {
                        Insn after = insns.get(tr.bodyEndIdx);
                        if (after.op >= 0xAC && after.op <= 0xB0) {
                            body.add(new Ast.Return(tok(TokenType.RETURN, "return"), pop(stack)));
                        }
                    }
                    List<Ast.Stmt> catchBody = parseRegion(tr.catchIdx, tr.catchEndIdx, loopCtx, stack);
                    Ast.Catch c = new Ast.Catch(tok(TokenType.CATCH, "catch"), tr.type, tr.name,
                            new Ast.Block(null, catchBody));
                    out.add(new Ast.Try(tok(TokenType.TRY, "try"), new Ast.Block(null, body),
                            Collections.singletonList(c), null));
                    idx = tr.mergeIdx;
                    continue;
                }

                if (insn.op == 0xA7 || insn.op == 0xC8) {
                    if (loopCtx != null && insn.target == loopCtx.header) {
                        out.add(new Ast.Continue(tok(TokenType.CONTINUE, "continue")));
                        return out;
                    }
                    if (loopCtx != null && insn.target == loopCtx.exit) {
                        out.add(new Ast.Break(tok(TokenType.BREAK, "break")));
                        return out;
                    }
                    int ti = pcIndex(insn.target);
                    if (ti > idx && ti < endIdx) return out;
                    unsupported.add(cf.className + "." + method.name + " 非结构化跳转 @" + pc);
                    return out;
                }

                if (isCondJump(insn.op)) {
                    Ast.Expr jumpCond = popJumpCondition(insn, stack);
                    Ast.Expr enterCond = negate(jumpCond);
                    int targetIdx = pcIndex(insn.target);
                    if (targetIdx < 0 || targetIdx > endIdx) {
                        unsupported.add(cf.className + "." + method.name + " 跳转越界 @" + pc);
                        return out;
                    }
                    if (loopCtx != null && insn.target == loopCtx.exit) {
                        out.add(new Ast.If(tok(TokenType.IF, "if"), jumpCond,
                                new Ast.Block(null, Collections.<Ast.Stmt>singletonList(
                                        new Ast.Break(tok(TokenType.BREAK, "break")))), null));
                        idx++;
                        continue;
                    }
                    // 形态 1：then 段以 goto merge 结束，else 段从 targetIdx 开始
                    int gotoIdx = -1, mergeIdx = -1;
                    for (int k = idx + 1; k < targetIdx; k++) {
                        Insn g = insns.get(k);
                        if ((g.op == 0xA7 || g.op == 0xC8) && g.target > insn.target) {
                            int mi = pcIndex(g.target);
                            if (mi >= targetIdx && mi <= endIdx) { gotoIdx = k; mergeIdx = mi; }
                        }
                    }
                    if (gotoIdx > 0) {
                        TernaryShape ts = detectTernary(idx + 1, gotoIdx, targetIdx, mergeIdx, stack);
                        if (ts != null) {
                            stack.add(new Ast.Ternary(tok(TokenType.QUESTION, "?"), enterCond, ts.thenExpr, ts.elseExpr));
                            idx = mergeIdx;
                            continue;
                        }
                        List<Ast.Stmt> thenStmts = parseRegion(idx + 1, gotoIdx, loopCtx, stack);
                        List<Ast.Stmt> elseStmts = parseRegion(targetIdx, mergeIdx, loopCtx, stack);
                        out.add(new Ast.If(tok(TokenType.IF, "if"), enterCond,
                                new Ast.Block(null, thenStmts), new Ast.Block(null, elseStmts)));
                        idx = mergeIdx;
                        continue;
                    }
                    // 形态 2：目标处是 goto merge（跳过 then 块）
                    Insn atTarget = targetIdx < endIdx ? insns.get(targetIdx) : null;
                    int mergeIdx2 = atTarget != null && (atTarget.op == 0xA7 || atTarget.op == 0xC8)
                            ? pcIndex(atTarget.target) : -1;
                    if (mergeIdx2 > targetIdx && mergeIdx2 <= endIdx) {
                        TernaryShape ts = detectTernary(idx + 1, targetIdx, targetIdx + 1, mergeIdx2, stack);
                        if (ts != null) {
                            stack.add(new Ast.Ternary(tok(TokenType.QUESTION, "?"), enterCond, ts.thenExpr, ts.elseExpr));
                            idx = mergeIdx2;
                            continue;
                        }
                        List<Ast.Stmt> thenStmts = parseRegion(idx + 1, targetIdx, loopCtx, stack);
                        List<Ast.Stmt> elseStmts = parseRegion(targetIdx + 1, mergeIdx2, loopCtx, stack);
                        out.add(new Ast.If(tok(TokenType.IF, "if"), enterCond,
                                new Ast.Block(null, thenStmts), new Ast.Block(null, elseStmts)));
                        idx = mergeIdx2;
                        continue;
                    }
                    List<Ast.Stmt> thenStmts = parseRegion(idx + 1, targetIdx, loopCtx, stack);
                    out.add(new Ast.If(tok(TokenType.IF, "if"), enterCond,
                            new Ast.Block(null, thenStmts), null));
                    idx = targetIdx;
                    continue;
                }

                if (insn.op >= 0xAC && insn.op <= 0xB1) {
                    Ast.Expr value = insn.op == 0xB1 ? null : pop(stack);
                    out.add(new Ast.Return(tok(TokenType.RETURN, "return"), value));
                    idx = nextBoundary(idx, endIdx);
                    continue;
                }
                if (insn.op == 0xBF) {
                    out.add(new Ast.Throw(tok(TokenType.THROW, "throw"), pop(stack)));
                    idx = nextBoundary(idx, endIdx);
                    continue;
                }

                Ast.Stmt stmt = fold(insn, stack, loopCtx);
                if (stmt != null) out.add(stmt);
                idx++;
            }
            return out;
        }

        private int nextBoundary(int idx, int endIdx) {
            int next = idx + 1;
            if (next < endIdx && (insns.get(next).op == 0xA7 || insns.get(next).op == 0xC8)) next++;
            return next;
        }

        private int pcIndex(int pc) {
            Integer i = pcToIndex.get(pc);
            return i == null ? -1 : i;
        }

        private TernaryShape detectTernary(int thenStart, int thenEnd, int elseStart, int elseEnd,
                                           List<Ast.Expr> stack) {
            if (thenEnd <= thenStart || elseStart > elseEnd) return null;
            int base = stack.size();
            List<Ast.Expr> probe = new ArrayList<>(stack);
            List<Ast.Stmt> thenStmts = parseRegion(thenStart, thenEnd, null, probe);
            if (probe.size() != base + 1 || !pureExprs(thenStmts)) return null;
            List<Ast.Expr> probe2 = new ArrayList<>(stack);
            List<Ast.Stmt> elseStmts = parseRegion(elseStart, elseEnd, null, probe2);
            if (probe2.size() != base + 1 || !pureExprs(elseStmts)) return null;
            stack.clear();
            stack.addAll(probe);
            return new TernaryShape(probe.get(base), probe2.get(base), elseEnd);
        }

        private boolean pureExprs(List<Ast.Stmt> stmts) {
            for (Ast.Stmt s : stmts) {
                if (!(s instanceof Ast.ExprStmt)) return false;
                Ast.Expr e = ((Ast.ExprStmt) s).expr;
                if (e instanceof Ast.Assign) return false;
            }
            return true;
        }

        private Ast.Expr popJumpCondition(Insn insn, List<Ast.Expr> stack) {
            TokenType op = jumpOp(insn.op);
            if (insn.op >= 0x9F && insn.op <= 0xA6) {
                Ast.Expr b = pop(stack);
                Ast.Expr a = pop(stack);
                return bin(a, op, b);
            }
            Ast.Expr v = pop(stack);
            if (insn.op >= 0x99 && insn.op <= 0x9E) {
                if (v instanceof CmpExpr) {
                    CmpExpr cmp = (CmpExpr) v;
                    return bin(cmp.left, op, cmp.right);
                }
                return bin(v, op, lit(0, ZType.INT));
            }
            return bin(v, op, lit(null, ZType.NULL));
        }

        private Ast.Stmt fold(Insn insn, List<Ast.Expr> stack, LoopCtx loopCtx) {
            int op = insn.op;
            Token t = tok(TokenType.IDENT, "op");
            if (op == 0x00) return null;
            if (op == 0x01) { stack.add(lit(null, ZType.NULL)); return null; }
            if (op >= 0x02 && op <= 0x08) { stack.add(lit(op - 0x03, ZType.INT)); return null; }
            if (op == 0x09 || op == 0x0A) { stack.add(lit((long) (op - 0x09), ZType.LONG)); return null; }
            if (op >= 0x0B && op <= 0x0D) { stack.add(lit((float) (op - 0x0B), ZType.FLOAT)); return null; }
            if (op == 0x0E || op == 0x0F) { stack.add(lit((double) (op - 0x0E), ZType.DOUBLE)); return null; }
            if (op == 0x10 || op == 0x11) { stack.add(lit(insn.a, ZType.INT)); return null; }
            if (op == 0x12 || op == 0x13 || op == 0x14) {
                ZType ct = insn.c instanceof String ? ZType.STRING
                        : insn.c instanceof Integer ? ZType.INT
                        : insn.c instanceof Long ? ZType.LONG
                        : insn.c instanceof Float ? ZType.FLOAT
                        : insn.c instanceof Double ? ZType.DOUBLE : ZType.OBJECT;
                stack.add(lit(insn.c, ct));
                return null;
            }
            if (op >= 0x15 && op <= 0x19 || op >= 0x1A && op <= 0x2D) {
                int s = slotOfLoad(op, insn.a);
                stack.add(slotExpr(s));
                return null;
            }
            if (op >= 0x36 && op <= 0x3A || op >= 0x3B && op <= 0x4E) {
                int s = slotOfStore(op, insn.a);
                String catchName = catchParamPc.get(insn.pc);
                Ast.Expr value = catchName != null
                        ? new Ast.Var(tok(TokenType.IDENT, catchName), catchName) : pop(stack);
                return new Ast.ExprStmt(t, new Ast.Assign(slotExpr(s), tok(TokenType.ASSIGN, "="), value));
            }
            if (op == 0x84) {
                Ast.Expr target = slotExpr(insn.a);
                return new Ast.ExprStmt(t, new Ast.Assign(target, tok(TokenType.PLUS_ASSIGN, "+="),
                        lit((Integer) insn.c, ZType.INT)));
            }
            if (op >= 0x2E && op <= 0x35) {
                Ast.Expr idx = pop(stack);
                Ast.Expr arr = pop(stack);
                stack.add(new Ast.Index(tok(TokenType.LBRACKET, "["), arr, idx));
                return null;
            }
            if (op >= 0x4F && op <= 0x56) {
                Ast.Expr value = pop(stack);
                Ast.Expr idx = pop(stack);
                Ast.Expr arr = pop(stack);
                return new Ast.ExprStmt(t, new Ast.Assign(
                        new Ast.Index(tok(TokenType.LBRACKET, "["), arr, idx),
                        tok(TokenType.ASSIGN, "="), value));
            }
            if (op == 0x57) { pop(stack); return null; }
            if (op == 0x58) { pop(stack); return null; }
            if (op == 0x59) {
                if (!stack.isEmpty()) {
                    Ast.Expr top = stack.get(stack.size() - 1);
                    if (top instanceof Ast.ArrayNew) {
                        int slot = method.code.maxLocals + synthCount++;
                        slotTypes.put(slot, ZType.array(((Ast.ArrayNew) top).elementType));
                        slotNames.put(slot, "_synth" + slot);
                        Ast.Expr ref = slotExpr(slot);
                        stack.set(stack.size() - 1, ref);
                        stack.add(ref);
                        return new Ast.ExprStmt(t, new Ast.Assign(ref, tok(TokenType.ASSIGN, "="), top));
                    }
                    stack.add(top);
                }
                return null;
            }
            if (op >= 0x5A && op <= 0x5F) {
                unsupported.add(cf.className + "." + method.name + " 栈重排指令 " + op + " @" + insn.pc);
                stack.clear();
                return null;
            }
            if (op >= 0x60 && op <= 0x83) {
                Ast.Expr b = pop(stack), a = pop(stack);
                stack.add(bin(a, arithOp(op), b));
                return null;
            }
            if (op >= 0x85 && op <= 0x93) {
                Ast.Expr v = pop(stack);
                String cast = convertName(op);
                if (cast == null) { stack.add(v); return null; }
                stack.add(new Ast.Cast(t, ZType.parse(cast), v));
                return null;
            }
            if (op >= 0x94 && op <= 0x98) {
                Ast.Expr b = pop(stack), a = pop(stack);
                stack.add(new CmpExpr(a, TokenType.MINUS, b));
                return null;
            }
            if (op == 0xB2 || op == 0xB3 || op == 0xB4 || op == 0xB5) {
                String[] ref = (String[]) insn.c;
                if (ref == null) return null;
                String owner = StdlibMapper.mapClass(ref[0]);
                String field = StdlibMapper.mapMethod(ref[0], ref[1], ref[2]);
                if (owner == null) {
                    unsupported.add("不支持的字段所属类: " + ref[0] + "." + ref[1]);
                    stack.add(lit(null, ZType.OBJECT));
                    return null;
                }
                if (op == 0xB2) {
                    stack.add(new Ast.FieldAccess(new Ast.Var(tok(TokenType.IDENT, owner), owner), field, t));
                } else if (op == 0xB3) {
                    Ast.Expr v = pop(stack);
                    return new Ast.ExprStmt(t, new Ast.Assign(
                            new Ast.FieldAccess(new Ast.Var(tok(TokenType.IDENT, owner), owner), field, t),
                            tok(TokenType.ASSIGN, "="), v));
                } else if (op == 0xB4) {
                    stack.add(new Ast.FieldAccess(pop(stack), field, t));
                } else {
                    Ast.Expr v = pop(stack), obj = pop(stack);
                    return new Ast.ExprStmt(t, new Ast.Assign(
                            new Ast.FieldAccess(obj, field, t), tok(TokenType.ASSIGN, "="), v));
                }
                return null;
            }
            if (op >= 0xB6 && op <= 0xB9) {
                if (op == 0xBA) {
                    unsupported.add(cf.className + "." + method.name + " invokedynamic 暂不支持 @" + insn.pc);
                    stack.add(lit(null, ZType.OBJECT));
                    return null;
                }
                String[] ref = (String[]) insn.c;
                if (ref == null) return null;
                List<Ast.Expr> args = new ArrayList<>();
                int argc = paramCount(ref[2]);
                for (int i = 0; i < argc; i++) args.add(0, pop(stack));
                String owner = StdlibMapper.mapClass(ref[0]);
                String name = StdlibMapper.mapMethod(ref[0], ref[1], ref[2]);
                boolean isStatic = op == 0xB8;
                boolean isCtor = "<init>".equals(ref[1]);
                if (owner == null && isStatic && !isCtor) {
                    String nativeName = StdlibMapper.externFor(ref[0], ref[1], ref[2]);
                    if (nativeName != null && z.runtime.NativeRegistry.standard().find(nativeName) != null) {
                        int dot = nativeName.indexOf('.');
                        List<Ast.Param> ep = new ArrayList<>();
                        List<ZType> pt = StdlibMapper.descriptorToParams(ref[2]);
                        for (int i = 0; i < pt.size(); i++) ep.add(new Ast.Param("p" + i, pt.get(i)));
                        ZType ret = StdlibMapper.descriptorToReturn(ref[2]);
                        boolean exists = false;
                        for (Ast.ExternDecl e : externs) if (e.fullName().equals(nativeName)) exists = true;
                        if (!exists) {
                            externs.add(new Ast.ExternDecl(nativeName.substring(0, dot),
                                    nativeName.substring(dot + 1), ret, ep, t));
                        }
                        externDowngrades.add(ref[0] + "." + ref[1] + " -> extern " + nativeName
                                + "（经宿主白名单，不可事务回滚）");
                        stack.add(new Ast.Call(
                                new Ast.Var(tok(TokenType.IDENT, nativeName), nativeName), t, args));
                        return null;
                    }
                }
                if (owner == null) {
                    unsupported.add("不支持的方法所属类: " + ref[0] + "." + ref[1]);
                    if (!isStatic && !isCtor) pop(stack);
                    ZType ret = StdlibMapper.descriptorToReturn(ref[2]);
                    if (ret != ZType.VOID) stack.add(defaultValue(ret));
                    return null;
                }
                if (isCtor && !stack.isEmpty() && stack.get(stack.size() - 1) instanceof Ast.New) {
                    Ast.New nw = (Ast.New) stack.remove(stack.size() - 1);
                    nw.args.addAll(args);
                    // dup 压入的同一引用被 <init> 消费；栈上保留的另一个引用即构造结果
                    return null;
                }
                if (isCtor && ("java.lang.Object".equals(ref[0]) || "std.lang.Object".equals(owner))) {
                    // Java 构造器隐式 super()：Z 对象已由运行时初始化，无需显式调用
                    if (!isStatic) pop(stack);
                    return null;
                }
                Ast.Expr receiver = isStatic ? null : pop(stack);
                if (isStatic && "java.lang.System".equals(ref[0]) && "arraycopy".equals(ref[1])) {
                    unsupported.add("java.lang.System.arraycopy 需 extern 降级");
                }
                Ast.Expr callee = isStatic
                        ? new Ast.FieldAccess(new Ast.Var(tok(TokenType.IDENT, owner), owner), name, t)
                        : new Ast.FieldAccess(receiver, name, t);
                Ast.Call call = new Ast.Call(callee, t, args);
                Ast.Expr folded = foldStringBuilders(owner, name, call, args, receiver);
                if (folded != null) {
                    stack.add(folded);
                    return null;
                }
                ZType ret = StdlibMapper.descriptorToReturn(ref[2]);
                if (ret == ZType.VOID) return new Ast.ExprStmt(t, call);
                stack.add(call);
                return null;
            }
            if (op == 0xBB) {
                String cn = insn.c instanceof String ? StdlibMapper.mapClass((String) insn.c) : null;
                if (cn == null) {
                    unsupported.add("不支持的 new 类: " + insn.c);
                    stack.add(lit(null, ZType.OBJECT));
                } else {
                    stack.add(new Ast.New(t, cn, new ArrayList<Ast.Expr>()));
                }
                return null;
            }
            if (op == 0xBC) {
                stack.add(new Ast.ArrayNew(t, newarrayElem(insn.a), pop(stack)));
                return null;
            }
            if (op == 0xBD) {
                ZType elem = insn.c instanceof String
                        ? StdlibMapper.descriptorToType("L" + insn.c + ";") : ZType.OBJECT;
                stack.add(new Ast.ArrayNew(t, elem, pop(stack)));
                return null;
            }
            if (op == 0xBE) {
                stack.add(new Ast.FieldAccess(pop(stack), "length", t));
                return null;
            }
            if (op == 0xC0) {
                ZType cast = insn.c instanceof String
                        ? StdlibMapper.descriptorToType("L" + insn.c + ";") : ZType.OBJECT;
                stack.add(new Ast.Cast(t, cast, pop(stack)));
                return null;
            }
            if (op == 0xC1) {
                ZType cast = insn.c instanceof String
                        ? StdlibMapper.descriptorToType("L" + insn.c + ";") : ZType.OBJECT;
                stack.add(new Ast.Unary(tok(TokenType.INSTANCEOF, "instanceof"),
                        new Ast.Cast(t, cast, pop(stack))));
                return null;
            }
            if (op == 0xC2 || op == 0xC3) {
                return new Ast.Synchronized(t, pop(stack), new Ast.Block(null, new ArrayList<Ast.Stmt>()));
            }
            unsupported.add(cf.className + "." + method.name + " 不支持指令 opcode=" + op + " @" + insn.pc);
            return null;
        }

        /** 把 Java 8 StringBuilder.append(...).toString() 折叠为 Z 的 + 拼接。 */
        private Ast.Expr foldStringBuilders(String owner, String name, Ast.Call call,
                                            List<Ast.Expr> args, Ast.Expr receiver) {
            if (!"std.lang.StringBuilder".equals(owner)) return null;
            if ("append".equals(name) && args.size() == 1) {
                return new AppendChain(receiver, args.get(0));
            }
            if ("toString".equals(name) && args.isEmpty() && receiver instanceof AppendChain) {
                List<Ast.Expr> parts = new ArrayList<>();
                AppendChain cur = (AppendChain) receiver;
                while (cur != null) {
                    parts.add(0, cur.part);
                    cur = cur.base instanceof AppendChain ? (AppendChain) cur.base : null;
                }
                Ast.Expr acc = lit("", ZType.STRING);
                for (Ast.Expr part : parts) acc = bin(acc, TokenType.PLUS, part);
                return acc;
            }
            return null;
        }

        private Ast.Expr slotExpr(int slot) {
            if (!isStatic && slot == 0) return new Ast.This(tok(TokenType.THIS, "this"));
            String name = slotNames.containsKey(slot) ? slotNames.get(slot) : "v" + slot;
            return new Ast.Var(tok(TokenType.IDENT, name), name);
        }

        private boolean isCondJump(int op) {
            return (op >= 0x99 && op <= 0xA6) || op == 0xC6 || op == 0xC7;
        }

        private Ast.Expr pop(List<Ast.Expr> stack) {
            return stack.isEmpty() ? lit(null, ZType.OBJECT) : stack.remove(stack.size() - 1);
        }

        private Ast.Expr negate(Ast.Expr e) {
            if (e instanceof Ast.Binary) {
                Ast.Binary b = (Ast.Binary) e;
                TokenType flipped = flip(b.op.type);
                if (flipped != null) return bin(b.left, flipped, b.right);
            }
            if (e instanceof Ast.Unary && ((Ast.Unary) e).op.type == TokenType.BANG) {
                return ((Ast.Unary) e).operand;
            }
            return new Ast.Unary(tok(TokenType.BANG, "!"), e);
        }

        private static TokenType flip(TokenType op) {
            switch (op) {
                case EQ: return TokenType.NE;
                case NE: return TokenType.EQ;
                case LT: return TokenType.GE;
                case GE: return TokenType.LT;
                case GT: return TokenType.LE;
                case LE: return TokenType.GT;
                default: return null;
            }
        }

        private TokenType jumpOp(int op) {
            switch (op) {
                case 0x99: case 0x9F: return TokenType.EQ;
                case 0x9A: case 0xA0: return TokenType.NE;
                case 0x9B: case 0xA1: return TokenType.LT;
                case 0x9C: case 0xA2: return TokenType.GE;
                case 0x9D: case 0xA3: return TokenType.GT;
                case 0x9E: case 0xA4: return TokenType.LE;
                case 0xA5: case 0xC6: return TokenType.EQ;
                case 0xA6: case 0xC7: return TokenType.NE;
                default: return TokenType.EQ;
            }
        }

        private TokenType arithOp(int op) {
            switch (op) {
                case 0x60: case 0x61: case 0x62: case 0x63: return TokenType.PLUS;
                case 0x64: case 0x65: case 0x66: case 0x67: return TokenType.MINUS;
                case 0x68: case 0x69: case 0x6A: case 0x6B: return TokenType.STAR;
                case 0x6C: case 0x6D: case 0x6E: case 0x6F: return TokenType.SLASH;
                case 0x70: case 0x71: case 0x72: case 0x73: return TokenType.PERCENT;
                case 0x74: case 0x75: case 0x76: case 0x77: return TokenType.MINUS;
                case 0x78: case 0x79: return TokenType.SHL;
                case 0x7A: case 0x7B: return TokenType.SHR;
                case 0x7C: case 0x7D: return TokenType.USHR;
                case 0x7E: case 0x7F: return TokenType.BIT_AND;
                case 0x80: case 0x81: return TokenType.BIT_OR;
                case 0x82: case 0x83: return TokenType.BIT_XOR;
                default: return TokenType.PLUS;
            }
        }

        private String convertName(int op) {
            switch (op) {
                case 0x85: case 0x89: case 0x8C: case 0x8F: return "long";
                case 0x86: case 0x88: case 0x8D: case 0x90: return "float";
                case 0x87: case 0x8A: case 0x8B: case 0x8E: return "double";
                case 0x91: return "byte";
                case 0x92: return "char";
                case 0x93: return "short";
                default: return null;
            }
        }

        private ZType binaryType(int op) {
            if (op >= 0x61 && op <= 0x63 || op >= 0x65 && op <= 0x67
                    || op >= 0x69 && op <= 0x6B || op >= 0x6D && op <= 0x6F
                    || op >= 0x71 && op <= 0x73 || op == 0x75 || op == 0x76 || op == 0x77
                    || op == 0x79 || op == 0x7B || op == 0x7D || op == 0x7F
                    || op == 0x81 || op == 0x83 || op >= 0x94 && op <= 0x98) return ZType.LONG;
            return ZType.INT;
        }

        private ZType convertType(int op) {
            String name = convertName(op);
            return name == null ? ZType.INT : ZType.parse(name);
        }

        private ZType arrayElemType(int op) {
            switch (op) {
                case 0x2F: return ZType.LONG;
                case 0x30: return ZType.FLOAT;
                case 0x31: return ZType.DOUBLE;
                case 0x33: return ZType.CHAR;
                case 0x34: return ZType.SHORT;
                case 0x35: return ZType.OBJECT;
                default: return ZType.INT;
            }
        }

        private ZType newarrayElem(int atype) {
            switch (atype) {
                case 4: return ZType.BOOLEAN;
                case 5: return ZType.CHAR;
                case 6: return ZType.FLOAT;
                case 7: return ZType.DOUBLE;
                case 8: return ZType.BYTE;
                case 9: return ZType.SHORT;
                case 10: return ZType.INT;
                case 11: return ZType.LONG;
                default: return ZType.OBJECT;
            }
        }

        private Ast.Expr lit(Object value, ZType type) {
            return new Ast.Literal(tok(TokenType.IDENT, "lit"), value, type);
        }

        private Ast.Expr bin(Ast.Expr a, TokenType op, Ast.Expr b) {
            return new Ast.Binary(a, opTok(op), b);
        }

        private Ast.Expr defaultValue(ZType type) {
            switch (type.kind) {
                case BOOLEAN: return lit(Boolean.FALSE, ZType.BOOLEAN);
                case LONG: return lit(0L, ZType.LONG);
                case FLOAT: return lit(0f, ZType.FLOAT);
                case DOUBLE: return lit(0d, ZType.DOUBLE);
                case CHAR: return lit((char) 0, ZType.CHAR);
                case BYTE: return lit((byte) 0, ZType.BYTE);
                case SHORT: return lit((short) 0, ZType.SHORT);
                case ARRAY: case REF: return lit(null, type);
                default: return lit(0, ZType.INT);
            }
        }

        private static int u2(byte[] b, int p) {
            return ((b[p] & 0xFF) << 8) | (b[p + 1] & 0xFF);
        }

        private static int i4(byte[] b, int p) {
            return ((b[p] & 0xFF) << 24) | ((b[p + 1] & 0xFF) << 16)
                    | ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
        }

        private static int paramCount(String desc) {
            int lp = desc.indexOf('('), rp = desc.indexOf(')');
            if (lp < 0 || rp <= lp) return 0;
            int count = 0, pos = lp + 1;
            while (pos < rp) {
                while (pos < rp && desc.charAt(pos) == '[') pos++;
                if (pos >= rp) break;
                if (desc.charAt(pos) == 'L') {
                    int semi = desc.indexOf(';', pos);
                    pos = semi < 0 ? rp : semi + 1;
                } else {
                    pos++;
                }
                count++;
            }
            return count;
        }
    }

    private static final class Insn {
        final int pc;
        int op;
        final int a;
        final Object c;
        final int target;
        final int len;

        Insn(int pc, int op, int a, Object c, int target, int len) {
            this.pc = pc;
            this.op = op;
            this.a = a;
            this.c = c;
            this.target = target;
            this.len = len;
        }
    }

    private static final class LoopInfo {
        final int header;
        final int headerIdx;
        final int loopEndIdx;
        final int exitIdx;
        final int exitPc;

        LoopInfo(int header, int headerIdx, int loopEndIdx, int exitIdx, int exitPc) {
            this.header = header;
            this.headerIdx = headerIdx;
            this.loopEndIdx = loopEndIdx;
            this.exitIdx = exitIdx;
            this.exitPc = exitPc;
        }
    }

    private static final class TryRange {
        final int startPc;
        final int startIdx;
        final int bodyEndIdx;
        final int catchIdx;
        final int catchEndIdx;
        final int mergeIdx;
        final ZType type;
        final String name;

        TryRange(int startPc, int startIdx, int bodyEndIdx, int catchIdx, int catchEndIdx,
                 int mergeIdx, ZType type, String name) {
            this.startPc = startPc;
            this.startIdx = startIdx;
            this.bodyEndIdx = bodyEndIdx;
            this.catchIdx = catchIdx;
            this.catchEndIdx = catchEndIdx;
            this.mergeIdx = mergeIdx;
            this.type = type;
            this.name = name;
        }
    }

    private static final class LoopCtx {
        final int header;
        final int exit;
        final LoopCtx parent;

        LoopCtx(int header, int exit, LoopCtx parent) {
            this.header = header;
            this.exit = exit;
            this.parent = parent;
        }
    }

    private static final class TernaryShape {
        final Ast.Expr thenExpr;
        final Ast.Expr elseExpr;
        final int mergeIdx;

        TernaryShape(Ast.Expr thenExpr, Ast.Expr elseExpr, int mergeIdx) {
            this.thenExpr = thenExpr;
            this.elseExpr = elseExpr;
            this.mergeIdx = mergeIdx;
        }
    }

    private static final class CmpExpr extends Ast.Expr {
        final Ast.Expr left;
        final TokenType op;
        final Ast.Expr right;

        CmpExpr(Ast.Expr left, TokenType op, Ast.Expr right) {
            super(tok(TokenType.IDENT, "cmp"));
            this.left = left;
            this.op = op;
            this.right = right;
        }
    }

    private static final class AppendChain extends Ast.Expr {
        final Ast.Expr base;
        final Ast.Expr part;

        AppendChain(Ast.Expr base, Ast.Expr part) {
            super(tok(TokenType.IDENT, "append"));
            this.base = base;
            this.part = part;
        }
    }
}
