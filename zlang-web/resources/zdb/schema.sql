-- z.zdb 内存数据库默认建表脚本
-- 启动时由 z.zdb.boot.ZdbInitializer 通过 ZdbService 执行；表已存在则跳过。

CREATE TABLE zdb_demo_user (id INT PRIMARY KEY, name VARCHAR(64), age INT, active BOOLEAN);
INSERT INTO zdb_demo_user VALUES (1, 'Alice', 30, TRUE);
INSERT INTO zdb_demo_user VALUES (2, 'Bob', 25, TRUE);

CREATE TABLE zdb_config_entry (cfg_key VARCHAR(128) PRIMARY KEY, cfg_value VARCHAR(1024));

-- MyBatis + 连接池 + JDBC 业务闭环示例表
CREATE TABLE IF NOT EXISTS biz_task (
    id INT PRIMARY KEY,
    title VARCHAR(128),
    status VARCHAR(16),
    priority INT,
    owner_name VARCHAR(64),
    note VARCHAR(256)
);
