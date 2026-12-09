package z.runtime.classfile;

import java.io.DataInputStream;
import java.io.IOException;

/** .zbc 方法/函数元数据：签名 + 栈帧尺寸 + 字节码。 */
public final class MethodInfo {
    public final String name;
    public final String retType;
    public final String[] paramTypes;
    public final int maxStack;
    public final int maxLocals;
    public final byte[] code;
    public final boolean isStatic;
    public String ownerClass;

    public MethodInfo(String name, String retType, String[] paramTypes,
                      int maxStack, int maxLocals, byte[] code, boolean isStatic) {
        this.name = name;
        this.retType = retType;
        this.paramTypes = paramTypes;
        this.maxStack = maxStack;
        this.maxLocals = maxLocals;
        this.code = code;
        this.isStatic = isStatic;
    }

    public int paramCount() {
        return paramTypes.length;
    }

    public boolean returnsValue() {
        return !"void".equals(retType);
    }

    public static MethodInfo read(DataInputStream in, ConstantPool cp) throws IOException {
        String name = cp.utf8(in.readUnsignedShort());
        String retType = cp.utf8(in.readUnsignedShort());
        int count = in.readUnsignedShort();
        String[] params = new String[count];
        for (int i = 0; i < count; i++) {
            params[i] = cp.utf8(in.readUnsignedShort());
        }
        int maxStack = in.readUnsignedShort();
        int maxLocals = in.readUnsignedShort();
        int codeLen = in.readInt();
        byte[] code = new byte[codeLen];
        in.readFully(code);
        boolean isStatic = in.readUnsignedByte() != 0;
        return new MethodInfo(name, retType, params, maxStack, maxLocals, code, isStatic);
    }

    @Override
    public String toString() {
        return (ownerClass == null ? "" : ownerClass + ".") + name + "(" + String.join(",", paramTypes) + ")";
    }
}
