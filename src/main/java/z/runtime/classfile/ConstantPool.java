package z.runtime.classfile;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** .zbc 常量池解析。索引从 1 开始。 */
public final class ConstantPool {
    public abstract static class Entry {}

    public static final class Utf8Entry extends Entry {
        public final String value;
        Utf8Entry(String value) { this.value = value; }
    }

    public static final class IntEntry extends Entry {
        public final int value;
        IntEntry(int value) { this.value = value; }
    }

    public static final class ClassEntry extends Entry {
        public final int nameIdx;
        ClassEntry(int nameIdx) { this.nameIdx = nameIdx; }
    }

    public static final class FieldRefEntry extends Entry {
        public final int classIdx;
        public final int nameIdx;
        public final int typeIdx;
        FieldRefEntry(int classIdx, int nameIdx, int typeIdx) {
            this.classIdx = classIdx;
            this.nameIdx = nameIdx;
            this.typeIdx = typeIdx;
        }
    }

    public static final class MethodRefEntry extends Entry {
        public final int classIdx;
        public final int nameIdx;
        public final int retTypeIdx;
        public final int[] paramTypeIdx;
        MethodRefEntry(int classIdx, int nameIdx, int retTypeIdx, int[] paramTypeIdx) {
            this.classIdx = classIdx;
            this.nameIdx = nameIdx;
            this.retTypeIdx = retTypeIdx;
            this.paramTypeIdx = paramTypeIdx;
        }
    }

    public static final class FuncRefEntry extends Entry {
        public final int nameIdx;
        public final int retTypeIdx;
        public final int[] paramTypeIdx;
        FuncRefEntry(int nameIdx, int retTypeIdx, int[] paramTypeIdx) {
            this.nameIdx = nameIdx;
            this.retTypeIdx = retTypeIdx;
            this.paramTypeIdx = paramTypeIdx;
        }
    }

    private final Entry[] entries;

    private ConstantPool(Entry[] entries) {
        this.entries = entries;
    }

    public static ConstantPool read(DataInputStream in) throws IOException {
        int count = in.readUnsignedShort();
        Entry[] entries = new Entry[count];
        for (int i = 1; i < count; i++) {
            entries[i] = readEntry(in);
        }
        return new ConstantPool(entries);
    }

    private static Entry readEntry(DataInputStream in) throws IOException {
        int tag = in.readUnsignedByte();
        switch (tag) {
            case 1: {
                int len = in.readUnsignedShort();
                byte[] bytes = new byte[len];
                in.readFully(bytes);
                return new Utf8Entry(new String(bytes, StandardCharsets.UTF_8));
            }
            case 2:
                return new IntEntry(in.readInt());
            case 3:
                return new ClassEntry(in.readUnsignedShort());
            case 4:
                return new FieldRefEntry(in.readUnsignedShort(), in.readUnsignedShort(), in.readUnsignedShort());
            case 5: {
                int classIdx = in.readUnsignedShort();
                int nameIdx = in.readUnsignedShort();
                int retIdx = in.readUnsignedShort();
                int count = in.readUnsignedShort();
                int[] params = readIndices(in, count);
                return new MethodRefEntry(classIdx, nameIdx, retIdx, params);
            }
            case 6: {
                int nameIdx = in.readUnsignedShort();
                int retIdx = in.readUnsignedShort();
                int count = in.readUnsignedShort();
                int[] params = readIndices(in, count);
                return new FuncRefEntry(nameIdx, retIdx, params);
            }
            default:
                throw new IOException("未知常量池 tag: " + tag);
        }
    }

    private static int[] readIndices(DataInputStream in, int count) throws IOException {
        int[] indices = new int[count];
        for (int i = 0; i < count; i++) indices[i] = in.readUnsignedShort();
        return indices;
    }

    private Entry get(int index) {
        if (index <= 0 || index >= entries.length || entries[index] == null) {
            throw new IllegalStateException("非法常量池索引: " + index);
        }
        return entries[index];
    }

    public String utf8(int index) { return ((Utf8Entry) get(index)).value; }
    public int intConst(int index) { return ((IntEntry) get(index)).value; }
    public String className(int index) { return utf8(((ClassEntry) get(index)).nameIdx); }
    public FieldRefEntry fieldRef(int index) { return (FieldRefEntry) get(index); }
    public MethodRefEntry methodRef(int index) { return (MethodRefEntry) get(index); }
    public FuncRefEntry funcRef(int index) { return (FuncRefEntry) get(index); }
}
