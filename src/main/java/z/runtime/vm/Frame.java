package z.runtime.vm;

import z.runtime.classfile.MethodInfo;

/** 栈帧：局部变量槽、操作数栈、程序计数器。 */
public final class Frame {
    public final MethodInfo method;
    public int pc = 0;
    public final Object[] locals;
    public final Object[] stack;
    public int sp = 0;

    public Frame(MethodInfo method, Object[] args) {
        this.method = method;
        this.locals = new Object[method.maxLocals];
        int n = Math.min(args.length, locals.length);
        for (int i = 0; i < n; i++) {
            locals[i] = args[i];
        }
        this.stack = new Object[Math.max(1, method.maxStack)];
    }

    public void push(Object value) {
        if (sp >= stack.length) {
            throw new RuntimeException("操作数栈溢出: " + method);
        }
        stack[sp++] = value;
    }

    public Object pop() {
        if (sp <= 0) {
            throw new RuntimeException("操作数栈下溢: " + method);
        }
        Object value = stack[--sp];
        stack[sp] = null;
        return value;
    }
}
