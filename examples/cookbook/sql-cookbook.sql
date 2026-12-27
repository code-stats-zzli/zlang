-- Z2 SQL 操作完整示例（v0.9.1-beta）
-- 运行：java -jar zlang-core/target/dev.zlang-zlang-core-0.9.1-beta.jar --sql --dir .zrun-cookbook --fresh --file examples/cookbook/sql-cookbook.sql

-- 1) 建类（DDL：version=1，写 WAL）
CREATE CLASS Book (title char DEFAULT 'A', pages int DEFAULT 100, price int DEFAULT 10);
CREATE CLASS Member (name char DEFAULT 'M', age int DEFAULT 20, points int DEFAULT 0);
SHOW CLASSES;

-- 2) 插入对象与查询（DML）
INSERT INTO Book (title, pages, price) VALUES ('A', 120, 20) RETURN OID;
INSERT INTO Book (title, pages, price) VALUES ('B', 300, 45) RETURN OID;
INSERT INTO Member (name, age, points) VALUES ('M', 28, 0) RETURN OID;
SELECT OID, title, pages, price FROM Book;
SELECT OID, pages, price FROM Book WHERE pages >= 200 AND price > 30;
SELECT OID, title FROM Book WHERE OID = @1 OR price > 40;

-- 3) 更新对象字段
UPDATE Book SET price = 25 WHERE OID = @1;
SELECT OID, title, price FROM Book;

-- 4) 运行中修改 schema：加字段 / 改字段类型（checked 转换）/ 删字段
ALTER CLASS Book ADD FIELD tag char DEFAULT 'N';
SELECT OID, tag FROM Book;
ALTER CLASS Book MODIFY FIELD pages FROM int TO long;
DESCRIBE CLASS Book;
ALTER CLASS Book DROP FIELD tag;
SELECT OID, pages FROM Book;

-- 5) 运行中改方法体（$$ 美元块原样嵌入 Z 源码）+ 调用
ALTER CLASS Book ADD METHOD discount AS $$public int discount(int off) {
  this.price = this.price - off;
  return this.price;
}$$;
CALL @1.discount(5);
SELECT OID, price FROM Book;

ALTER CLASS Book REPLACE METHOD discount AS $$public int discount(int off) {
  this.price = this.price - off * 2;
  return this.price;
}$$;
CALL @1.discount(5);
RUN CLASS Book CALL discount(1);
SELECT OID, price FROM Book;

-- 6) 直接运行一段 Z 程序（共享同一对象堆，不写 WAL）
RUN SOURCE $$public static void main() {
  int sum = 0;
  for (int i = 1; i <= 3; i++) {
    sum = sum + i;
  }
  print("RUN SOURCE sum=" + sum);
}$$;

-- 7) 严格语义事务：回滚不留痕，提交才落盘
BEGIN;
ALTER CLASS Book ADD FIELD bonus int DEFAULT 3;
UPDATE Book SET price = 999 WHERE OID = @2;
ROLLBACK;
DESCRIBE CLASS Book;
SELECT OID, price FROM Book;

BEGIN;
ALTER CLASS Book ADD FIELD bonus int DEFAULT 3;
UPDATE Book SET price = 50 WHERE OID = @2;
COMMIT;
SELECT OID, price, bonus FROM Book;
CHECKPOINT;

-- 8) 删对象 / 删方法 / 删类
DELETE FROM Book WHERE OID = @1;
SELECT OID, price FROM Book;
ALTER CLASS Book DROP METHOD discount;
DESCRIBE CLASS Book;
DROP CLASS Book;
SHOW CLASSES;

-- 9) 元数据与命令日志
SHOW STATUS;
SHOW COMMANDS;
EXIT;
