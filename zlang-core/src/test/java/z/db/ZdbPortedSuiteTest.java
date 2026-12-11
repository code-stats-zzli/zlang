package z.db;

import org.junit.jupiter.api.Test;
import z.db.common.ValueTest;
import z.db.engine.TableTest;
import z.db.index.BPlusTreeTest;
import z.db.integration.ConcurrentInsertTest;
import z.db.integration.SqlEndToEndTest;
import z.db.jdbc.JdbcTest;
import z.db.sql.LexerTest;
import z.db.sql.ParserTest;
import z.db.testutil.TestUtil;
import z.db.txn.TransactionTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 将 zdb 原仓库的 43 个自包含测试接入 zlang 的 Maven/JUnit 测试链。
 *
 * <p>移植后的测试类保留原 main() 入口，便于单独运行；这里统一调用并在最后断言失败计数为 0。
 * TestUtil 使用静态计数，测试类内部不会因断言失败直接抛出，所以必须在套件末尾检查 failed()。</p>
 */
class ZdbPortedSuiteTest {

    @Test
    void allPortedZdbSuitesPass() {
        ValueTest.main(null);
        LexerTest.main(null);
        ParserTest.main(null);
        BPlusTreeTest.main(null);
        TableTest.main(null);
        TransactionTest.main(null);
        SqlEndToEndTest.main(null);
        ConcurrentInsertTest.main(null);
        JdbcTest.main(null);

        assertEquals(0, TestUtil.failed(), "移植后的 zdb 自包含测试应全部通过");
    }
}
