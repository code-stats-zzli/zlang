package z.runtime.vm;

import z.runtime.classfile.ClassFile;
import z.runtime.classfile.ConstantPool;
import z.runtime.classfile.ConstantPool.FuncRefEntry;
import z.runtime.classfile.ConstantPool.FieldRefEntry;
import z.runtime.classfile.ConstantPool.MethodRefEntry;
import z.runtime.classfile.MethodInfo;
import z.runtime.natives.ZNative;

import java.util.LinkedHashMap;
import java.util.Map;

import static z.runtime.classfile.Opcode.*;

/**
 * 执行引擎：加载 .zbc -> 建立方法区/堆 -> 找到 main -> 解释执行。
 * v1 用 Java 递归调用 execute() 实现 Z 调用栈；显式 ZStack 供 GC 与 trace 使用。
 */
public final class VM {
    private final ClassFile cf;
    private final ConstantPool cp;
    private final Map<String, ZClass> classes = new LinkedHashMap<>();
    private final Map<String, MethodInfo> functions = new LinkedHashMap<>();
    private final Heap heap = new Heap();
    private final ZStack callStack = new ZStack();
    private int maxCallDepth = 0;
    private boolean trace = false;

    public VM(ClassFile cf) {
        this.cf = cf;
        this.cp = cf.cp;
        load();
        heap.setGC(new z.runtime.gc.MarkSweepGC(heap, callStack, classes));
    }

    public void setTrace(boolean trace) {
        this.trace = trace;
    }

    public int gcCount() { return heap.gcCount(); }
    public int liveCount() { return heap.liveCount(); }
    public int stackDepth() { return callStack.depth(); }
    public int maxCallDepth() { return maxCallDepth; }

    /** 类加载：.zbc 中的类表/函数表 -> 运行时方法区。 */
    private void load() {
        for (ClassFile.ClassInfo ci : cf.classes) {
            ZClass cls = new ZClass(ci);
            classes.put(cls.name, cls);
        }
        for (MethodInfo m : cf.functions) {
            functions.put(m.name, m);
        }
    }

    /** 入口解析：entry_idx 指向 main 的 FUNCREF。 */
    public void run() {
        FuncRefEntry entry = cp.funcRef(cf.entryIdx);
        String mainName = cp.utf8(entry.nameIdx);
        MethodInfo main = functions.get(mainName);
        if (main == null) {
            throw new IllegalStateException("找不到入口函数: " + mainName);
        }
        execute(main, new Object[0]);
    }

    private Object execute(MethodInfo m, Object[] args) {
        Frame f = new Frame(m, args);
        callStack.push(f);
        if (callStack.depth() > maxCallDepth) maxCallDepth = callStack.depth();
        try {
            byte[] code = m.code;
            while (true) {
                int op = code[f.pc++] & 0xFF;
                if (trace) {
                    System.err.printf("[trace] %-20s pc=%-4d op=0x%02X sp=%d%n",
                            m.toString(), f.pc - 1, op, f.sp);
                }

                switch (op) {
                    case NOP:
                        break;

                    case ICONST_0: case ICONST_1: case ICONST_2:
                    case ICONST_3: case ICONST_4: case ICONST_5:
                        f.push(op - ICONST_0);
                        break;
                    case ICONST_M1:
                        f.push(-1);
                        break;
                    case BIPUSH:
                        f.push((int) (byte) code[f.pc++]);
                        break;
                    case LDC:
                        f.push(cp.intConst(u16(code, f.pc)));
                        f.pc += 2;
                        break;

                    case ILOAD:
                        f.push(f.locals[u8(code, f.pc++)]);
                        break;
                    case ISTORE:
                        f.locals[u8(code, f.pc++)] = f.pop();
                        break;
                    case ALOAD:
                        f.push(f.locals[u8(code, f.pc++)]);
                        break;
                    case ASTORE: {
                        int slot = u8(code, f.pc++);
                        f.locals[slot] = normalizeRef(f.pop());
                        break;
                    }

                    case GETFIELD: {
                        FieldRefEntry ref = cp.fieldRef(u16(code, f.pc));
                        f.pc += 2;
                        ZObject obj = asObject(f.pop());
                        ZClass owner = classes.get(cp.className(ref.classIdx));
                        int offset = owner.fieldOffset(cp.utf8(ref.nameIdx));
                        f.push(normalizeRef(obj.fields[offset]));
                        break;
                    }
                    case PUTFIELD: {
                        FieldRefEntry ref = cp.fieldRef(u16(code, f.pc));
                        f.pc += 2;
                        Object value = f.pop();
                        ZObject obj = asObject(f.pop());
                        ZClass owner = classes.get(cp.className(ref.classIdx));
                        int offset = owner.fieldOffset(cp.utf8(ref.nameIdx));
                        obj.fields[offset] = owner.isReferenceField(offset) ? normalizeRef(value) : value;
                        break;
                    }
                    case GETSTATIC: {
                        FieldRefEntry ref = cp.fieldRef(u16(code, f.pc));
                        f.pc += 2;
                        ZClass owner = classes.get(cp.className(ref.classIdx));
                        int offset = owner.fieldOffset(cp.utf8(ref.nameIdx));
                        f.push(normalizeRef(owner.staticFields[offset]));
                        break;
                    }
                    case PUTSTATIC: {
                        FieldRefEntry ref = cp.fieldRef(u16(code, f.pc));
                        f.pc += 2;
                        Object value = f.pop();
                        ZClass owner = classes.get(cp.className(ref.classIdx));
                        int offset = owner.fieldOffset(cp.utf8(ref.nameIdx));
                        owner.staticFields[offset] = owner.isReferenceField(offset) ? normalizeRef(value) : value;
                        break;
                    }

                    case IADD: {
                        int b = toInt(f.pop()), a = toInt(f.pop());
                        f.push(a + b);
                        break;
                    }
                    case ISUB: {
                        int b = toInt(f.pop()), a = toInt(f.pop());
                        f.push(a - b);
                        break;
                    }
                    case IMUL: {
                        int b = toInt(f.pop()), a = toInt(f.pop());
                        f.push(a * b);
                        break;
                    }
                    case IDIV: {
                        int b = toInt(f.pop()), a = toInt(f.pop());
                        if (b == 0) throw new RuntimeException("运行时错误: 除零");
                        f.push(a / b);
                        break;
                    }
                    case IREM: {
                        int b = toInt(f.pop()), a = toInt(f.pop());
                        if (b == 0) throw new RuntimeException("运行时错误: 取模除零");
                        f.push(a % b);
                        break;
                    }
                    case INEG:
                        f.push(-toInt(f.pop()));
                        break;

                    case GOTO: {
                        int offset = i16(code, f.pc);
                        f.pc += 2 + offset;
                        break;
                    }
                    case IFEQ: case IFNE: {
                        int offset = i16(code, f.pc);
                        f.pc += 2;
                        int value = toInt(f.pop());
                        if ((op == IFEQ && value == 0) || (op == IFNE && value != 0)) {
                            f.pc += offset;
                        }
                        break;
                    }
                    case IF_ICMPEQ: case IF_ICMPNE: case IF_ICMPLT:
                    case IF_ICMPLE: case IF_ICMPGT: case IF_ICMPGE: {
                        int offset = i16(code, f.pc);
                        f.pc += 2;
                        Object b = f.pop();
                        Object a = f.pop();
                        boolean take;
                        switch (op) {
                            case IF_ICMPEQ: take = valuesEqual(a, b); break;
                            case IF_ICMPNE: take = !valuesEqual(a, b); break;
                            case IF_ICMPLT: take = toInt(a) <  toInt(b); break;
                            case IF_ICMPLE: take = toInt(a) <= toInt(b); break;
                            case IF_ICMPGT: take = toInt(a) >  toInt(b); break;
                            case IF_ICMPGE: take = toInt(a) >= toInt(b); break;
                            default: throw new IllegalStateException();
                        }
                        if (take) f.pc += offset;
                        break;
                    }

                    case CALL: {
                        FuncRefEntry ref = cp.funcRef(u16(code, f.pc));
                        f.pc += 2;
                        MethodInfo callee = functions.get(cp.utf8(ref.nameIdx));
                        if (callee == null) {
                            throw new RuntimeException("未找到函数: " + cp.utf8(ref.nameIdx));
                        }
                        Object[] argsForCall = popArgs(f, ref.paramTypeIdx.length);
                        Object ret = execute(callee, argsForCall);
                        if (callee.returnsValue()) f.push(normalizeReturn(ret));
                        break;
                    }
                    case CALLVIRT: {
                        MethodRefEntry ref = cp.methodRef(u16(code, f.pc));
                        f.pc += 2;
                        Object[] argsForCall = popArgs(f, ref.paramTypeIdx.length);
                        ZObject receiver = asObject(f.pop());
                        MethodInfo callee = receiver.cls.method(cp.utf8(ref.nameIdx));
                        Object[] fullArgs = new Object[argsForCall.length + 1];
                        fullArgs[0] = receiver; // slot 0 = this
                        System.arraycopy(argsForCall, 0, fullArgs, 1, argsForCall.length);
                        Object ret = execute(callee, fullArgs);
                        if (callee.returnsValue()) f.push(normalizeReturn(ret));
                        break;
                    }
                    case NEW: {
                        String className = cp.className(u16(code, f.pc));
                        f.pc += 2;
                        ZClass cls = classes.get(className);
                        if (cls == null) throw new RuntimeException("未知类: " + className);
                        f.push(heap.alloc(cls));
                        break;
                    }

                    case PRINT_INT:
                        ZNative.printInt(f.pop());
                        break;
                    case PRINT_BOOL:
                        ZNative.printBool(f.pop());
                        break;

                    case RETURN:
                        return null;
                    case IRETURN:
                        return f.pop();
                    case ARETURN:
                        return normalizeRef(f.pop());
                    case POP:
                        f.pop();
                        break;
                    case DUP:
                        f.push(f.stack[f.sp - 1]);
                        break;

                    default:
                        throw new RuntimeException("未知操作码: 0x" + Integer.toHexString(op));
                }
            }
        } finally {
            callStack.pop();
        }
    }

    // ---------------- 辅助 ----------------

    private static int u8(byte[] code, int pc) {
        return code[pc] & 0xFF;
    }

    private static int u16(byte[] code, int pc) {
        return ((code[pc] & 0xFF) << 8) | (code[pc + 1] & 0xFF);
    }

    private static int i16(byte[] code, int pc) {
        return (short) u16(code, pc);
    }

    private static int toInt(Object value) {
        if (value instanceof Integer) return (Integer) value;
        if (value == null) return 0;
        throw new RuntimeException("期望整数，实际为 " + value.getClass().getSimpleName());
    }

    private static ZObject asObject(Object value) {
        if (value == null || (value instanceof Integer && (Integer) value == 0)) {
            throw new RuntimeException("运行时错误: 空引用");
        }
        if (!(value instanceof ZObject)) {
            throw new RuntimeException("期望对象引用，实际为 " + value.getClass().getSimpleName());
        }
        return (ZObject) value;
    }

    /** 引用零值统一：Integer(0) <-> null。 */
    private static Object normalizeRef(Object value) {
        return (value instanceof Integer && (Integer) value == 0) ? null : value;
    }

    private static Object normalizeReturn(Object value) {
        return value == null ? Integer.valueOf(0) : value;
    }

    private static Object[] popArgs(Frame frame, int count) {
        Object[] args = new Object[count];
        for (int i = count - 1; i >= 0; i--) {
            args[i] = frame.pop();
        }
        return args;
    }

    private static boolean valuesEqual(Object a, Object b) {
        if (a instanceof Integer && b instanceof Integer) {
            return ((Integer) a).intValue() == ((Integer) b).intValue();
        }
        return a == b;
    }
}
