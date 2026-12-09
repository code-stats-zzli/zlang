package z.compiler.format;

import java.io.DataOutputStream;
import java.io.IOException;

/** 编译器侧字段元数据。 */
public final class FieldInfo {
    public final int nameIdx;
    public final int typeIdx;
    public final boolean isStatic;

    public FieldInfo(int nameIdx, int typeIdx, boolean isStatic) {
        this.nameIdx = nameIdx;
        this.typeIdx = typeIdx;
        this.isStatic = isStatic;
    }

    public void write(DataOutputStream out) throws IOException {
        out.writeShort(nameIdx);
        out.writeShort(typeIdx);
        out.writeByte(isStatic ? 1 : 0);
    }
}
