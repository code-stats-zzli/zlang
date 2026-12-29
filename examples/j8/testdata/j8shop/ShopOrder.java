package j8shop;

/** 多类导入示例：订单持有商品数组，并调用折扣规则。 */
public class ShopOrder {
    private ShopItem[] items;
    private int level;

    public ShopOrder(ShopItem[] items, int level) {
        this.items = items;
        this.level = level;
    }

    public int subtotal() {
        int s = 0;
        for (int i = 0; i < this.items.length; i++) {
            s += this.items[i].amount();
        }
        return s;
    }

    public int discount() {
        return ShopRule.discount(this.subtotal(), this.level);
    }

    public int total() {
        return this.subtotal() - this.discount();
    }
}
