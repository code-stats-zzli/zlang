package z.shell;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** ShellRouter 分流：覆盖全部 SQL 动词、Z 语句、空输入与注释。 */
class ShellRouterTest {

    @Test
    void classifiesAllSqlVerbsCaseInsensitively() {
        String[] verbs = {
                "SELECT", "INSERT", "UPDATE", "DELETE", "CREATE", "ALTER", "DROP", "SHOW",
                "DESCRIBE", "CALL", "RUN", "BEGIN", "COMMIT", "ROLLBACK", "CHECKPOINT"
        };
        for (String verb : verbs) {
            assertEquals(ShellRouter.Kind.SQL, ShellRouter.classify("  " + verb.toLowerCase() + " OID;"),
                    verb);
            assertTrue(ShellRouter.isSql(verb + " OID;"), verb);
        }
    }

    @Test
    void classifiesExitSeparately() {
        assertEquals(ShellRouter.Kind.EXIT, ShellRouter.classify("EXIT"));
        assertEquals(ShellRouter.Kind.EXIT, ShellRouter.classify("  exit;  "));
        assertFalse(ShellRouter.isSql("EXIT"));
    }

    @Test
    void classifiesZStatements() {
        String[] snippets = {
                "int x = 1;",
                "x = x + 5;",
                "1 + 2",
                "print(x);",
                "public class Box { int value; }",
                "public static void main() { print(42); }",
                "if (x > 0) { x = x - 1; }"
        };
        for (String snippet : snippets) {
            assertEquals(ShellRouter.Kind.Z, ShellRouter.classify(snippet), snippet);
            assertFalse(ShellRouter.isSql(snippet), snippet);
        }
    }

    @Test
    void classifiesBlankAndCommentOnlyInput() {
        assertEquals(ShellRouter.Kind.EMPTY, ShellRouter.classify(null));
        assertEquals(ShellRouter.Kind.EMPTY, ShellRouter.classify("   \n  "));
        assertEquals(ShellRouter.Kind.COMMENT, ShellRouter.classify("-- SQL comment\n  // Z comment"));
        assertEquals(ShellRouter.Kind.SQL, ShellRouter.classify("-- header\nSELECT OID FROM Counter;"));
    }
}
