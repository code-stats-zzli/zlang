package z.compiler.format;

import java.io.DataOutputStream;
import java.io.IOException;

/** 方法/函数元数据：签名 + 栈帧尺寸 + 字节码。 */
public final class MethodInfo {
    public final int nameIdx;
    public final int retTypeIdx;
    public final int[] paramTypeIdx;
    public final int maxStack;
    public final int maxLocals;
    public final byte[] code;
    public final boolean isStatic;
    public final String debugName;

    public MethodInfo(int nameIdx, int retTypeIdx, int[] paramTypeIdx,
                      int maxStack, int maxLocals, byte[] code,
                      boolean isStatic, String debugName) {
        this.nameIdx = nameIdx;
        this.retTypeIdx = retTypeIdx;
        this.paramTypeIdx = paramTypeIdx;
        this.maxStack = maxStack;
        this.maxLocals = maxLocals;
        this.code = code;
        this.isStatic = isStatic;
        this.debugName = debugName;
    }

    public int paramCount() {
        return paramTypeIdx.length;
    }

    public void write(DataOutputStream out) throws IOException {
        out.writeShort(nameIdx);
        out.writeShort(retTypeIdx);
        out.writeShort(paramTypeIdx.length);
        for (int idx : paramTypeIdx) out.writeShort(idx);
        out.writeShort(maxStack);
        out.writeShort(maxLocals);
        out.writeInt(code.length);
        out.write(code);
        out.writeByte(isStatic ? 1 : 0);
    }
}
