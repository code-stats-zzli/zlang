package z.db.txn;

import z.db.api.Database;
import z.db.api.ResultSet;
import z.db.api.Session;

import java.util.concurrent.atomic.AtomicBoolean;

import static z.db.testutil.TestUtil.check;
import static z.db.testutil.TestUtil.eq;
import static z.db.testutil.TestUtil.run;

/** Undo Log 回滚、提交与锁释放测试。 */
public final class TransactionTest {
    public static void main(String[] args) {
        run("INSERT/UPDATE/DELETE 混合回滚", () -> {
            try (Database db = Database.openInMemory(); Session session = db.createSession()) {
                session.execute("CREATE TABLE t (id INT PRIMARY KEY, v INT)");
                session.execute("BEGIN");
                session.execute("INSERT INTO t VALUES (1, 10)");
                session.execute("INSERT INTO t VALUES (2, 20)");
                session.execute("UPDATE t SET v = 99 WHERE id = 1");
                session.execute("DELETE FROM t WHERE id = 2");
                session.execute("ROLLBACK");
                eq(0, session.execute("SELECT * FROM t").rowCount(), "回滚后表为空");
            }
        });

        run("COMMIT 后回滚无效", () -> {
            try (Database db = Database.openInMemory(); Session session = db.createSession()) {
                session.execute("CREATE TABLE t (id INT PRIMARY KEY, v INT)");
                session.execute("BEGIN");
                session.execute("INSERT INTO t VALUES (1, 10)");
                session.execute("COMMIT");
                eq(1, session.execute("SELECT * FROM t").rowCount(), "提交后数据可见");
                check(session.currentTransaction() == null, "事务已结束");
            }
        });

        run("事务异常自动回滚", () -> {
            try (Database db = Database.openInMemory(); Session session = db.createSession()) {
                session.execute("CREATE TABLE t (id INT PRIMARY KEY, v INT)");
                session.execute("BEGIN");
                session.execute("INSERT INTO t VALUES (1, 10)");
                try {
                    session.execute("INSERT INTO t VALUES (1, 20)");
                    check(false, "重复主键应失败");
                } catch (RuntimeException expected) {
                    // expected
                }
                check(session.currentTransaction() == null, "异常后事务被清理");
                eq(0, session.execute("SELECT * FROM t").rowCount(), "异常前写入也被回滚");
            }
        });

        run("ROLLBACK 后锁被释放", () -> {
            try (Database db = Database.openInMemory();
                 Session s1 = db.createSession();
                 Session s2 = db.createSession()) {
                s1.execute("CREATE TABLE t (id INT PRIMARY KEY, v INT)");
                s1.execute("BEGIN");
                s1.execute("INSERT INTO t VALUES (1, 10)");
                s1.execute("ROLLBACK");
                AtomicBoolean done = new AtomicBoolean(false);
                Thread writer = new Thread(() -> {
                    s2.execute("INSERT INTO t VALUES (2, 20)");
                    done.set(true);
                });
                writer.start();
                writer.join(3000);
                check(done.get(), "另一会话应能获得表锁");
                eq(1, s2.execute("SELECT * FROM t").rowCount(), "另一会话写入成功");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                check(false, "测试线程被中断");
            }
        });
    }
}
