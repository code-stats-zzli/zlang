package z.compiler.codegen;

import z.compiler.format.ClassInfo;
import z.compiler.format.MethodInfo;

import java.util.List;

/** 完整 .zbc 的内存模型，供 ClassFileWriter 序列化。 */
public final class ZbcProgram {
    public final ConstantPool cp;
    public final List<ClassInfo> classes;
    public final List<MethodInfo> functions;
    public final int entryIdx;

    public ZbcProgram(ConstantPool cp, List<ClassInfo> classes,
                      List<MethodInfo> functions, int entryIdx) {
        this.cp = cp;
        this.classes = classes;
        this.functions = functions;
        this.entryIdx = entryIdx;
    }
}
