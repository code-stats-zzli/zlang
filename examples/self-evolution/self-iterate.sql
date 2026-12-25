-- 程序自迭代示例：程序在运行中观测自己、改写自己、事务验证、提交或回滚
-- 运行：java -jar zlang-core/target/z.jar --sql --dir .zrun-evolve --file examples/self-evolution/self-iterate.sql
-- 重复运行前先删除 .zrun-evolve 目录，即可从干净状态开始。

-- ========== 第 0 代：程序最初形态 ==========
CREATE OR REPLACE CLASS Evolver (score int DEFAULT 0, generation int DEFAULT 0);
INSERT INTO Evolver (score, generation) VALUES (10, 0) RETURN OID;
ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) {
  return x + 1;
}$$;

-- 观测：程序调用自己，policy(10) = 11，未达到目标 20
RUN CLASS Evolver CALL policy(10);

-- ========== 第 1 代自迭代：事务内改写自己的方法体 ==========
-- BEGIN 复制「类定义（含方法体源码）+ 对象堆」，事务内 RUN 直接跑新代码
BEGIN;
ALTER CLASS Evolver DROP METHOD policy;
ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) {
  return x + x;
}$$;
RUN CLASS Evolver CALL policy(10);
UPDATE Evolver SET generation = 1 WHERE OID = @1;
-- 验证达标（20）才提交：先写 WAL，再安装新状态并落全量快照
COMMIT;

-- ========== 第 2 代：一次失败的进化被事务整体回滚 ==========
BEGIN;
ALTER CLASS Evolver DROP METHOD policy;
ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) {
  return x - 1;
}$$;
RUN CLASS Evolver CALL policy(10);          -- 9，不达标
ROLLBACK;                                   -- 类版本回到 4，方法体与 generation 全部回退
DESCRIBE CLASS Evolver;

-- ========== 第 2 代重试：正确进化 ==========
BEGIN;
ALTER CLASS Evolver DROP METHOD policy;
ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) {
  return x * 3;
}$$;
UPDATE Evolver SET generation = 2 WHERE OID = @1;
RUN CLASS Evolver CALL policy(10);          -- 30，达标
COMMIT;

-- 查看最终自我进化后的类与对象，以及可追溯的命令日志
SHOW CLASSES;
SELECT OID, score, generation FROM Evolver;
SHOW STATUS;
