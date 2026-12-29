package z.compiler;

import z.lang.ZType;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Bytecode {
    private Bytecode() {}

    public enum Op implements Serializable {
        PUSH_CONST, LOAD, STORE, LOAD_FIELD, STORE_FIELD,
        ADD, SUB, MUL, DIV, REM, NEG, BIT_NOT, BANG,
        EQ, NE, LT, LE, GT, GE,
        BIT_AND, BIT_OR, BIT_XOR, SHL, SHR, USHR,
        JMP, JMP_IF_FALSE, JMP_IF_TRUE,
        CALL, CALL_VIRTUAL, NEW, CONVERT,
        PRINT, POP, DUP, DUP2, SWAP, NOP, RETURN, HALT,
        INSTANCES, LDC_STRING, NEW_ARRAY, ARRAY_LOAD, ARRAY_STORE, ARRAY_LENGTH, ARRAY_INC,
        EXTERN, THROW, RETHROW, CALL_STATIC,
        GET_STATIC, PUT_STATIC,
        CALL_SUPER, INVOKE_SUPER,
        MONITOR_ENTER, MONITOR_EXIT,
        INVOKE_THIS,
        CLOSURE,
        ASSERT
    }

    /** 方法表键：方法名 + 参数类型列表（重载按签名区分，不含返回类型）。 */
    public static String methodKey(String name, List<ZType> paramTypes) {
        StringBuilder sb = new StringBuilder(name).append('(');
        for (int i = 0; i < paramTypes.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(paramTypes.get(i).descriptor());
        }
        return sb.append(')').toString();
    }

    public static final class Instr implements Serializable {
        public final Op op;
        public Object a;
        public Object b;

        public Instr(Op op, Object a, Object b) {
            this.op = op;
            this.a = a;
            this.b = b;
        }

        public static Instr of(Op op) { return new Instr(op, null, null); }
        public static Instr of(Op op, Object a) { return new Instr(op, a, null); }
        public static Instr of(Op op, Object a, Object b) { return new Instr(op, a, b); }
    }

    public static final class Label implements Serializable {
        public int target = -1;
    }

    public static final class FieldCode implements Serializable {
        public final String name;
        public final ZType type;
        /** 注解名 → (元素名 → 常量值)。 */
        public final Map<String, Map<String, Object>> annotations = new LinkedHashMap<>();
        public FieldCode(String name, ZType type) {
            this.name = name;
            this.type = type;
        }
    }

    public static final class ExceptionEntry implements Serializable {
        /** try 起始 pc（含）。 */
        public int from;
        /** try 结束 pc（不含）。 */
        public int to;
        /** catch 或 finally 起始 pc。 */
        public int target;
        /** 捕获类型全名；null 表示 finally。 */
        public String catchType;
    }

    public static final class MethodCode implements Serializable {
        public String owner;
        public final String name;
        public final List<String> params = new ArrayList<>();
        public final List<ZType> paramTypes = new ArrayList<>();
        public ZType returnType = ZType.VOID;
        public boolean isStatic;
        public boolean isFinal;
        public boolean isAbstract;
        public boolean isDefault;
        public final List<Instr> code = new ArrayList<>();
        public final List<ExceptionEntry> handlers = new ArrayList<>();
        public final Map<String, Map<String, Object>> annotations = new LinkedHashMap<>();
        /** 参数注解：参数下标（字符串）→ 注解名 → 元素值。 */
        public final Map<String, Map<String, Map<String, Object>>> parameterAnnotations = new LinkedHashMap<>();
        /** 局部变量声明类型，供运行期隐式装箱/拆箱。 */
        public final Map<String, ZType> localTypes = new LinkedHashMap<>();
        /** 方法级类型参数及其上界（泛型方法）。 */
        public final List<String> typeParams = new ArrayList<>();
        public final Map<String, ZType> typeBounds = new LinkedHashMap<>();
        /** 未擦除的泛型签名类型（含类型变量 T），供无源码符号表还原。 */
        public ZType genericReturnType;
        public final List<ZType> genericParamTypes = new ArrayList<>();
        /** 声明抛出的受检异常类型（全限定名），供跨 .zbc 的受检异常检查。 */
        public final List<String> throwsTypes = new ArrayList<>();

        public MethodCode(String name) { this.name = name; }
    }

    public static final class ClassCode implements Serializable {
        public final String name;
        public final List<FieldCode> fields = new ArrayList<>();
        public final List<FieldCode> staticFields = new ArrayList<>();
        public final Map<String, MethodCode> methods = new LinkedHashMap<>();
        /** 兼容字段：首个构造器；完整重载列表见 constructors。 */
        public MethodCode constructor;
        public final List<MethodCode> constructors = new ArrayList<>();
        public MethodCode staticInitializer;
        public boolean isInterface;
        public boolean isFinal;
        public boolean isAbstract;
        public boolean isAnnotation;
        public String superClass;
        public final List<String> interfaces = new ArrayList<>();
        public final List<String> typeParams = new ArrayList<>();
        public final Map<String, ZType> typeBounds = new LinkedHashMap<>();
        public final Map<String, Map<String, Object>> annotations = new LinkedHashMap<>();
        /** @interface 元素的默认值：元素名 → 常量值。 */
        public final Map<String, Object> annotationDefaults = new LinkedHashMap<>();

        public ClassCode(String name) { this.name = name; }
    }

    public static final class ProgramCode implements Serializable {
        public final Map<String, ClassCode> classes = new LinkedHashMap<>();
        public final Map<String, MethodCode> functions = new LinkedHashMap<>();
    }

    public static byte[] write(ProgramCode program) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ObjectOutputStream out = new ObjectOutputStream(bytes);
            out.writeUTF("ZBC2");
            out.writeObject(program);
            out.flush();
            return bytes.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("写 .zbc2 失败", e);
        }
    }

    public static ProgramCode read(byte[] data) {
        try {
            ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(data));
            String magic = in.readUTF();
            if (!"ZBC2".equals(magic)) throw new IllegalStateException("不是 ZBC2 字节码");
            return (ProgramCode) in.readObject();
        } catch (Exception e) {
            throw new IllegalStateException("读 .zbc2 失败", e);
        }
    }
}
