package z.compiler.codegen;

import z.compiler.format.Opcode;

import java.io.ByteArrayOutputStream;

/**
 * 指令发射器：负责字节写入、跳转回填、max_stack 统计。
 * 跳转偏移基准为下一条指令地址（操作数之后）。
 */
public final class CodeEmitter {
    private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
    private final java.util.List<Patch> patches = new java.util.ArrayList<>();
    private int curStack = 0;
    private int maxStack = 0;

    private static final class Patch {
        final int operandPos;
        final Label label;

        Patch(int operandPos, Label label) {
            this.operandPos = operandPos;
            this.label = label;
        }
    }

    public int pc() {
        return buf.size();
    }

    public void emit(int op) {
        writeOp(op);
    }

    public void emitU8(int op, int operand) {
        writeOp(op);
        buf.write(operand & 0xFF);
    }

    public void emitI8(int op, int operand) {
        writeOp(op);
        buf.write(operand & 0xFF);
    }

    public void emitU16(int op, int operand) {
        writeOp(op);
        writeU16(operand);
    }

    public void emitJump(int op, Label label) {
        writeOp(op);
        patches.add(new Patch(pc(), label));
        writeU16(0);
    }

    /** call / callvirt 的栈效果依赖参数个数与返回类型，单独处理。 */
    public void emitCall(int op, int constantIndex, int argc, boolean hasReturn) {
        writeOp(op);
        writeU16(constantIndex);
        int delta = -argc - (op == Opcode.CALLVIRT ? 1 : 0) + (hasReturn ? 1 : 0);
        adjust(delta);
    }

    public void bind(Label label) {
        if (label.isBound()) throw new IllegalStateException("标签重复绑定");
        label.target = pc();
    }

    public int maxStack() {
        return maxStack;
    }

    public int stackDepth() {
        return curStack;
    }

    /** 语句边界处校准栈深度：分支合并后线性追踪会高估，语句结束必然归零。 */
    public void setStackDepth(int depth) {
        this.curStack = depth;
    }

    public byte[] finish() {
        byte[] code = buf.toByteArray();
        for (Patch patch : patches) {
            if (!patch.label.isBound()) {
                throw new IllegalStateException("存在未绑定的跳转标签");
            }
            int offset = patch.label.target - (patch.operandPos + 2);
            int value = offset & 0xFFFF;
            code[patch.operandPos] = (byte) (value >>> 8);
            code[patch.operandPos + 1] = (byte) value;
        }
        return code;
    }

    private void writeOp(int op) {
        buf.write(op & 0xFF);
        adjust(stackEffect(op));
    }

    private void writeU16(int value) {
        buf.write((value >>> 8) & 0xFF);
        buf.write(value & 0xFF);
    }

    private void adjust(int delta) {
        curStack += delta;
        if (curStack < 0) throw new IllegalStateException("操作数栈深度为负");
        if (curStack > maxStack) maxStack = curStack;
    }

    private static int stackEffect(int op) {
        switch (op) {
            case Opcode.ICONST_0: case Opcode.ICONST_1: case Opcode.ICONST_2:
            case Opcode.ICONST_3: case Opcode.ICONST_4: case Opcode.ICONST_5:
            case Opcode.ICONST_M1: case Opcode.BIPUSH: case Opcode.LDC:
            case Opcode.ILOAD: case Opcode.ALOAD: case Opcode.NEW:
            case Opcode.GETSTATIC: case Opcode.DUP:
                return 1;

            // 弹 2 压 1，净 -1
            case Opcode.IADD: case Opcode.ISUB: case Opcode.IMUL:
            case Opcode.IDIV: case Opcode.IREM:
            case Opcode.ISTORE: case Opcode.ASTORE:
            case Opcode.PRINT_INT: case Opcode.PRINT_BOOL:
            case Opcode.IRETURN: case Opcode.ARETURN: case Opcode.POP:
            case Opcode.IFEQ: case Opcode.IFNE: case Opcode.PUTSTATIC:
                return -1;

            // 弹 2 不压
            case Opcode.IF_ICMPEQ: case Opcode.IF_ICMPNE: case Opcode.IF_ICMPLT:
            case Opcode.IF_ICMPLE: case Opcode.IF_ICMPGT: case Opcode.IF_ICMPGE:
            case Opcode.PUTFIELD:
                return -2;

            // 弹 1 压 1 或零效果
            case Opcode.INEG: case Opcode.GETFIELD:
            case Opcode.GOTO: case Opcode.RETURN: case Opcode.NOP:
            case Opcode.CALL: case Opcode.CALLVIRT:
                return 0;

            default:
                throw new IllegalArgumentException("未知操作码: " + op);
        }
    }
}
