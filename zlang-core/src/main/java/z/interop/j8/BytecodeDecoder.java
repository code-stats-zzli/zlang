package z.interop.j8;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Java 8 class 文件只读解码器（TSL-J8 P2）。
 *
 * <p>零第三方依赖：解析常量池、类头、字段、方法、Code 属性、异常表、
 * LocalVariableTable 与 Signature，供 {@link Java8ToZAst} 归一为 Z AST。
 * 不加载 JVM 类，也不接触宿主对象堆。</p>
 */
public final class BytecodeDecoder {
    /** Java 8 及以下支持的最高 class 主版本号（major ≤ 52）。 */
    public static final int JAVA8_MAJOR = 52;

    private BytecodeDecoder() {}

    public static final class Const {
        public final int tag;
        public final int a;
        public final int b;
        public final Object value;

        Const(int tag, int a, int b, Object value) {
            this.tag = tag;
            this.a = a;
            this.b = b;
            this.value = value;
        }
    }

    public static final class Field {
        public final int access;
        public final String name;
        public final String descriptor;
        public String signature;
        public Object constantValue;

        Field(int access, String name, String descriptor) {
            this.access = access;
            this.name = name;
            this.descriptor = descriptor;
        }
    }

    public static final class Handler {
        public final int start;
        public final int end;
        public final int handler;
        /** 0 表示 finally 块。 */
        public final int catchType;

        Handler(int start, int end, int handler, int catchType) {
            this.start = start;
            this.end = end;
            this.handler = handler;
            this.catchType = catchType;
        }
    }

    public static final class Local {
        public final int start;
        public final int length;
        public final int slot;
        public final String name;
        public final String descriptor;
        public final String signature;

        Local(int start, int length, int slot, String name, String descriptor, String signature) {
            this.start = start;
            this.length = length;
            this.slot = slot;
            this.name = name;
            this.descriptor = descriptor;
            this.signature = signature;
        }
    }

    public static final class Code {
        public final int maxStack;
        public final int maxLocals;
        public final byte[] bytes;
        public final List<Handler> handlers;
        public final List<Local> locals;

        Code(int maxStack, int maxLocals, byte[] bytes, List<Handler> handlers, List<Local> locals) {
            this.maxStack = maxStack;
            this.maxLocals = maxLocals;
            this.bytes = bytes;
            this.handlers = handlers;
            this.locals = locals;
        }
    }

    public static final class Method {
        public final int access;
        public final String name;
        public final String descriptor;
        public String signature;
        public final List<String> exceptions = new ArrayList<>();
        public Code code;

        Method(int access, String name, String descriptor) {
            this.access = access;
            this.name = name;
            this.descriptor = descriptor;
        }
    }

    public static final class ClassFile {
        public final int major;
        public final int minor;
        public final int access;
        public final String className;
        public final String superClass;
        public final List<String> interfaces;
        public final List<Const> pool;
        public final List<Field> fields;
        public final List<Method> methods;
        public String signature;

        ClassFile(int minor, int major, int access, String className, String superClass,
                  List<String> interfaces, List<Const> pool, List<Field> fields, List<Method> methods) {
            this.minor = minor;
            this.major = major;
            this.access = access;
            this.className = className;
            this.superClass = superClass;
            this.interfaces = interfaces;
            this.pool = pool;
            this.fields = fields;
            this.methods = methods;
        }

        public String utf8(int index) {
            if (index <= 0 || index >= pool.size()) return null;
            Const c = pool.get(index);
            return c != null && c.tag == 1 ? (String) c.value : null;
        }

        public String className(int index) {
            if (index <= 0 || index >= pool.size()) return null;
            Const c = pool.get(index);
            if (c == null || c.tag != 7) return null;
            String raw = utf8(c.a);
            return raw == null ? null : raw.replace('/', '.');
        }

        /** 解析 Fieldref / Methodref / InterfaceMethodref：返回 {类名, 成员名, 描述符}。 */
        public String[] memberRef(int index) {
            if (index <= 0 || index >= pool.size()) return null;
            Const c = pool.get(index);
            if (c == null || (c.tag != 9 && c.tag != 10 && c.tag != 11)) return null;
            String owner = className(c.a);
            Const nat = c.b > 0 && c.b < pool.size() ? pool.get(c.b) : null;
            if (owner == null || nat == null || nat.tag != 12) return null;
            return new String[]{owner, utf8(nat.a), utf8(nat.b)};
        }

        public Object constant(int index) {
            if (index <= 0 || index >= pool.size()) return null;
            Const c = pool.get(index);
            if (c == null) return null;
            if (c.tag == 8) return utf8(c.a);
            if (c.tag == 3 || c.tag == 4) return c.value;
            return null;
        }
    }

    public static ClassFile decode(Path path) throws IOException {
        return decode(Files.readAllBytes(path));
    }

    public static ClassFile decode(byte[] bytes) throws IOException {
        if (bytes == null || bytes.length < 10) throw new IOException("class 文件为空或过短");
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        if (in.readInt() != 0xCAFEBABE) throw new IOException("非法 class 魔数");
        int minor = in.readUnsignedShort();
        int major = in.readUnsignedShort();
        int cpCount = in.readUnsignedShort();
        List<Const> pool = new ArrayList<>(cpCount);
        pool.add(null);
        for (int i = 1; i < cpCount; i++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1: pool.add(new Const(tag, 0, 0, in.readUTF())); break;
                case 3: pool.add(new Const(tag, 0, 0, in.readInt())); break;
                case 4: pool.add(new Const(tag, 0, 0, in.readFloat())); break;
                case 5: pool.add(new Const(tag, 0, 0, in.readLong())); i++; break;
                case 6: pool.add(new Const(tag, 0, 0, in.readDouble())); i++; break;
                case 7: case 8: case 16: case 19: case 20:
                    pool.add(new Const(tag, in.readUnsignedShort(), 0, null)); break;
                case 9: case 10: case 11: case 12: case 17: case 18:
                    pool.add(new Const(tag, in.readUnsignedShort(), in.readUnsignedShort(), null)); break;
                case 15:
                    pool.add(new Const(tag, in.readUnsignedByte(), in.readUnsignedShort(), null)); break;
                default: throw new IOException("未知常量池标签 " + tag + " @ " + i);
            }
        }
        ClassFile probe = new ClassFile(minor, major, 0, null, null,
                Collections.<String>emptyList(), pool, Collections.<Field>emptyList(),
                Collections.<Method>emptyList());
        int access = in.readUnsignedShort();
        String thisClass = probe.className(in.readUnsignedShort());
        String superClass = probe.className(in.readUnsignedShort());
        int ifaceCount = in.readUnsignedShort();
        List<String> interfaces = new ArrayList<>(ifaceCount);
        for (int i = 0; i < ifaceCount; i++) interfaces.add(probe.className(in.readUnsignedShort()));
        List<Field> fields = new ArrayList<>();
        int fieldCount = in.readUnsignedShort();
        for (int i = 0; i < fieldCount; i++) {
            int fAccess = in.readUnsignedShort();
            String name = probe.utf8(in.readUnsignedShort());
            String desc = probe.utf8(in.readUnsignedShort());
            Field f = new Field(fAccess, name, desc);
            int attrCount = in.readUnsignedShort();
            for (int a = 0; a < attrCount; a++) {
                String attrName = probe.utf8(in.readUnsignedShort());
                byte[] data = readAttribute(in);
                if ("ConstantValue".equals(attrName) && data.length >= 2) {
                    int constIdx = ((data[0] & 0xFF) << 8) | (data[1] & 0xFF);
                    f.constantValue = probe.constant(constIdx);
                } else if ("Signature".equals(attrName) && data.length >= 2) {
                    f.signature = probe.utf8(((data[0] & 0xFF) << 8) | (data[1] & 0xFF));
                }
            }
            fields.add(f);
        }
        List<Method> methods = new ArrayList<>();
        int methodCount = in.readUnsignedShort();
        for (int i = 0; i < methodCount; i++) {
            int mAccess = in.readUnsignedShort();
            String name = probe.utf8(in.readUnsignedShort());
            String desc = probe.utf8(in.readUnsignedShort());
            Method m = new Method(mAccess, name, desc);
            int attrCount = in.readUnsignedShort();
            for (int a = 0; a < attrCount; a++) {
                String attrName = probe.utf8(in.readUnsignedShort());
                byte[] data = readAttribute(in);
                if ("Code".equals(attrName)) {
                    m.code = parseCode(probe, data);
                } else if ("Signature".equals(attrName) && data.length >= 2) {
                    m.signature = probe.utf8(((data[0] & 0xFF) << 8) | (data[1] & 0xFF));
                } else if ("Exceptions".equals(attrName) && data.length >= 2) {
                    DataInputStream ai = new DataInputStream(new ByteArrayInputStream(data));
                    int n = ai.readUnsignedShort();
                    for (int e = 0; e < n; e++) m.exceptions.add(probe.className(ai.readUnsignedShort()));
                }
            }
            methods.add(m);
        }
        ClassFile cf = new ClassFile(minor, major, access, thisClass, superClass, interfaces,
                pool, fields, methods);
        int classAttrCount = in.readUnsignedShort();
        for (int a = 0; a < classAttrCount; a++) {
            String attrName = probe.utf8(in.readUnsignedShort());
            byte[] data = readAttribute(in);
            if ("Signature".equals(attrName) && data.length >= 2) {
                cf.signature = cf.utf8(((data[0] & 0xFF) << 8) | (data[1] & 0xFF));
            }
        }
        return cf;
    }

    private static Code parseCode(ClassFile cf, byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        int maxStack = in.readUnsignedShort();
        int maxLocals = in.readUnsignedShort();
        int codeLen = (int) (in.readInt() & 0xFFFFFFFFL);
        byte[] code = new byte[codeLen];
        in.readFully(code);
        int handlerCount = in.readUnsignedShort();
        List<Handler> handlers = new ArrayList<>(handlerCount);
        for (int i = 0; i < handlerCount; i++) {
            handlers.add(new Handler(in.readUnsignedShort(), in.readUnsignedShort(),
                    in.readUnsignedShort(), in.readUnsignedShort()));
        }
        List<Local> locals = new ArrayList<>();
        int attrCount = in.readUnsignedShort();
        for (int a = 0; a < attrCount; a++) {
            String name = cf.utf8(in.readUnsignedShort());
            byte[] attr = readAttribute(in);
            if ("LocalVariableTable".equals(name) || "LocalVariableTypeTable".equals(name)) {
                DataInputStream li = new DataInputStream(new ByteArrayInputStream(attr));
                int n = li.readUnsignedShort();
                for (int j = 0; j < n; j++) {
                    int start = li.readUnsignedShort();
                    int length = li.readUnsignedShort();
                    String varName = cf.utf8(li.readUnsignedShort());
                    String desc = cf.utf8(li.readUnsignedShort());
                    int slot = li.readUnsignedShort();
                    boolean typeTable = "LocalVariableTypeTable".equals(name);
                    locals.add(new Local(start, length, slot, varName,
                            typeTable ? null : desc, typeTable ? desc : null));
                }
            }
        }
        return new Code(maxStack, maxLocals, code,
                Collections.unmodifiableList(handlers), Collections.unmodifiableList(locals));
    }

    private static byte[] readAttribute(DataInputStream in) throws IOException {
        long len = in.readInt() & 0xFFFFFFFFL;
        if (len > 64L * 1024 * 1024) throw new IOException("class 属性过大: " + len);
        byte[] data = new byte[(int) len];
        in.readFully(data);
        return data;
    }
}
