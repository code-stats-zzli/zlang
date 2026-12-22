package z.compiler;

import z.lang.Sema;
import z.lang.Token;
import z.lang.TokenType;
import z.lang.ZType;
import z.lang.ast.Ast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 稳定的按类二进制格式 ZBC3：不依赖 Java 序列化，可单独分发 .zbc。
 *
 * <p>文件结构：magic(4) + version(int) + 字符串池 + 类名 + 接口/泛型参数 +
 * 字段表 + 方法表（含签名、指令码、异常表）。常量池只存字符串，指令中的
 * 字符串以池索引编码，因此同一份 .zbc 可跨 store、跨 JVM 版本读取。</p>
 */
public final class Zbc3 {
    private Zbc3() {}

    public static final String MAGIC = "ZBC3";
    public static final int VERSION = 4;

    private static final int TAG_NULL = 0;
    private static final int TAG_INT = 1;
    private static final int TAG_LONG = 2;
    private static final int TAG_FLOAT = 3;
    private static final int TAG_DOUBLE = 4;
    private static final int TAG_STRING = 5;
    private static final int TAG_BOOL = 6;
    private static final int TAG_TYPE = 7;
    private static final int TAG_LABEL = 8;
    private static final int TAG_CHAR = 9;
    private static final int TAG_ARRAY = 10;

    public static byte[] writeClass(Bytecode.ClassCode cls) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.write(MAGIC.getBytes(StandardCharsets.US_ASCII));
        out.writeInt(VERSION);

        List<String> pool = new ArrayList<>();
        Map<String, Integer> poolIndex = new LinkedHashMap<>();
        collectStrings(cls, pool, poolIndex);
        out.writeInt(pool.size());
        for (String s : pool) writeUTF(out, s);

        writeUTF(out, cls.name);
        out.writeBoolean(cls.isInterface);
        out.writeBoolean(cls.isFinal);
        out.writeInt(cls.interfaces.size());
        for (String iface : cls.interfaces) writeUTF(out, iface);
        out.writeBoolean(cls.superClass != null);
        if (cls.superClass != null) writeUTF(out, cls.superClass);
        out.writeInt(cls.typeParams.size());
        for (String param : cls.typeParams) writeUTF(out, param);

        out.writeInt(cls.fields.size());
        for (Bytecode.FieldCode field : cls.fields) {
            writeUTF(out, field.name);
            writeUTF(out, field.type.persist());
        }
        out.writeInt(cls.staticFields.size());
        for (Bytecode.FieldCode field : cls.staticFields) {
            writeUTF(out, field.name);
            writeUTF(out, field.type.persist());
        }

        out.writeInt(cls.methods.size());
        for (Map.Entry<String, Bytecode.MethodCode> entry : cls.methods.entrySet()) {
            writeUTF(out, entry.getKey());
            writeMethod(out, entry.getValue(), poolIndex);
        }
        out.writeBoolean(cls.constructor != null);
        if (cls.constructor != null) writeMethod(out, cls.constructor, poolIndex);
        out.writeBoolean(cls.staticInitializer != null);
        if (cls.staticInitializer != null) writeMethod(out, cls.staticInitializer, poolIndex);
        out.flush();
        return bytes.toByteArray();
    }

    public static Bytecode.ClassCode readClass(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (!MAGIC.equals(new String(magic, StandardCharsets.US_ASCII))) {
            throw new IOException("不是 ZBC3 字节码");
        }
        int version = in.readInt();
        if (version < 1 || version > VERSION) throw new IOException("不支持的 ZBC3 版本: " + version);

        int poolSize = in.readInt();
        List<String> pool = new ArrayList<>();
        for (int i = 0; i < poolSize; i++) pool.add(readUTF(in));

        Bytecode.ClassCode cls = new Bytecode.ClassCode(readUTF(in));
        cls.isInterface = in.readBoolean();
        if (version >= 4) cls.isFinal = in.readBoolean();
        int ifaceCount = in.readInt();
        for (int i = 0; i < ifaceCount; i++) cls.interfaces.add(readUTF(in));
        if (version >= 3 && in.readBoolean()) cls.superClass = readUTF(in);
        int typeParamCount = in.readInt();
        for (int i = 0; i < typeParamCount; i++) cls.typeParams.add(readUTF(in));

        int fieldCount = in.readInt();
        for (int i = 0; i < fieldCount; i++) {
            String name = readUTF(in);
            ZType type = ZType.parse(readUTF(in));
            cls.fields.add(new Bytecode.FieldCode(name, type));
        }
        if (version >= 2) {
            int staticFieldCount = in.readInt();
            for (int i = 0; i < staticFieldCount; i++) {
                String name = readUTF(in);
                ZType type = ZType.parse(readUTF(in));
                cls.staticFields.add(new Bytecode.FieldCode(name, type));
            }
        }

        int methodCount = in.readInt();
        for (int i = 0; i < methodCount; i++) {
            String key = readUTF(in);
            cls.methods.put(key, readMethod(in, pool, version));
        }
        if (in.readBoolean()) cls.constructor = readMethod(in, pool, version);
        if (version >= 2 && in.readBoolean()) cls.staticInitializer = readMethod(in, pool, version);
        return cls;
    }

    public static byte[] writeLibrary(Map<String, Bytecode.ClassCode> classes) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.write(MAGIC.getBytes(StandardCharsets.US_ASCII));
        out.writeInt(VERSION);
        out.writeInt(classes.size());
        for (Bytecode.ClassCode cls : classes.values()) {
            byte[] unit = writeClass(cls);
            out.writeInt(unit.length);
            out.write(unit);
        }
        out.flush();
        return bytes.toByteArray();
    }

    public static Map<String, Bytecode.ClassCode> readLibrary(byte[] data) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (!MAGIC.equals(new String(magic, StandardCharsets.US_ASCII))) {
            throw new IOException("不是 ZBC3 类库");
        }
        int version = in.readInt();
        if (version < 1 || version > VERSION) throw new IOException("不支持的 ZBC3 版本: " + version);
        int count = in.readInt();
        Map<String, Bytecode.ClassCode> out = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            int length = in.readInt();
            byte[] unit = new byte[length];
            in.readFully(unit);
            Bytecode.ClassCode cls = readClass(unit);
            out.put(cls.name, cls);
        }
        return out;
    }

    /** 从编译产物生成类型签名（无方法体），供 Sema 在调用方无源码时做类型检查。 */
    public static Ast.ClassDecl signature(Bytecode.ClassCode cls) {
        List<Ast.FieldDecl> fields = new ArrayList<>();
        for (Bytecode.FieldCode f : cls.fields) {
            fields.add(new Ast.FieldDecl(f.name, f.type, null, false, false, false));
        }
        for (Bytecode.FieldCode f : cls.staticFields) {
            fields.add(new Ast.FieldDecl(f.name, f.type, null, false, true, false));
        }
        List<Ast.MethodDecl> methods = new ArrayList<>();
        for (Bytecode.MethodCode m : cls.methods.values()) {
            if ("<clinit>".equals(m.name)) continue;
            List<Ast.Param> params = new ArrayList<>();
            for (int i = 0; i < m.paramTypes.size(); i++) {
                params.add(new Ast.Param(m.params.get(i), m.paramTypes.get(i)));
            }
            methods.add(new Ast.MethodDecl(m.name, m.returnType, params, null,
                    m.isStatic, false, null, false, null, new ArrayList<String>(), m.isFinal));
        }
        Ast.ConstructorDecl constructor = null;
        if (cls.constructor != null) {
            List<Ast.Param> params = new ArrayList<>();
            for (int i = 0; i < cls.constructor.paramTypes.size(); i++) {
                params.add(new Ast.Param(cls.constructor.params.get(i), cls.constructor.paramTypes.get(i)));
            }
            constructor = new Ast.ConstructorDecl(params, null);
        }
        return new Ast.ClassDecl(simpleName(cls.name), cls.name, fields, methods, constructor,
                cls.isInterface, cls.isFinal, cls.superClass, cls.interfaces, cls.typeParams);
    }

    private static String simpleName(String full) {
        int dot = full.lastIndexOf('.');
        return dot < 0 ? full : full.substring(dot + 1);
    }

    private static void collectStrings(Bytecode.ClassCode cls, List<String> pool, Map<String, Integer> index) {
        for (Bytecode.FieldCode f : cls.fields) {
            addPool(f.type.persist(), pool, index);
        }
        for (Bytecode.FieldCode f : cls.staticFields) {
            addPool(f.type.persist(), pool, index);
        }
        for (Bytecode.MethodCode m : cls.methods.values()) collectMethodStrings(m, pool, index);
        if (cls.constructor != null) collectMethodStrings(cls.constructor, pool, index);
        if (cls.staticInitializer != null) collectMethodStrings(cls.staticInitializer, pool, index);
    }

    private static void collectMethodStrings(Bytecode.MethodCode m, List<String> pool, Map<String, Integer> index) {
        for (ZType t : m.paramTypes) addPool(t.persist(), pool, index);
        addPool(m.returnType.persist(), pool, index);
        for (Bytecode.Instr ins : m.code) {
            if (ins.a instanceof String) addPool((String) ins.a, pool, index);
            if (ins.b instanceof String) addPool((String) ins.b, pool, index);
            if (ins.a instanceof ZType) addPool(((ZType) ins.a).persist(), pool, index);
        }
        for (Bytecode.ExceptionEntry e : m.handlers) {
            if (e.catchType != null) addPool(e.catchType, pool, index);
        }
    }

    private static void addPool(String value, List<String> pool, Map<String, Integer> index) {
        if (!index.containsKey(value)) {
            index.put(value, pool.size());
            pool.add(value);
        }
    }

    private static void writeMethod(DataOutputStream out, Bytecode.MethodCode m,
                                    Map<String, Integer> poolIndex) throws IOException {
        writeUTF(out, m.name);
        writeUTF(out, m.owner);
        writeUTF(out, m.returnType.persist());
        out.writeBoolean(m.isStatic);
        out.writeBoolean(m.isFinal);
        out.writeInt(m.paramTypes.size());
        for (int i = 0; i < m.paramTypes.size(); i++) {
            writeUTF(out, m.params.get(i));
            writeUTF(out, m.paramTypes.get(i).persist());
        }
        out.writeInt(m.code.size());
        for (Bytecode.Instr ins : m.code) {
            out.writeShort(ins.op.ordinal());
            writeOperand(out, ins.a, poolIndex);
            writeOperand(out, ins.b, poolIndex);
        }
        out.writeInt(m.handlers.size());
        for (Bytecode.ExceptionEntry e : m.handlers) {
            out.writeInt(e.from);
            out.writeInt(e.to);
            out.writeInt(e.target);
            if (e.catchType == null) out.writeInt(-1);
            else out.writeInt(poolIndex.get(e.catchType));
        }
    }

    private static Bytecode.MethodCode readMethod(DataInputStream in, List<String> pool,
                                                  int version) throws IOException {
        Bytecode.MethodCode m = new Bytecode.MethodCode(readUTF(in));
        m.owner = readUTF(in);
        m.returnType = ZType.parse(readUTF(in));
        m.isStatic = in.readBoolean();
        m.isFinal = version >= 2 && in.readBoolean();
        int paramCount = in.readInt();
        for (int i = 0; i < paramCount; i++) {
            m.params.add(readUTF(in));
            m.paramTypes.add(ZType.parse(readUTF(in)));
        }
        int codeSize = in.readInt();
        for (int i = 0; i < codeSize; i++) {
            int ordinal = in.readShort();
            if (ordinal < 0 || ordinal >= Bytecode.Op.values().length) throw new IOException("非法操作码: " + ordinal);
            Bytecode.Op op = Bytecode.Op.values()[ordinal];
            Object a = readOperand(in, pool);
            Object b = readOperand(in, pool);
            m.code.add(new Bytecode.Instr(op, a, b));
        }
        int handlerCount = in.readInt();
        for (int i = 0; i < handlerCount; i++) {
            Bytecode.ExceptionEntry e = new Bytecode.ExceptionEntry();
            e.from = in.readInt();
            e.to = in.readInt();
            e.target = in.readInt();
            int catchIndex = in.readInt();
            e.catchType = catchIndex < 0 ? null : poolText(pool, catchIndex);
            m.handlers.add(e);
        }
        return m;
    }

    private static void writeOperand(DataOutputStream out, Object value,
                                     Map<String, Integer> poolIndex) throws IOException {
        if (value == null) { out.writeByte(TAG_NULL); return; }
        if (value instanceof Integer) { out.writeByte(TAG_INT); out.writeInt((Integer) value); return; }
        if (value instanceof Long) { out.writeByte(TAG_LONG); out.writeLong((Long) value); return; }
        if (value instanceof Float) { out.writeByte(TAG_FLOAT); out.writeFloat((Float) value); return; }
        if (value instanceof Double) { out.writeByte(TAG_DOUBLE); out.writeDouble((Double) value); return; }
        if (value instanceof Boolean) { out.writeByte(TAG_BOOL); out.writeBoolean((Boolean) value); return; }
        if (value instanceof Character) { out.writeByte(TAG_CHAR); out.writeChar((Character) value); return; }
        if (value instanceof String) {
            out.writeByte(TAG_STRING);
            out.writeInt(poolIndex.get(value));
            return;
        }
        if (value instanceof ZType) {
            out.writeByte(TAG_TYPE);
            out.writeInt(poolIndex.get(((ZType) value).persist()));
            return;
        }
        if (value instanceof Bytecode.Label) {
            out.writeByte(TAG_LABEL);
            out.writeInt(((Bytecode.Label) value).target);
            return;
        }
        throw new IOException("不支持的字节码操作数: " + value.getClass());
    }

    private static Object readOperand(DataInputStream in, List<String> pool) throws IOException {
        int tag = in.readByte();
        switch (tag) {
            case TAG_NULL: return null;
            case TAG_INT: return in.readInt();
            case TAG_LONG: return in.readLong();
            case TAG_FLOAT: return in.readFloat();
            case TAG_DOUBLE: return in.readDouble();
            case TAG_BOOL: return in.readBoolean();
            case TAG_CHAR: return in.readChar();
            case TAG_STRING: return poolText(pool, in.readInt());
            case TAG_TYPE: return ZType.parse(poolText(pool, in.readInt()));
            case TAG_LABEL: {
                Bytecode.Label label = new Bytecode.Label();
                label.target = in.readInt();
                return label;
            }
            default: throw new IOException("未知操作数标签: " + tag);
        }
    }

    private static String poolText(List<String> pool, int index) throws IOException {
        if (index < 0 || index >= pool.size()) throw new IOException("常量池索引越界: " + index);
        return pool.get(index);
    }

    private static void writeUTF(DataOutputStream out, String value) throws IOException {
        byte[] data = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(data.length);
        out.write(data);
    }

    private static String readUTF(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > 1 << 24) throw new IOException("非法字符串长度: " + length);
        byte[] data = new byte[length];
        in.readFully(data);
        return new String(data, StandardCharsets.UTF_8);
    }

    /** 兼容入口：把签名转换后的类声明按 Sema 规则校验（供工具链调用）。 */
    public static void checkSignatures(List<Ast.ClassDecl> signatures) {
        for (Ast.ClassDecl c : signatures) {
            if (c.fields == null || c.methods == null) {
                throw new IllegalArgumentException("类签名不完整: " + c.qualifiedName());
            }
        }
    }
}
