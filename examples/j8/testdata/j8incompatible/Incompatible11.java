package j8incompatible;

/** 不兼容示例：用 Java 11+ 编译（major=55），高于 TSL-J8 支持的 Java 8 及以下（major ≤ 52）。 */
public class Incompatible11 {
    public static void main(String[] args) {
        System.out.println("JAVA11:" + java.lang.Runtime.version());
    }
}
