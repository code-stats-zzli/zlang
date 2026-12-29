package j8shop;

/** 多类导入示例：折扣规则（静态方法，可被 SQL FROM SOURCE 无损替换）。 */
public class ShopRule {
    public static String currency() {
        return "CNY";
    }

    public static int discount(int subtotal, int level) {
        if (level <= 0) {
            return 0;
        } else if (level == 1) {
            return subtotal / 20;
        } else if (level == 2) {
            return subtotal / 10;
        }
        return subtotal * 15 / 100;
    }
}
