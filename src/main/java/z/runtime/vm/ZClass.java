package z.runtime.vm;

import z.runtime.classfile.ClassFile;
import z.runtime.classfile.FieldInfo;
import z.runtime.classfile.MethodInfo;

import java.util.LinkedHashMap;
import java.util.Map;

/** 方法区中的运行时类元数据：字段布局、方法表、静态字段区。 */
public final class ZClass {
    public final String name;
    public final FieldInfo[] fields;
    public final Map<String, Integer> fieldIndex = new LinkedHashMap<>();
    public final Map<String, MethodInfo> methods = new LinkedHashMap<>();
    public final Object[] staticFields;

    public ZClass(ClassFile.ClassInfo ci) {
        this.name = ci.name;
        this.fields = ci.fields.toArray(new FieldInfo[0]);
        for (int i = 0; i < fields.length; i++) {
            fieldIndex.put(fields[i].name, i);
        }
        for (MethodInfo m : ci.methods) {
            methods.put(m.name, m);
        }
        this.staticFields = new Object[fields.length];
        for (int i = 0; i < fields.length; i++) {
            staticFields[i] = defaultValue(fields[i].type);
        }
    }

    /** int/bool 零值为 Integer(0)，引用零值用 null 表示。 */
    public static Object defaultValue(String type) {
        return ("int".equals(type) || "bool".equals(type)) ? Integer.valueOf(0) : null;
    }

    public Object defaultFieldValue(int offset) {
        return defaultValue(fields[offset].type);
    }

    public boolean isReferenceField(int offset) {
        String t = fields[offset].type;
        return !"int".equals(t) && !"bool".equals(t);
    }

    public int fieldOffset(String fieldName) {
        Integer index = fieldIndex.get(fieldName);
        if (index == null) {
            throw new RuntimeException("类 " + name + " 没有字段 " + fieldName);
        }
        return index;
    }

    public MethodInfo method(String methodName) {
        MethodInfo m = methods.get(methodName);
        if (m == null) {
            throw new RuntimeException("类 " + name + " 没有方法 " + methodName);
        }
        return m;
    }

    public int fieldCount() {
        return fields.length;
    }

    @Override
    public String toString() {
        return "class " + name + " [" + fields.length + " fields, " + methods.size() + " methods]";
    }
}
