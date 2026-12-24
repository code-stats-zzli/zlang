package z.shell;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SessionBuffer 续行判断、声明分类与程序拼装。 */
class SessionBufferTest {

    @Test
    void tracksMultilineBracesAndParens() {
        SessionBuffer buffer = new SessionBuffer();
        assertTrue(buffer.appendLine("public class Box {"));
        assertTrue(buffer.appendLine("  int add(int a, int b) {"));
        assertFalse(buffer.appendLine("    return a + b; } }"));
        assertTrue(SessionBuffer.isDeclaration(buffer.pending()));
        buffer.commit();
        assertEquals("", buffer.pending());
        assertTrue(buffer.program().contains("public class Box {"));
    }

    @Test
    void ignoresBracesInStringsAndComments() {
        assertTrue(SessionBuffer.isComplete("print(\"{\");"));
        assertTrue(SessionBuffer.isComplete("print(\"{\"); // comment {"));
        assertTrue(SessionBuffer.isComplete("/* { */ int x = 1;"));
        assertFalse(SessionBuffer.isComplete("int x = 1; /* unclosed"));
    }

    @Test
    void separatesDeclarationsFromBodyStatements() {
        SessionBuffer buffer = new SessionBuffer();
        buffer.appendLine("int add(int a, int b) { return a + b; }");
        buffer.commit();
        buffer.appendLine("int x = 1;");
        buffer.commit();
        buffer.appendLine("print(add(x, 2));");
        assertFalse(SessionBuffer.isDeclaration(buffer.pending()));
        buffer.commit();

        String program = buffer.program();
        assertTrue(program.contains("int add(int a, int b) { return a + b; }"));
        assertTrue(program.contains("public static void main() {\n"));
        assertTrue(program.contains("int x = 1;"));
        assertTrue(program.contains("print(add(x, 2));"));
        assertTrue(program.indexOf("int add") < program.indexOf("public static void main"));
    }

    @Test
    void rollbackDiscardsPendingOnly() {
        SessionBuffer buffer = new SessionBuffer();
        buffer.appendLine("int x = 1;");
        buffer.commit();
        buffer.appendLine("bad syntax(");
        buffer.rollback();
        assertEquals("", buffer.pending());
        assertTrue(buffer.program().contains("int x = 1;"));
        assertFalse(buffer.program().contains("bad syntax"));
    }
}
