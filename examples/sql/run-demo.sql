-- omni-dev 迁移能力演示：批量 RUN + $$ 美元块 + SQL 类对源码可见
-- 运行：java -cp target/z.jar z.sql.Main --dir .zrun --file examples/sql/run-demo.sql

CREATE OR REPLACE CLASS Acc (total int DEFAULT 0);
DELETE FROM Acc;
INSERT INTO Acc (total) VALUES (0);
INSERT INTO Acc (total) VALUES (10);

-- $$ 块原样传递，方法体里的 this.total、分号、换行无需转义
ALTER CLASS Acc ADD METHOD bump AS $$public int bump(int x) {
  this.total = this.total + x;
  return this.total;
}$$;

-- 遍历该类全部实例，逐个执行方法（RUN 是求值命令，不写 WAL）
RUN CLASS Acc CALL bump(2);
SELECT OID, total FROM Acc;

-- 直接运行一段完整 Z 程序
RUN SOURCE $$public static void main() {
  int sum = 0;
  int i = 1;
  while (i <= 3) {
    sum = sum + i;
    i = i + 1;
  }
  print(sum);
}$$;
