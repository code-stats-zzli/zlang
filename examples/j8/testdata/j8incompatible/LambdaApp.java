package j8incompatible;

/** 不兼容示例：Java 8 字节码中的 lambda 会生成 invokedynamic，TSL-J8 暂不支持。 */
public class LambdaApp {
    public static int apply(int n) {
        java.util.function.IntUnaryOperator op = x -> x * 3 + 1;
        return op.applyAsInt(n);
    }

    public static void main(String[] args) {
        System.out.println("LAMBDA:" + apply(7));
    }
}
