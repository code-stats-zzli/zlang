package z.runtime.classfile;

import java.io.DataInputStream;
import java.io.IOException;

/** .zbc 字段元数据。 */
public final class FieldInfo {
    public final String name;
    public final String type;
    public final boolean isStatic;

    public FieldInfo(String name, String type, boolean isStatic) {
        this.name = name;
        this.type = type;
        this.isStatic = isStatic;
    }

    public static FieldInfo read(DataInputStream in, ConstantPool cp) throws IOException {
        String name = cp.utf8(in.readUnsignedShort());
        String type = cp.utf8(in.readUnsignedShort());
        boolean isStatic = in.readUnsignedByte() != 0;
        return new FieldInfo(name, type, isStatic);
    }
}
