-- 内嵌运行时启动 SQL：固定 Greeter 作为 @1 演示对象（SQL 改类后同一对象立即执行新方法）
CREATE OR REPLACE CLASS Greeter (version int DEFAULT 1);
ALTER CLASS Greeter ADD METHOD hello AS $$public String hello(String name) { return "v" + this.version + ": hello " + name; }$$;

-- 多类持有结构示例：OrderService → OrderRepository / PricingEngine → OrderStore → OrderItem → Money
-- 用 FROM SOURCE 整体定义类与方法，重复执行（持久化重开）保持幂等；全部方法体经 Parser + Sema 校验
CREATE OR REPLACE CLASS Money FROM SOURCE $$public class Money {
  public long cents;
}$$;
CREATE OR REPLACE CLASS OrderItem FROM SOURCE $$public class OrderItem {
  public Money price;
  public char sku;
}$$;
CREATE OR REPLACE CLASS OrderStore FROM SOURCE $$public class OrderStore {
  public int capacity;
  public void put(OrderItem item) { this.capacity = this.capacity + 1; }
}$$;
CREATE OR REPLACE CLASS OrderRepository FROM SOURCE $$public class OrderRepository {
  public OrderStore store;
  public void save(OrderItem item) { this.store.put(item); }
}$$;
CREATE OR REPLACE CLASS PricingEngine FROM SOURCE $$public class PricingEngine {
  public int rate;
}$$;
CREATE OR REPLACE CLASS OrderService FROM SOURCE $$public class OrderService {
  public OrderRepository repository;
  public PricingEngine pricing;
  public OrderItem submit(int qty) {
    OrderItem item = new OrderItem(new Money(0), 'A');
    this.repository.save(item);
    return item;
  }
}$$;
