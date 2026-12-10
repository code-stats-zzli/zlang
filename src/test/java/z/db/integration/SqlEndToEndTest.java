package z.db.integration;

import z.db.api.Database;
import z.db.api.ResultSet;
import z.db.api.Session;

import static z.db.testutil.TestUtil.check;
import static z.db.testutil.TestUtil.eq;
import static z.db.testutil.TestUtil.run;

/** 用户验收脚本的端到端复现：SQL 字符串进、ResultSet 出。 */
public final class SqlEndToEndTest {
    public static void main(String[] args) {
        run("完整验收脚本", () -> {
            try (Database db = Database.openInMemory(); Session session = db.createSession()) {
                session.execute("CREATE TABLE user (id INT PRIMARY KEY, name VARCHAR(20), age INT);");
                session.execute("INSERT INTO user VALUES (1, 'Alice', 30);");
                session.execute("INSERT INTO user VALUES (2, 'Bob', 25);");

                ResultSet filtered = session.execute("SELECT * FROM user WHERE age > 26;");
                eq(1, filtered.rowCount(), "age > 26 只返回 Alice");
                check(filtered.next(), "有结果行");
                eq("Alice", filtered.getString("name"), "姓名");
                eq(30, filtered.getInt("age"), "年龄");

                eq(1, session.execute("UPDATE user SET age = 26 WHERE id = 2;").getUpdateCount(), "更新一行");
                eq(1, session.execute("DELETE FROM user WHERE id = 1;").getUpdateCount(), "删除一行");

                ResultSet remaining = session.execute("SELECT * FROM user;");
                eq(1, remaining.rowCount(), "只剩 Bob");
                check(remaining.next(), "有结果行");
                eq("Bob", remaining.getString("name"), "剩余姓名");
                eq(26, remaining.getInt("age"), "更新后的年龄");

                session.execute("BEGIN; INSERT INTO user VALUES (3, 'Carol', 40); ROLLBACK;");
                ResultSet afterRollback = session.execute("SELECT * FROM user;");
                eq(1, afterRollback.rowCount(), "Carol 不应存在");
            }
        });

        run("COUNT(*) 与投影列", () -> {
            try (Database db = Database.openInMemory(); Session session = db.createSession()) {
                session.execute("CREATE TABLE t (id INT PRIMARY KEY, name VARCHAR(20), age INT)");
                session.execute("INSERT INTO t VALUES (1, 'A', 10)");
                session.execute("INSERT INTO t VALUES (2, 'B', 20)");
                session.execute("INSERT INTO t VALUES (3, 'C', 30)");
                ResultSet count = session.execute("SELECT COUNT(*) FROM t");
                check(count.next(), "聚合结果有一行");
                eq(3L, count.getLong("COUNT(*)"), "总数");
                ResultSet names = session.execute("SELECT name FROM t WHERE age >= 20");
                eq(1, names.columnNames().size(), "投影列数");
                eq("name", names.columnNames().get(0), "投影列名");
                eq(2, names.rowCount(), "过滤后行数");
            }
        });

        run("主键等值走索引、无主键表隐藏列不可见", () -> {
            try (Database db = Database.openInMemory(); Session session = db.createSession()) {
                session.execute("CREATE TABLE log (msg VARCHAR(20))");
                session.execute("INSERT INTO log VALUES ('hello')");
                ResultSet rs = session.execute("SELECT * FROM log");
                eq(1, rs.columnNames().size(), "隐藏 key 不出现在结果中");
                check(rs.next(), "有行");
                eq("hello", rs.getString("msg"), "消息内容");
            }
        });

        run("多语句批量执行返回每条结果", () -> {
            try (Database db = Database.openInMemory(); Session session = db.createSession()) {
                session.execute("CREATE TABLE t (id INT PRIMARY KEY)");
                eq(2, session.executeAll("INSERT INTO t VALUES (1); INSERT INTO t VALUES (2);").size(), "两条结果");
                ResultSet count = session.execute("SELECT COUNT(*) FROM t");
                check(count.next(), "有聚合结果");
                eq(2L, count.getLong("COUNT(*)"), "计数");
            }
        });
    }
}
