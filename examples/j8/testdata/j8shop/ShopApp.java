package j8shop;

/** 多类导入示例：jar 主入口。 */
public class ShopApp {
    public static String summary(int level) {
        return "SHOP[" + level + "] " + ShopService.receipt(level);
    }

    public static void main(String[] args) {
        System.out.println(summary(2));
    }
}
