-- zdb 内嵌内存数据库演示
-- 运行：java -cp target/z.jar z.db.ZdbEngineMain --file examples/zdb/demo.sql
-- 说明：zdb 0.1 使用位置式 INSERT，表/列名大小写不敏感，字符串用单引号。

-- 1) 建表：id 是主键，name VARCHAR(20)，age INT，active BOOLEAN
CREATE TABLE user (id INT PRIMARY KEY, name VARCHAR(20), age INT, active BOOLEAN);

-- 2) 插入三条记录
INSERT INTO user VALUES (1, 'Alice', 30, TRUE);
INSERT INTO user VALUES (2, 'Bob', 25, TRUE);
INSERT INTO user VALUES (3, 'Carol', 40, FALSE);

-- 3) 查询：全表过滤、投影过滤、聚合计数
SELECT * FROM user WHERE age > 26;
SELECT name, age FROM user WHERE active = TRUE;
SELECT COUNT(*) FROM user;

-- 4) 更新与删除
UPDATE user SET age = 31 WHERE id = 1;
DELETE FROM user WHERE id = 3;

-- 5) 事务：BEGIN 后的写入在 ROLLBACK 后不保留
BEGIN;
INSERT INTO user VALUES (4, 'Dave', 50, TRUE);
ROLLBACK;

-- 6) 最终状态
SELECT id, name, age FROM user;
SELECT COUNT(*) FROM user;
