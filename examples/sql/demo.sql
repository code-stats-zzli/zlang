-- Z2 SQL 实时数据平面演示
-- 运行： java -cp target/z.jar z.sql.Main --dir .zrun --file examples/sql/demo.sql

-- 1) 创建一个类（schema 即数据）
CREATE CLASS Counter (value int DEFAULT 0, step int DEFAULT 1);

-- 2) 插入两个对象
INSERT INTO Counter (value, step) VALUES (10, 2) RETURN OID;
INSERT INTO Counter (value, step) VALUES (100, 5) RETURN OID;

-- 3) 查询：条件过滤与排序
SELECT OID, value, step FROM Counter WHERE value >= 50;

-- 4) 修改对象（SQL 层 checked 转换，溢出会回滚）
UPDATE Counter SET value = 999 WHERE OID = @1;
SELECT OID, value FROM Counter;

-- 5) 运行中改 schema：加字段，老对象自动填默认值
ALTER CLASS Counter ADD FIELD tag char DEFAULT 'A';
SELECT OID, tag FROM Counter;

-- 6) 事务：回滚不留痕，提交才落盘
BEGIN;
INSERT INTO Counter (value, step) VALUES (1, 1);
ROLLBACK;
SELECT OID FROM Counter;

BEGIN;
INSERT INTO Counter (value, step) VALUES (2, 1);
COMMIT;
SELECT OID, value FROM Counter;

-- 7) 状态与命令历史
SHOW CLASSES;
SHOW STATUS;
SHOW COMMANDS;
