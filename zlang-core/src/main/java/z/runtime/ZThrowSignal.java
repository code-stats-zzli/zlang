package z.runtime;

/** Z 语言 throw 语句在宿主侧的载体，携带用户抛出的异常值对象。 */
public final class ZThrowSignal extends RuntimeException {
    public final Object payload;

    public ZThrowSignal(Object payload) {
        super(null, null, false, false);
        this.payload = payload;
    }
}
