-- FROM SOURCE：直接用 Z 源码定义类并注册进 SQL Catalog
-- 运行：java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar --sql --dir .zrun-from-source --fresh --file examples/cookbook/sql-from-source.sql

CREATE OR REPLACE CLASS Point FROM SOURCE $$public class Point {
  public int x;
  public int y;
  public Point(int x, int y) {
    this.x = x;
    this.y = y;
  }
  public int sum() { return this.x + this.y; }
}$$;

INSERT INTO Point (x, y) VALUES (3, 4) RETURN OID;
CALL @1.sum();
SELECT OID, x, y FROM Point;
DESCRIBE CLASS Point;
