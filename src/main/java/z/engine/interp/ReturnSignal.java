package z.engine.interp;

/** 解释器内部的非局部返回信号。 */
final class ReturnSignal extends RuntimeException {
    final Object value;

    ReturnSignal(Object value) {
        super(null, null, false, false);
        this.value = value;
    }
}
