package z.compiler.codegen;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 常量池构建器：索引从 1 开始，0 保留。相同条目自动去重。
 * 条目格式见 spec/zbc-format.md。
 */
public final class ConstantPool {
    public static final int TAG_UTF8 = 1;
    public static final int TAG_INT = 2;
    public static final int TAG_CLASS = 3;
    public static final int TAG_FIELDREF = 4;
    public static final int TAG_METHODREF = 5;
    public static final int TAG_FUNCREF = 6;

    private final List<byte[]> entries = new ArrayList<>();
    private final Map<String, Integer> interned = new HashMap<>();

    public ConstantPool() {
        entries.add(new byte[0]); // index 0 保留
    }

    public int utf8(String value) {
        String key = "1:" + value;
        Integer old = interned.get(key);
        if (old != null) return old;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(bos);
            byte[] data = value.getBytes(StandardCharsets.UTF_8);
            dos.writeByte(TAG_UTF8);
            dos.writeShort(data.length);
            dos.write(data);
            dos.flush();
            return add(key, bos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public int intConst(int value) {
        String key = "2:" + value;
        Integer old = interned.get(key);
        if (old != null) return old;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(bos);
            dos.writeByte(TAG_INT);
            dos.writeInt(value);
            dos.flush();
            return add(key, bos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public int clazz(String className) {
        String key = "3:" + className;
        Integer old = interned.get(key);
        if (old != null) return old;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(bos);
            dos.writeByte(TAG_CLASS);
            dos.writeShort(utf8(className));
            dos.flush();
            return add(key, bos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public int fieldRef(String className, String fieldName, String typeName) {
        String key = "4:" + className + "." + fieldName + ":" + typeName;
        Integer old = interned.get(key);
        if (old != null) return old;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(bos);
            dos.writeByte(TAG_FIELDREF);
            dos.writeShort(clazz(className));
            dos.writeShort(utf8(fieldName));
            dos.writeShort(utf8(typeName));
            dos.flush();
            return add(key, bos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public int methodRef(String className, String methodName, String retType, List<String> paramTypes) {
        StringBuilder kb = new StringBuilder("5:").append(className).append('.').append(methodName)
                .append(':').append(retType).append('(');
        for (String p : paramTypes) kb.append(p).append(',');
        String key = kb.toString();
        Integer old = interned.get(key);
        if (old != null) return old;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(bos);
            dos.writeByte(TAG_METHODREF);
            dos.writeShort(clazz(className));
            dos.writeShort(utf8(methodName));
            dos.writeShort(utf8(retType));
            dos.writeShort(paramTypes.size());
            for (String p : paramTypes) dos.writeShort(utf8(p));
            dos.flush();
            return add(key, bos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public int funcRef(String name, String retType, List<String> paramTypes) {
        StringBuilder kb = new StringBuilder("6:").append(name).append(':').append(retType).append('(');
        for (String p : paramTypes) kb.append(p).append(',');
        String key = kb.toString();
        Integer old = interned.get(key);
        if (old != null) return old;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(bos);
            dos.writeByte(TAG_FUNCREF);
            dos.writeShort(utf8(name));
            dos.writeShort(utf8(retType));
            dos.writeShort(paramTypes.size());
            for (String p : paramTypes) dos.writeShort(utf8(p));
            dos.flush();
            return add(key, bos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 写入时的 constant_pool_count（含保留的 0 号槽）。 */
    public int count() {
        return entries.size();
    }

    public void write(DataOutputStream out) throws IOException {
        for (int i = 1; i < entries.size(); i++) {
            out.write(entries.get(i));
        }
    }

    private int add(String key, byte[] bytes) {
        int index = entries.size();
        entries.add(bytes);
        interned.put(key, index);
        return index;
    }
}
