package j8demo;

/** TSL-J8 P3 覆盖测试：try/catch、数组、增强 for、extern 降级与字符串拼接。 */
public class J8Coverage {
    public static int safeAbs(int x) {
        try {
            if (x == -2147483648) throw new IllegalArgumentException("min");
            return Math.abs(x);
        } catch (IllegalArgumentException e) {
            return -1;
        }
    }

    public static int sumArray(int[] a) {
        int s = 0;
        for (int v : a) s += v;
        return s;
    }

    public static void main(String[] args) {
        int[] a = new int[]{1, 2, 3};
        System.out.println("abs:" + safeAbs(-7) + ",catch:" + safeAbs(-2147483648)
                + ",sum:" + sumArray(a));
    }
}
