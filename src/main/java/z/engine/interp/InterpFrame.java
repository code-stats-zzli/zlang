package z.engine.interp;

/** 源码解释器的栈帧：与字节码帧共享相同的 slot 编号规则。 */
public final class InterpFrame {
    public final String methodName;
    public final Object[] locals;

    public InterpFrame(String methodName, int maxLocals, boolean isMethod, Object[] args) {
        this.methodName = methodName;
        this.locals = new Object[Math.max(1, maxLocals)];
        // int/bool 的零值在源码模式下用 Integer(0)，引用默认 null。
        for (int i = 0; i < locals.length; i++) {
            locals[i] = Integer.valueOf(0);
        }
        int from = isMethod ? 1 : 0;
        if (isMethod && args.length > 0) {
            locals[0] = args[0];
        }
        for (int i = 0; i < args.length - from; i++) {
            locals[from + i] = args[from + i];
        }
    }
}
