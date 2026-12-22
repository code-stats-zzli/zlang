package z.compiler;

import z.lang.Sema;
import z.lang.TokenType;
import z.lang.ZType;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class Compiler {
    private final Ast.Program program;
    private final Bytecode.ProgramCode out = new Bytecode.ProgramCode();
    private final Set<String> functionNames = new HashSet<>();
    private final NativeRegistry natives;

    private Compiler(Ast.Program program, NativeRegistry natives) {
        this.program = program;
        this.natives = natives;
        for (Ast.MethodDecl f : program.functions) functionNames.add(f.name);
    }

    public static Bytecode.ProgramCode compile(Ast.Program program) {
        return compile(program, NativeRegistry.standard());
    }

    public static Bytecode.ProgramCode compile(Ast.Program program, NativeRegistry natives) {
        Compiler compiler = new Compiler(program, natives);
        compiler.compileAll();
        return compiler.out;
    }

    private void compileAll() {
        for (Ast.ClassDecl c : program.classes) compileClass(c);
        for (Ast.MethodDecl f : program.functions) out.functions.put(f.name, compileFunction(f));
    }

    private void compileClass(Ast.ClassDecl cls) {
        Bytecode.ClassCode cc = new Bytecode.ClassCode(cls.qualifiedName());
        cc.isInterface = cls.isInterface;
        cc.interfaces.addAll(cls.interfaces);
        cc.typeParams.addAll(cls.typeParams);
        for (Ast.FieldDecl f : cls.fields) cc.fields.add(new Bytecode.FieldCode(f.name, f.type.erase()));
        for (Ast.MethodDecl m : cls.methods) {
            if (m.isExtern || m.body == null) continue;
            List<ZType> paramTypes = new ArrayList<>();
            for (Ast.Param p : m.params) paramTypes.add(p.type.erase());
            cc.methods.put(Bytecode.methodKey(m.name, paramTypes), compileMethod(m, cls.qualifiedName()));
        }
        if (cls.constructor != null) {
            cc.constructor = compileConstructor(cls);
        } else if (hasInitializer(cls)) {
            cc.constructor = compileConstructor(cls);
        }
        out.classes.put(cls.qualifiedName(), cc);
    }

    private boolean hasInitializer(Ast.ClassDecl cls) {
        for (Ast.FieldDecl f : cls.fields) if (f.initializer != null) return true;
        return false;
    }

    private Bytecode.MethodCode compileConstructor(Ast.ClassDecl cls) {
        Bytecode.MethodCode mc = new Bytecode.MethodCode("<init>");
        mc.owner = cls.qualifiedName();
        mc.returnType = ZType.VOID;
        Emitter e = new Emitter();
        e.locals.add("$this");
        for (Ast.FieldDecl f : cls.fields) {
            if (f.initializer == null) continue;
            e.emit(Bytecode.Instr.of(Bytecode.Op.LOAD, "$this"));
            e.expr(f.initializer);
            e.emit(Bytecode.Instr.of(Bytecode.Op.STORE_FIELD, f.name), Bytecode.Instr.of(Bytecode.Op.POP));
        }
        if (cls.constructor != null) {
            for (Ast.Param p : cls.constructor.params) {
                mc.params.add(p.name);
                mc.paramTypes.add(p.type);
                e.locals.add(p.name);
            }
            e.exec(cls.constructor.body);
        }
        e.emit(Bytecode.Instr.of(Bytecode.Op.RETURN));
        mc.code.addAll(e.finish());
        mc.handlers.addAll(e.handlers());
        return mc;
    }

    private Bytecode.MethodCode compileMethod(Ast.MethodDecl m, String owner) {
        Bytecode.MethodCode mc = new Bytecode.MethodCode(m.name);
        mc.owner = owner;
        mc.returnType = m.returnType;
        mc.isStatic = m.isStatic;
        Emitter e = new Emitter();
        e.locals.add("$this");
        for (Ast.Param p : m.params) {
            mc.params.add(p.name);
            mc.paramTypes.add(p.type.erase());
            e.locals.add(p.name);
        }
        mc.returnType = m.returnType.erase();
        e.exec(m.body);
        if (m.returnType.isVoid()) e.emit(Bytecode.Instr.of(Bytecode.Op.RETURN));
        else e.emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, m.returnType.zeroValue()), Bytecode.Instr.of(Bytecode.Op.RETURN));
        mc.code.addAll(e.finish());
        mc.handlers.addAll(e.handlers());
        return mc;
    }

    private Bytecode.MethodCode compileFunction(Ast.MethodDecl f) {
        Bytecode.MethodCode mc = new Bytecode.MethodCode(f.name);
        mc.owner = "<global>";
        mc.returnType = f.returnType;
        mc.isStatic = true;
        Emitter e = new Emitter();
        for (Ast.Param p : f.params) {
            mc.params.add(p.name);
            mc.paramTypes.add(p.type);
            e.locals.add(p.name);
        }
        e.exec(f.body);
        if (f.returnType.isVoid()) e.emit(Bytecode.Instr.of(Bytecode.Op.RETURN));
        else e.emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, f.returnType.zeroValue()), Bytecode.Instr.of(Bytecode.Op.RETURN));
        mc.code.addAll(e.finish());
        mc.handlers.addAll(e.handlers());
        return mc;
    }

    private final class Emitter {
        private final List<Bytecode.Instr> code = new ArrayList<>();
        private final Set<String> locals = new HashSet<>();
        private final Deque<Bytecode.Label[]> loops = new ArrayDeque<>();
        private final List<PendingHandler> pendingHandlers = new ArrayList<>();

        List<Bytecode.Instr> finish() {
            for (Bytecode.Instr ins : code) {
                if ((ins.op == Bytecode.Op.JMP || ins.op == Bytecode.Op.JMP_IF_FALSE || ins.op == Bytecode.Op.JMP_IF_TRUE)
                        && ins.a instanceof Bytecode.Label) {
                    ins.a = ((Bytecode.Label) ins.a).target;
                }
            }
            return code;
        }

        List<Bytecode.ExceptionEntry> handlers() {
            List<Bytecode.ExceptionEntry> out = new ArrayList<>();
            for (PendingHandler p : pendingHandlers) {
                Bytecode.ExceptionEntry entry = new Bytecode.ExceptionEntry();
                entry.from = p.from.target;
                entry.to = p.to.target;
                entry.target = p.target.target;
                entry.catchType = p.catchType;
                out.add(entry);
            }
            return out;
        }

        void emit(Bytecode.Instr... ins) {
            for (Bytecode.Instr i : ins) code.add(i);
        }

        Bytecode.Label label() { return new Bytecode.Label(); }

        void mark(Bytecode.Label label) { label.target = code.size(); }

        void expr(Ast.Expr expr) {
            if (expr instanceof Ast.Literal) {
                Ast.Literal lit = (Ast.Literal) expr;
                if (lit.type.isString()) {
                    emit(Bytecode.Instr.of(Bytecode.Op.LDC_STRING, lit.value));
                } else {
                    emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, lit.value));
                }
                return;
            }
            if (expr instanceof Ast.Var) {
                emit(Bytecode.Instr.of(Bytecode.Op.LOAD, ((Ast.Var) expr).name));
                return;
            }
            if (expr instanceof Ast.This) {
                emit(Bytecode.Instr.of(Bytecode.Op.LOAD, "$this"));
                return;
            }
            if (expr instanceof Ast.Binary) {
                Ast.Binary b = (Ast.Binary) expr;
                if (b.op.type == TokenType.AND_AND) {
                    Bytecode.Label end = label();
                    expr(b.left);
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP), Bytecode.Instr.of(Bytecode.Op.JMP_IF_FALSE, end));
                    emit(Bytecode.Instr.of(Bytecode.Op.POP));
                    expr(b.right);
                    mark(end);
                    return;
                }
                if (b.op.type == TokenType.OR_OR) {
                    Bytecode.Label end = label();
                    expr(b.left);
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP), Bytecode.Instr.of(Bytecode.Op.JMP_IF_TRUE, end));
                    emit(Bytecode.Instr.of(Bytecode.Op.POP));
                    expr(b.right);
                    mark(end);
                    return;
                }
                expr(b.left);
                expr(b.right);
                emit(Bytecode.Instr.of(binaryOp(b.op.type)));
                return;
            }
            if (expr instanceof Ast.Unary) {
                Ast.Unary u = (Ast.Unary) expr;
                if (u.op.type == TokenType.INCREMENT || u.op.type == TokenType.DECREMENT) {
                    Bytecode.Op op = u.op.type == TokenType.INCREMENT ? Bytecode.Op.ADD : Bytecode.Op.SUB;
                    emitIncrement(u.operand, op, true);
                    return;
                }
                expr(u.operand);
                emit(Bytecode.Instr.of(unaryOp(u.op.type)));
                return;
            }
            if (expr instanceof Ast.Postfix) {
                Ast.Postfix p = (Ast.Postfix) expr;
                Bytecode.Op op = p.op.type == TokenType.INCREMENT ? Bytecode.Op.ADD : Bytecode.Op.SUB;
                emitIncrement(p.target, op, false);
                return;
            }
            if (expr instanceof Ast.Assign) {
                Ast.Assign a = (Ast.Assign) expr;
                if (a.target instanceof Ast.Index) {
                    Ast.Index idx = (Ast.Index) a.target;
                    expr(idx.target);
                    expr(idx.index);
                    if (a.op.type != TokenType.ASSIGN) {
                        emit(Bytecode.Instr.of(Bytecode.Op.DUP2),
                                Bytecode.Instr.of(Bytecode.Op.ARRAY_LOAD));
                        expr(a.value);
                        emit(Bytecode.Instr.of(compoundOp(a.op.type)));
                    } else {
                        expr(a.value);
                    }
                    emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_STORE));
                    return;
                }
                if (a.op.type != TokenType.ASSIGN) {
                    emitLoadTarget(a.target);
                    expr(a.value);
                    emit(Bytecode.Instr.of(compoundOp(a.op.type)));
                } else {
                    if (a.target instanceof Ast.FieldAccess) {
                        expr(((Ast.FieldAccess) a.target).object);
                    }
                    expr(a.value);
                }
                emitStoreTarget(a.target);
                return;
            }
            if (expr instanceof Ast.FieldAccess) {
                Ast.FieldAccess f = (Ast.FieldAccess) expr;
                expr(f.object);
                if ("length".equals(f.name)) {
                    emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_LENGTH));
                } else {
                    emit(Bytecode.Instr.of(Bytecode.Op.LOAD_FIELD, f.name));
                }
                return;
            }
            if (expr instanceof Ast.Index) {
                Ast.Index idx = (Ast.Index) expr;
                expr(idx.target);
                expr(idx.index);
                emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_LOAD));
                return;
            }
            if (expr instanceof Ast.ArrayNew) {
                Ast.ArrayNew n = (Ast.ArrayNew) expr;
                expr(n.size);
                emit(Bytecode.Instr.of(Bytecode.Op.NEW_ARRAY, n.elementType.erase()));
                return;
            }
            if (expr instanceof Ast.ArrayInit) {
                Ast.ArrayInit init = (Ast.ArrayInit) expr;
                ZType elem = init.elementType.erase();
                emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, init.elements.size()));
                emit(Bytecode.Instr.of(Bytecode.Op.NEW_ARRAY, elem));
                for (int i = 0; i < init.elements.size(); i++) {
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP),
                            Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, i));
                    expr(init.elements.get(i));
                    emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_STORE),
                            Bytecode.Instr.of(Bytecode.Op.POP));
                }
                return;
            }
            if (expr instanceof Ast.Ternary) {
                Ast.Ternary t = (Ast.Ternary) expr;
                Bytecode.Label elseLabel = label();
                Bytecode.Label end = label();
                expr(t.condition);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP_IF_FALSE, elseLabel));
                expr(t.thenExpr);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, end));
                mark(elseLabel);
                expr(t.elseExpr);
                mark(end);
                return;
            }
            if (expr instanceof Ast.Cast) {
                Ast.Cast c = (Ast.Cast) expr;
                expr(c.value);
                emit(Bytecode.Instr.of(Bytecode.Op.CONVERT, c.type));
                return;
            }
            if (expr instanceof Ast.New) {
                Ast.New n = (Ast.New) expr;
                for (Ast.Expr a : n.args) expr(a);
                emit(Bytecode.Instr.of(Bytecode.Op.NEW, n.className, n.args.size()));
                return;
            }
            if (expr instanceof Ast.Call) {
                Ast.Call call = (Ast.Call) expr;
                if (call.callee instanceof Ast.Var) {
                    String name = ((Ast.Var) call.callee).name;
                    // count(ClassName)：类名标识符作为操作数，不当作变量求值。
                    if (name.equals("count") && call.args.size() == 1) {
                        String className = Sema.qualifiedNameOf(call.args.get(0));
                        if (className != null) {
                            emit(Bytecode.Instr.of(Bytecode.Op.INSTANCES, className));
                            return;
                        }
                    }
                    for (Ast.Expr a : call.args) expr(a);
                    if (name.equals("print")) {
                        emit(Bytecode.Instr.of(Bytecode.Op.PRINT));
                    } else {
                        emit(Bytecode.Instr.of(Bytecode.Op.CALL, name, call.args.size()));
                    }
                    return;
                }
                String nativeName = Sema.qualifiedNameOf(call.callee);
                if (nativeName != null && natives != null && natives.contains(nativeName)) {
                    for (Ast.Expr a : call.args) expr(a);
                    emit(Bytecode.Instr.of(Bytecode.Op.EXTERN, nativeName, call.args.size()));
                    return;
                }
                if (call.callee instanceof Ast.FieldAccess) {
                    Ast.FieldAccess f = (Ast.FieldAccess) call.callee;
                    expr(f.object);
                    for (Ast.Expr a : call.args) expr(a);
                    emit(Bytecode.Instr.of(Bytecode.Op.CALL_VIRTUAL, f.name, call.args.size()));
                    return;
                }
                throw new IllegalStateException("不支持的调用表达式");
            }
            throw new IllegalStateException("不支持的表达式: " + expr);
        }

        private void emitIncrement(Ast.Expr target, Bytecode.Op op, boolean prefix) {
            if (target instanceof Ast.Var) {
                String name = ((Ast.Var) target).name;
                emit(Bytecode.Instr.of(Bytecode.Op.LOAD, name));
                emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, 1), Bytecode.Instr.of(op));
                if (prefix) {
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP));
                } else {
                    emit(Bytecode.Instr.of(Bytecode.Op.DUP), Bytecode.Instr.of(Bytecode.Op.SWAP));
                }
                emit(Bytecode.Instr.of(Bytecode.Op.STORE, name));
                return;
            }
            if (target instanceof Ast.FieldAccess) {
                Ast.FieldAccess f = (Ast.FieldAccess) target;
                expr(f.object);
                emit(Bytecode.Instr.of(Bytecode.Op.DUP));
                emit(Bytecode.Instr.of(Bytecode.Op.LOAD_FIELD, f.name));
                emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, 1), Bytecode.Instr.of(op));
                emit(Bytecode.Instr.of(Bytecode.Op.STORE_FIELD, f.name));
                if (!prefix) throw new IllegalStateException("字段后置自增暂不支持作为表达式值");
                return;
            }
            if (target instanceof Ast.Index) {
                Ast.Index idx = (Ast.Index) target;
                expr(idx.target);
                expr(idx.index);
                emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_INC,
                        op == Bytecode.Op.ADD ? 1 : -1, prefix));
                return;
            }
            throw new IllegalStateException("非法自增目标");
        }

        private void emitLoadTarget(Ast.Expr target) {
            if (target instanceof Ast.Var) {
                emit(Bytecode.Instr.of(Bytecode.Op.LOAD, ((Ast.Var) target).name));
                return;
            }
            if (target instanceof Ast.FieldAccess) {
                Ast.FieldAccess f = (Ast.FieldAccess) target;
                expr(f.object);
                emit(Bytecode.Instr.of(Bytecode.Op.DUP));
                emit(Bytecode.Instr.of(Bytecode.Op.LOAD_FIELD, f.name));
                return;
            }
            if (target instanceof Ast.Index) {
                Ast.Index idx = (Ast.Index) target;
                expr(idx.target);
                expr(idx.index);
                emit(Bytecode.Instr.of(Bytecode.Op.DUP2),
                        Bytecode.Instr.of(Bytecode.Op.ARRAY_LOAD));
                return;
            }
            throw new IllegalStateException("非法赋值目标");
        }

        private void emitStoreTarget(Ast.Expr target) {
            if (target instanceof Ast.Var) {
                emit(Bytecode.Instr.of(Bytecode.Op.DUP), Bytecode.Instr.of(Bytecode.Op.STORE, ((Ast.Var) target).name));
                return;
            }
            if (target instanceof Ast.FieldAccess) {
                emit(Bytecode.Instr.of(Bytecode.Op.STORE_FIELD, ((Ast.FieldAccess) target).name));
                return;
            }
            if (target instanceof Ast.Index) {
                emit(Bytecode.Instr.of(Bytecode.Op.ARRAY_STORE));
                return;
            }
            throw new IllegalStateException("非法赋值目标");
        }

        void exec(Ast.Stmt stmt) {
            if (stmt instanceof Ast.Block) {
                locals.add("$block:" + System.identityHashCode(stmt));
                for (Ast.Stmt s : ((Ast.Block) stmt).statements) exec(s);
                return;
            }
            if (stmt instanceof Ast.VarDecl) {
                Ast.VarDecl v = (Ast.VarDecl) stmt;
                if (v.initializer == null) emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, v.type.zeroValue()));
                else expr(v.initializer);
                emit(Bytecode.Instr.of(Bytecode.Op.STORE, v.name));
                locals.add(v.name);
                return;
            }
            if (stmt instanceof Ast.ExprStmt) {
                expr(((Ast.ExprStmt) stmt).expr);
                emit(Bytecode.Instr.of(Bytecode.Op.POP));
                return;
            }
            if (stmt instanceof Ast.If) {
                Ast.If s = (Ast.If) stmt;
                Bytecode.Label elseLabel = label();
                Bytecode.Label end = label();
                expr(s.condition);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP_IF_FALSE, elseLabel));
                exec(s.thenBranch);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, end));
                mark(elseLabel);
                if (s.elseBranch != null) exec(s.elseBranch);
                mark(end);
                return;
            }
            if (stmt instanceof Ast.While) {
                Ast.While s = (Ast.While) stmt;
                Bytecode.Label start = label();
                Bytecode.Label end = label();
                mark(start);
                expr(s.condition);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP_IF_FALSE, end));
                loops.push(new Bytecode.Label[]{start, end, start});
                exec(s.body);
                loops.pop();
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, start));
                mark(end);
                return;
            }
            if (stmt instanceof Ast.For) {
                Ast.For s = (Ast.For) stmt;
                if (s.init != null) exec(s.init);
                Bytecode.Label start = label();
                Bytecode.Label end = label();
                mark(start);
                if (s.condition != null) {
                    expr(s.condition);
                    emit(Bytecode.Instr.of(Bytecode.Op.JMP_IF_FALSE, end));
                }
                loops.push(new Bytecode.Label[]{start, end, start});
                exec(s.body);
                loops.pop();
                if (s.update != null) {
                    expr(s.update);
                    emit(Bytecode.Instr.of(Bytecode.Op.POP));
                }
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, start));
                mark(end);
                return;
            }
            if (stmt instanceof Ast.DoWhile) {
                Ast.DoWhile s = (Ast.DoWhile) stmt;
                Bytecode.Label start = label();
                Bytecode.Label end = label();
                Bytecode.Label cond = label();
                mark(start);
                loops.push(new Bytecode.Label[]{start, end, start});
                exec(s.body);
                loops.pop();
                mark(cond);
                expr(s.condition);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP_IF_TRUE, start), Bytecode.Instr.of(Bytecode.Op.POP));
                mark(end);
                return;
            }
            if (stmt instanceof Ast.Try) {
                Ast.Try s = (Ast.Try) stmt;
                Bytecode.Label tryStart = label();
                Bytecode.Label tryEnd = label();
                Bytecode.Label afterTry = label();
                Bytecode.Label unhandled = label();
                mark(tryStart);
                exec(s.body);
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, afterTry));
                mark(tryEnd);
                for (Ast.Catch c : s.catches) {
                    Bytecode.Label handler = label();
                    pendingHandlers.add(new PendingHandler(tryStart, tryEnd, handler, c.type.className));
                    mark(handler);
                    locals.add(c.name);
                    emit(Bytecode.Instr.of(Bytecode.Op.STORE, c.name));
                    exec(c.body);
                    emit(Bytecode.Instr.of(Bytecode.Op.JMP, afterTry));
                }
                pendingHandlers.add(new PendingHandler(tryStart, tryEnd, unhandled, null));
                mark(unhandled);
                if (s.finallyBlock != null) exec(s.finallyBlock);
                emit(Bytecode.Instr.of(Bytecode.Op.RETHROW));
                mark(afterTry);
                if (s.finallyBlock != null) exec(s.finallyBlock);
                return;
            }
            if (stmt instanceof Ast.Throw) {
                expr(((Ast.Throw) stmt).value);
                emit(Bytecode.Instr.of(Bytecode.Op.THROW));
                return;
            }
            if (stmt instanceof Ast.Break) {
                if (loops.isEmpty()) throw new IllegalStateException("break 不在循环中");
                Bytecode.Label[] loop = loops.peek();
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, loop[1]));
                return;
            }
            if (stmt instanceof Ast.Continue) {
                if (loops.isEmpty()) throw new IllegalStateException("continue 不在循环中");
                Bytecode.Label[] loop = loops.peek();
                emit(Bytecode.Instr.of(Bytecode.Op.JMP, loop[2] == null ? loop[0] : loop[2]));
                return;
            }
            if (stmt instanceof Ast.Return) {
                Ast.Return r = (Ast.Return) stmt;
                if (r.value == null) emit(Bytecode.Instr.of(Bytecode.Op.PUSH_CONST, null));
                else expr(r.value);
                emit(Bytecode.Instr.of(Bytecode.Op.RETURN));
                return;
            }
            throw new IllegalStateException("不支持的语句: " + stmt);
        }
    }

    private static final class PendingHandler {
        final Bytecode.Label from;
        final Bytecode.Label to;
        final Bytecode.Label target;
        final String catchType;

        PendingHandler(Bytecode.Label from, Bytecode.Label to, Bytecode.Label target, String catchType) {
            this.from = from;
            this.to = to;
            this.target = target;
            this.catchType = catchType;
        }
    }

    private static Bytecode.Op binaryOp(TokenType t) {
        switch (t) {
            case PLUS: return Bytecode.Op.ADD;
            case MINUS: return Bytecode.Op.SUB;
            case STAR: return Bytecode.Op.MUL;
            case SLASH: return Bytecode.Op.DIV;
            case PERCENT: return Bytecode.Op.REM;
            case EQ: return Bytecode.Op.EQ;
            case NE: return Bytecode.Op.NE;
            case LT: return Bytecode.Op.LT;
            case LE: return Bytecode.Op.LE;
            case GT: return Bytecode.Op.GT;
            case GE: return Bytecode.Op.GE;
            case BIT_AND: return Bytecode.Op.BIT_AND;
            case BIT_OR: return Bytecode.Op.BIT_OR;
            case BIT_XOR: return Bytecode.Op.BIT_XOR;
            case SHL: return Bytecode.Op.SHL;
            case SHR: return Bytecode.Op.SHR;
            case USHR: return Bytecode.Op.USHR;
            default: throw new IllegalArgumentException("不支持的二元运算: " + t);
        }
    }

    private static Bytecode.Op unaryOp(TokenType t) {
        switch (t) {
            case PLUS: return Bytecode.Op.NOP;
            case MINUS: return Bytecode.Op.NEG;
            case BANG: return Bytecode.Op.BANG;
            case BIT_NOT: return Bytecode.Op.BIT_NOT;
            default: throw new IllegalArgumentException("不支持的一元运算: " + t);
        }
    }

    private static Bytecode.Op compoundOp(TokenType t) {
        switch (t) {
            case PLUS_ASSIGN: return Bytecode.Op.ADD;
            case MINUS_ASSIGN: return Bytecode.Op.SUB;
            case STAR_ASSIGN: return Bytecode.Op.MUL;
            case SLASH_ASSIGN: return Bytecode.Op.DIV;
            case PERCENT_ASSIGN: return Bytecode.Op.REM;
            case AND_ASSIGN: return Bytecode.Op.BIT_AND;
            case OR_ASSIGN: return Bytecode.Op.BIT_OR;
            case XOR_ASSIGN: return Bytecode.Op.BIT_XOR;
            case SHL_ASSIGN: return Bytecode.Op.SHL;
            case SHR_ASSIGN: return Bytecode.Op.SHR;
            case USHR_ASSIGN: return Bytecode.Op.USHR;
            default: throw new IllegalArgumentException("不支持的复合赋值: " + t);
        }
    }
}
