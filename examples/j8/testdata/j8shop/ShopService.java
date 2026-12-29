package j8shop;

/** 多类导入示例：组合商品、订单、折扣规则，输出结构化小票。 */
public class ShopService {
    public static String receipt(int level) {
        ShopItem[] items = new ShopItem[3];
        items[0] = new ShopItem("Keyboard", 120, 1);
        items[1] = new ShopItem("Mouse", 35, 2);
        items[2] = new ShopItem("Cable", 15, 4);
        ShopOrder order = new ShopOrder(items, level);
        return ShopRule.currency() + " SUB:" + order.subtotal()
                + " DIS:" + order.discount() + " TOTAL:" + order.total();
    }

    public static int total(int level) {
        ShopItem[] items = new ShopItem[2];
        items[0] = new ShopItem("Keyboard", 120, 1);
        items[1] = new ShopItem("Mouse", 35, 2);
        ShopOrder order = new ShopOrder(items, level);
        return order.total();
    }
}
