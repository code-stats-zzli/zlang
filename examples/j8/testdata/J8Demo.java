package j8demo;

/** TSL-J8 Java 8 test sample: plain syntax, no external dependency. */
public class J8Demo {
    private int base;
    public static String tag = "J8";

    public J8Demo(int base) {
        this.base = base;
    }

    public int sumTo(int n) {
        int s = 0;
        for (int i = 1; i <= n; i++) {
            if (i % 2 == 0) s += i;
        }
        return s + base;
    }

    public static String describe(int n) {
        J8Demo d = new J8Demo(3);
        return tag + ":" + d.sumTo(n);
    }

    public static void main(String[] args) {
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        System.out.println(describe(n));
    }
}
