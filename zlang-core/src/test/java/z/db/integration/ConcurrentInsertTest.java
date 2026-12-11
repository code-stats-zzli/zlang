package z.db.integration;

import z.db.api.Database;
import z.db.api.ResultSet;
import z.db.api.Session;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static z.db.testutil.TestUtil.check;
import static z.db.testutil.TestUtil.eq;
import static z.db.testutil.TestUtil.run;

/** 双线程各插入 1000 行不同主键，验证表级锁下的并发安全。 */
public final class ConcurrentInsertTest {
    public static void main(String[] args) {
        run("两个线程各插入 1000 行，最终 count 为 2000", () -> {
            try (Database db = Database.openInMemory()) {
                try (Session init = db.createSession()) {
                    init.execute("CREATE TABLE t (id INT PRIMARY KEY, v INT)");
                }
                CountDownLatch start = new CountDownLatch(1);
                AtomicReference<Throwable> error = new AtomicReference<>();
                Thread a = inserter(db, 1, 1000, start, error);
                Thread b = inserter(db, 1001, 2000, start, error);
                a.start();
                b.start();
                start.countDown();
                a.join(15000);
                b.join(15000);
                check(!a.isAlive() && !b.isAlive(), "线程应在超时前结束");
                check(error.get() == null, "并发插入不应抛异常: " + error.get());

                try (Session verify = db.createSession()) {
                    ResultSet rs = verify.execute("SELECT COUNT(*) FROM t");
                    check(rs.next(), "有聚合结果");
                    eq(2000L, rs.getLong("COUNT(*)"), "总行数");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                check(false, "测试线程被中断");
            }
        });
    }

    private static Thread inserter(Database db, int from, int to,
                                   CountDownLatch start, AtomicReference<Throwable> error) {
        return new Thread(() -> {
            try (Session session = db.createSession()) {
                start.await();
                for (int i = from; i <= to; i++) {
                    session.execute("INSERT INTO t VALUES (" + i + ", " + i + ")");
                }
            } catch (Throwable t) {
                error.compareAndSet(null, t);
            }
        }, "inserter-" + from);
    }
}
