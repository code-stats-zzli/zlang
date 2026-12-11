package z.db.common;

/** zdb 的统一运行时异常。JDBC 层会把它包装成 SQLException。 */
public class ZdbException extends RuntimeException {
    public ZdbException(String message) {
        super(message);
    }

    public ZdbException(String message, Throwable cause) {
        super(message, cause);
    }
}
