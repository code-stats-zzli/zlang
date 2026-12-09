package z.compiler.format;

import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;

/** 编译器侧类元数据。 */
public final class ClassInfo {
    public final int nameIdx;
    public final List<FieldInfo> fields;
    public final List<MethodInfo> methods;

    public ClassInfo(int nameIdx, List<FieldInfo> fields, List<MethodInfo> methods) {
        this.nameIdx = nameIdx;
        this.fields = fields;
        this.methods = methods;
    }

    public void write(DataOutputStream out) throws IOException {
        out.writeShort(nameIdx);
        out.writeShort(fields.size());
        for (FieldInfo f : fields) f.write(out);
        out.writeShort(methods.size());
        for (MethodInfo m : methods) m.write(out);
    }
}
