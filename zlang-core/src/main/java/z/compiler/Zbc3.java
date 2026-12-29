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
    public static final int VERSION = 10;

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
    private static final int TAG_BYTE = 11;
    private static final int TAG_SHORT = 12;
    private static final int TAG_LIST = 13;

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
        out.writeBoolean(cls.isAnnotation);
        writeAnnotations(out, cls.annotations, poolIndex);
        out.writeInt(cls.annotationDefaults.size());
        for (Map.Entry<String, Object> d : cls.annotationDefaults.entrySet()) {
            out.writeInt(poolIndex.get(d.getKey()));
            writeOperand(out, d.getValue(), poolIndex);
        }
        out.writeBoolean(cls.isAbstract);
        out.writeInt(cls.interfaces.size());
        for (String iface : cls.interfaces) writeUTF(out, iface);
        out.writeBoolean(cls.superClass != null);
        if (cls.superClass != null) writeUTF(out, cls.superClass);
        out.writeInt(cls.typeParams.size());
        for (String param : cls.typeParams) writeUTF(out, param);
        out.writeInt(cls.typeBounds.size());
        for (Map.Entry<String, ZType> bound : cls.typeBounds.entrySet()) {
            writeUTF(out, bound.getKey());
            writeUTF(out, bound.getValue().persist());
        }

        out.writeInt(cls.fields.size());
        for (Bytecode.FieldCode field : cls.fields) {
            writeUTF(out, field.name);
            writeUTF(out, field.type.persist());
            writeAnnotations(out, field.annotations, poolIndex);
        }
        out.writeInt(cls.staticFields.size());
        for (Bytecode.FieldCode field : cls.staticFields) {
            writeUTF(out, field.name);
            writeUTF(out, field.type.persist());
            writeAnnotations(out, field.annotations, poolIndex);
        }

        out.writeInt(cls.methods.size());
        for (Map.Entry<String, Bytecode.MethodCode> entry : cls.methods.entrySet()) {
            writeUTF(out, entry.getKey());
            writeMethod(out, entry.getValue(), poolIndex);
        }
        out.writeInt(cls.constructors.size());
        for (Bytecode.MethodCode ctor : cls.constructors) writeMethod(out, ctor, poolIndex);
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
        if (version >= 4) {
            cls.isFinal = in.readBoolean();
            cls.isAnnotation = in.readBoolean();
            cls.annotations.putAll(readAnnotations(in, pool));
            int defaultCount = in.readInt();
            for (int i = 0; i < defaultCount; i++) {
                String key = poolText(pool, in.readInt());
                cls.annotationDefaults.put(key, readOperand(in, pool));
            }
            if (version >= 5) cls.isAbstract = in.readBoolean();
        }
        int ifaceCount = in.readInt();
        for (int i = 0; i < ifaceCount; i++) cls.interfaces.add(readUTF(in));
        if (version >= 3 && in.readBoolean()) cls.superClass = readUTF(in);
        int typeParamCount = in.readInt();
        for (int i = 0; i < typeParamCount; i++) cls.typeParams.add(readUTF(in));
        if (version >= 6) {
            int boundCount = in.readInt();
            for (int i = 0; i < boundCount; i++) {
                String name = readUTF(in);
                cls.typeBounds.put(name, ZType.parse(readUTF(in)));
            }
        }

        int fieldCount = in.readInt();
        for (int i = 0; i < fieldCount; i++) {
            String name = readUTF(in);
            ZType type = ZType.parse(readUTF(in));
            Bytecode.FieldCode fc = new Bytecode.FieldCode(name, type);
            if (version >= 4) fc.annotations.putAll(readAnnotations(in, pool));
            cls.fields.add(fc);
        }
        if (version >= 2) {
            int staticFieldCount = in.readInt();
            for (int i = 0; i < staticFieldCount; i++) {
                String name = readUTF(in);
                ZType type = ZType.parse(readUTF(in));
                Bytecode.FieldCode fc = new Bytecode.FieldCode(name, type);
                if (version >= 4) fc.annotations.putAll(readAnnotations(in, pool));
                cls.staticFields.add(fc);
            }
        }

        int methodCount = in.readInt();
        for (int i = 0; i < methodCount; i++) {
            String key = readUTF(in);
            cls.methods.put(key, readMethod(in, pool, version));
        }
        if (version >= 5) {
            int ctorCount = in.readInt();
            for (int i = 0; i < ctorCount; i++) {
                Bytecode.MethodCode c = readMethod(in, pool, version);
                cls.constructors.add(c);
                if (cls.constructor == null) cls.constructor = c;
            }
        } else if (in.readBoolean()) {
            cls.constructor = readMethod(in, pool, version);
            cls.constructors.add(cls.constructor);
        }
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
            fields.add(new Ast.FieldDecl(f.name, f.type, null, false, false, false,
                    signatureAnnotations(f.annotations)));
        }
        for (Bytecode.FieldCode f : cls.staticFields) {
            fields.add(new Ast.FieldDecl(f.name, f.type, null, false, true, false,
                    signatureAnnotations(f.annotations)));
        }
        List<Ast.MethodDecl> methods = new ArrayList<>();
        for (Bytecode.MethodCode m : cls.methods.values()) {
            if ("<clinit>".equals(m.name)) continue;
            List<Ast.Param> params = new ArrayList<>();
            for (int i = 0; i < m.paramTypes.size(); i++) {
                // 优先用未擦除的泛型签名（含类型变量 T），否则回退擦除类型。
                ZType pt = i < m.genericParamTypes.size() ? m.genericParamTypes.get(i) : m.paramTypes.get(i);
                params.add(new Ast.Param(m.params.get(i), pt));
            }
            ZType rt = m.genericReturnType != null ? m.genericReturnType : m.returnType;
            Ast.Expr defaultExpr = cls.annotationDefaults.containsKey(m.name)
                    ? signatureValue(cls.annotationDefaults.get(m.name)) : null;
            Ast.MethodDecl md = new Ast.MethodDecl(m.name, rt, params, null,
                    m.isStatic, false, null, false, null, new ArrayList<String>(m.throwsTypes), m.isFinal,
                    m.isAbstract, signatureAnnotations(m.annotations), defaultExpr,
                    m.typeParams, m.typeBounds);
            md.isDefault = m.isDefault;
            methods.add(md);
        }
        List<Ast.ConstructorDecl> constructors = new ArrayList<>();
        for (Bytecode.MethodCode c : cls.constructors) {
            List<Ast.Param> params = new ArrayList<>();
            for (int i = 0; i < c.paramTypes.size(); i++) {
                params.add(new Ast.Param(c.params.get(i), c.paramTypes.get(i)));
            }
            constructors.add(new Ast.ConstructorDecl(params, null, null, new ArrayList<String>(c.throwsTypes)));
        }
        return new Ast.ClassDecl(simpleName(cls.name), cls.name, fields, methods, constructors,
                cls.isInterface, cls.isFinal, cls.isAbstract, cls.superClass, cls.interfaces, cls.typeParams,
                cls.typeBounds, signatureAnnotations(cls.annotations), cls.isAnnotation);
    }

    private static List<Ast.Annotation> signatureAnnotations(Map<String, Map<String, Object>> anns) {
        List<Ast.Annotation> out = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> a : anns.entrySet()) {
            Map<String, Ast.Expr> values = new LinkedHashMap<>();
            for (Map.Entry<String, Object> kv : a.getValue().entrySet()) {
                values.put(kv.getKey(), signatureValue(kv.getValue()));
            }
            out.add(new Ast.Annotation(a.getKey(), values, null));
        }
        return out;
    }

    private static Ast.Expr signatureValue(Object value) {
        Token at = new Token(TokenType.STRING_LIT, String.valueOf(value), value, 0, 0);
        if (value == null) return new Ast.Literal(at, null, ZType.NULL);
        if (value instanceof String) return new Ast.Literal(at, value, ZType.STRING);
        if (value instanceof Integer) return new Ast.Literal(at, value, ZType.INT);
        if (value instanceof Long) return new Ast.Literal(at, value, ZType.LONG);
        if (value instanceof Float) return new Ast.Literal(at, value, ZType.FLOAT);
        if (value instanceof Double) return new Ast.Literal(at, value, ZType.DOUBLE);
        if (value instanceof Boolean) return new Ast.Literal(at, value, ZType.BOOLEAN);
        if (value instanceof Character) return new Ast.Literal(at, value, ZType.CHAR);
        if (value instanceof Object[]) {
            List<Ast.Expr> items = new ArrayList<>();
            for (Object item : (Object[]) value) items.add(signatureValue(item));
            return new Ast.ArrayInit(at, ZType.STRING, items);
        }
        return new Ast.Literal(at, String.valueOf(value), ZType.STRING);
    }

    private static String simpleName(String full) {
        int dot = full.lastIndexOf('.');
        return dot < 0 ? full : full.substring(dot + 1);
    }

    private static void collectStrings(Bytecode.ClassCode cls, List<String> pool, Map<String, Integer> index) {
        collectAnnotationStrings(cls.annotations, pool, index);
        for (Map.Entry<String, Object> d : cls.annotationDefaults.entrySet()) {
            addPool(d.getKey(), pool, index);
            collectOperandStrings(d.getValue(), pool, index);
        }
        for (Bytecode.FieldCode f : cls.fields) {
            addPool(f.type.persist(), pool, index);
            collectAnnotationStrings(f.annotations, pool, index);
        }
        for (Bytecode.FieldCode f : cls.staticFields) {
            addPool(f.type.persist(), pool, index);
            collectAnnotationStrings(f.annotations, pool, index);
        }
        for (Bytecode.MethodCode m : cls.methods.values()) collectMethodStrings(m, pool, index);
        for (Bytecode.MethodCode c : cls.constructors) collectMethodStrings(c, pool, index);
        if (cls.staticInitializer != null) collectMethodStrings(cls.staticInitializer, pool, index);
    }

    private static void collectAnnotationStrings(Map<String, Map<String, Object>> anns,
                                                 List<String> pool, Map<String, Integer> index) {
        for (Map.Entry<String, Map<String, Object>> a : anns.entrySet()) {
            addPool(a.getKey(), pool, index);
            for (Map.Entry<String, Object> kv : a.getValue().entrySet()) {
                addPool(kv.getKey(), pool, index);
                collectOperandStrings(kv.getValue(), pool, index);
            }
        }
    }

    private static void collectOperandStrings(Object value, List<String> pool, Map<String, Integer> index) {
        if (value instanceof String) addPool((String) value, pool, index);
        else if (value instanceof Object[]) {
            for (Object item : (Object[]) value) collectOperandStrings(item, pool, index);
        }
    }

    private static void collectMethodStrings(Bytecode.MethodCode m, List<String> pool, Map<String, Integer> index) {
        collectAnnotationStrings(m.annotations, pool, index);
        for (Map<String, Map<String, Object>> pa : m.parameterAnnotations.values()) {
            collectAnnotationStrings(pa, pool, index);
        }
        for (Map.Entry<String, ZType> e : m.localTypes.entrySet()) {
            addPool(e.getKey(), pool, index);
            addPool(e.getValue().persist(), pool, index);
        }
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
        out.writeInt(m.typeParams.size());
        for (String param : m.typeParams) writeUTF(out, param);
        out.writeInt(m.typeBounds.size());
        for (Map.Entry<String, ZType> bound : m.typeBounds.entrySet()) {
            writeUTF(out, bound.getKey());
            writeUTF(out, bound.getValue().persist());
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
        writeAnnotations(out, m.annotations, poolIndex);
        out.writeInt(m.localTypes.size());
        for (Map.Entry<String, ZType> e : m.localTypes.entrySet()) {
            out.writeInt(poolIndex.get(e.getKey()));
            out.writeInt(poolIndex.get(e.getValue().persist()));
        }
        out.writeBoolean(m.isAbstract);
        // v7：持久化未擦除的泛型签名（含类型变量 T），供无源码符号表还原。
        boolean hasGeneric = m.genericReturnType != null || !m.genericParamTypes.isEmpty();
        out.writeBoolean(hasGeneric);
        if (hasGeneric) {
            writeUTF(out, m.genericReturnType.persist());
            out.writeInt(m.genericParamTypes.size());
            for (ZType t : m.genericParamTypes) writeUTF(out, t.persist());
        }
        // v8：接口 default 方法标记
        out.writeBoolean(m.isDefault);
        // v9：声明抛出的受检异常类型
        out.writeInt(m.throwsTypes.size());
        for (String thrown : m.throwsTypes) writeUTF(out, thrown);
        // v10：形参注解（下标 -> 注解名 -> 元素值）
        out.writeInt(m.parameterAnnotations.size());
        for (Map.Entry<String, Map<String, Map<String, Object>>> e : m.parameterAnnotations.entrySet()) {
            writeUTF(out, e.getKey());
            writeAnnotations(out, e.getValue(), poolIndex);
        }
    }

    private static void writeAnnotations(DataOutputStream out,
                                         Map<String, Map<String, Object>> anns,
                                         Map<String, Integer> poolIndex) throws IOException {
        out.writeInt(anns.size());
        for (Map.Entry<String, Map<String, Object>> a : anns.entrySet()) {
            out.writeInt(poolIndex.get(a.getKey()));
            out.writeInt(a.getValue().size());
            for (Map.Entry<String, Object> kv : a.getValue().entrySet()) {
                out.writeInt(poolIndex.get(kv.getKey()));
                writeOperand(out, kv.getValue(), poolIndex);
            }
        }
    }

    private static Map<String, Map<String, Object>> readAnnotations(DataInputStream in,
                                                                     List<String> pool) throws IOException {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        int count = in.readInt();
        for (int i = 0; i < count; i++) {
            String name = poolText(pool, in.readInt());
            Map<String, Object> values = new LinkedHashMap<>();
            int n = in.readInt();
            for (int j = 0; j < n; j++) {
                String key = poolText(pool, in.readInt());
                values.put(key, readOperand(in, pool));
            }
            out.put(name, values);
        }
        return out;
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
        if (version >= 6) {
            int methodTypeParamCount = in.readInt();
            for (int i = 0; i < methodTypeParamCount; i++) m.typeParams.add(readUTF(in));
            int methodBoundCount = in.readInt();
            for (int i = 0; i < methodBoundCount; i++) {
                String name = readUTF(in);
                m.typeBounds.put(name, ZType.parse(readUTF(in)));
            }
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
        if (version >= 4) {
            m.annotations.putAll(readAnnotations(in, pool));
            int localCount = in.readInt();
            for (int i = 0; i < localCount; i++) {
                String name = poolText(pool, in.readInt());
                ZType type = ZType.parse(poolText(pool, in.readInt()));
                m.localTypes.put(name, type);
            }
            if (version >= 5) m.isAbstract = in.readBoolean();
        }
        if (version >= 7 && in.readBoolean()) {
            m.genericReturnType = ZType.parse(readUTF(in));
            int gc = in.readInt();
            for (int i = 0; i < gc; i++) m.genericParamTypes.add(ZType.parse(readUTF(in)));
        }
        if (version >= 8) m.isDefault = in.readBoolean();
        if (version >= 9) {
            int tc = in.readInt();
            for (int i = 0; i < tc; i++) m.throwsTypes.add(readUTF(in));
        }
        if (version >= 10) {
            int pc = in.readInt();
            for (int i = 0; i < pc; i++) {
                String index = readUTF(in);
                m.parameterAnnotations.put(index, readAnnotations(in, pool));
            }
        }
        return m;
    }

    private static void writeOperand(DataOutputStream out, Object value,
                                     Map<String, Integer> poolIndex) throws IOException {
        if (value == null) { out.writeByte(TAG_NULL); return; }
        if (value instanceof Byte) { out.writeByte(TAG_BYTE); out.writeByte((Byte) value); return; }
        if (value instanceof Short) { out.writeByte(TAG_SHORT); out.writeShort((Short) value); return; }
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
        if (value instanceof Object[]) {
            out.writeByte(TAG_ARRAY);
            Object[] items = (Object[]) value;
            out.writeInt(items.length);
            for (Object item : items) writeOperand(out, item, poolIndex);
            return;
        }
        if (value instanceof List<?>) {
            out.writeByte(TAG_LIST);
            List<?> items = (List<?>) value;
            out.writeInt(items.size());
            for (Object item : items) writeOperand(out, item, poolIndex);
            return;
        }
        throw new IOException("不支持的字节码操作数: " + value.getClass());
    }

    private static Object readOperand(DataInputStream in, List<String> pool) throws IOException {
        int tag = in.readByte();
        switch (tag) {
            case TAG_NULL: return null;
            case TAG_BYTE: return in.readByte();
            case TAG_SHORT: return in.readShort();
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
            case TAG_ARRAY: {
                int length = in.readInt();
                Object[] items = new Object[length];
                for (int i = 0; i < length; i++) items[i] = readOperand(in, pool);
                return items;
            }
            case TAG_LIST: {
                int length = in.readInt();
                List<Object> items = new ArrayList<>(length);
                for (int i = 0; i < length; i++) items.add(readOperand(in, pool));
                return items;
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
