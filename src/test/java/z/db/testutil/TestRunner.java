package z.db.testutil;

import z.db.common.ValueTest;
import z.db.index.BPlusTreeTest;
import z.db.integration.ConcurrentInsertTest;
import z.db.integration.SqlEndToEndTest;
import z.db.jdbc.JdbcTest;
import z.db.sql.LexerTest;
import z.db.sql.ParserTest;
import z.db.engine.TableTest;
import z.db.txn.TransactionTest;

/** 统一测试入口：run-tests.sh / run-tests.bat 调用。 */
public final class TestRunner {
    private TestRunner() {
    }

    public static void main(String[] args) {
        System.out.println("=== zdb 0.1.0 test suite ===");
        invoke("ValueTest", () -> ValueTest.main(null));
        invoke("LexerTest", () -> LexerTest.main(null));
        invoke("ParserTest", () -> ParserTest.main(null));
        invoke("BPlusTreeTest", () -> BPlusTreeTest.main(null));
        invoke("TableTest", () -> TableTest.main(null));
        invoke("TransactionTest", () -> TransactionTest.main(null));
        invoke("SqlEndToEndTest", () -> SqlEndToEndTest.main(null));
        invoke("ConcurrentInsertTest", () -> ConcurrentInsertTest.main(null));
        invoke("JdbcTest", () -> JdbcTest.main(null));

        int passed = TestUtil.passed();
        int failed = TestUtil.failed();
        System.out.println("=== " + passed + " passed, " + failed + " failed ===");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void invoke(String name, Runnable body) {
        System.out.println("-- " + name);
        try {
            body.run();
        } catch (Throwable t) {
            System.out.println("  FAIL  suite crashed — " + t);
            t.printStackTrace(System.out);
        }
    }
}
