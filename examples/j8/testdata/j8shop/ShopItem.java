package j8shop;

/** 多类导入示例：商品条目。 */
public class ShopItem {
    private String name;
    private int price;
    private int qty;

    public ShopItem(String name, int price, int qty) {
        this.name = name;
        this.price = price;
        this.qty = qty;
    }

    public int amount() {
        return this.price * this.qty;
    }

    public String label() {
        return this.name + ":" + this.amount();
    }
}
