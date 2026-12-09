package z.runtime.classfile;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** .zbc 文件加载器：严格按 spec/zbc-format.md 顺序解析。 */
public final class ClassFile {
    public static final int MAGIC = 0x5A424331; // "ZBC1"
    public static final int VERSION = 1;

    public final ConstantPool cp;
    public final List<ClassInfo> classes;
    public final List<MethodInfo> functions;
    public final int entryIdx;

    private ClassFile(ConstantPool cp, List<ClassInfo> classes,
                      List<MethodInfo> functions, int entryIdx) {
        this.cp = cp;
        this.classes = classes;
        this.functions = functions;
        this.entryIdx = entryIdx;
    }

    public static final class ClassInfo {
        public final String name;
        public final List<FieldInfo> fields;
        public final List<MethodInfo> methods;

        ClassInfo(String name, List<FieldInfo> fields, List<MethodInfo> methods) {
            this.name = name;
            this.fields = fields;
            this.methods = methods;
        }

        /**
         * 从非字节码来源（例如 zengine 的源码 AST）构造类元数据。
         * 方法体可为空，运行时按执行模式分别取字节码或 AST。
         */
        public static ClassInfo of(String name, List<FieldInfo> fields, List<MethodInfo> methods) {
            return new ClassInfo(name, fields, methods);
        }
    }

    public static ClassFile read(String path) throws IOException {
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(path)))) {
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IOException("不是合法的 ZBC 文件: magic=0x" + Integer.toHexString(magic));
            }
            int version = in.readUnsignedShort();
            if (version != VERSION) {
                throw new IOException("不支持的 ZBC 版本: " + version);
            }

            ConstantPool cp = ConstantPool.read(in);

            int classCount = in.readUnsignedShort();
            List<ClassInfo> classes = new ArrayList<>();
            for (int i = 0; i < classCount; i++) {
                String name = cp.utf8(in.readUnsignedShort());
                int fieldCount = in.readUnsignedShort();
                List<FieldInfo> fields = new ArrayList<>();
                for (int j = 0; j < fieldCount; j++) fields.add(FieldInfo.read(in, cp));
                int methodCount = in.readUnsignedShort();
                List<MethodInfo> methods = new ArrayList<>();
                for (int j = 0; j < methodCount; j++) {
                    MethodInfo m = MethodInfo.read(in, cp);
                    m.ownerClass = name;
                    methods.add(m);
                }
                classes.add(new ClassInfo(name, fields, methods));
            }

            int functionCount = in.readUnsignedShort();
            List<MethodInfo> functions = new ArrayList<>();
            for (int i = 0; i < functionCount; i++) {
                MethodInfo m = MethodInfo.read(in, cp);
                m.ownerClass = "<top-level>";
                functions.add(m);
            }

            int entryIdx = in.readUnsignedShort();
            return new ClassFile(cp, classes, functions, entryIdx);
        }
    }
}
