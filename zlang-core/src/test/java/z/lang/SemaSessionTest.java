package z.lang;

import org.junit.jupiter.api.Test;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 交互会话增量类型检查测试。 */
class SemaSessionTest {
    private static Sema.Session session() {
        return new Sema.Session(Collections.emptyList(), NativeRegistry.standard());
    }

    private static List<Ast.Stmt> statements(String body) {
        return Parser.parse("public static void main() { " + body + " }")
                .functions.get(0).body.statements;
    }

    @Test
    void variablesVisibleAcrossStatements() {
        Sema.Session sema = session();
        List<Ast.Stmt> decl = statements("int x = 10;");
        sema.checkStatements(decl);
        sema.commitStatements(decl);
        sema.checkStatements(statements("int y = x + 1;"));
        assertThrows(IllegalArgumentException.class, () -> sema.checkStatements(statements("int z = x + \"bad\";")));
    }

    @Test
    void failedStatementDoesNotPolluteGlobalScope() {
        Sema.Session sema = session();
        assertThrows(IllegalArgumentException.class,
                () -> sema.checkStatements(statements("int bad = \"oops\";")));
        sema.commitStatements(statements("int x = 1;"));
        assertThrows(IllegalArgumentException.class, () -> sema.checkStatements(statements("int y = bad;")));
    }

    @Test
    void incrementalClassDeclarationVisibleToLaterStatements() {
        Sema.Session sema = session();
        Ast.Program decl = Parser.parse("class Box { int value; }");
        sema.checkDeclarations(decl);
        sema.checkStatements(statements("Box b = new Box(); int v = b.value;"));
        assertTrue(decl.classes.size() == 1);
    }

    @Test
    void replaceClassesKeepsGlobalVariables() {
        Sema.Session sema = session();
        sema.checkDeclarations(Parser.parse("class Box { int value; }"));
        sema.checkStatements(statements("int n = 7;"));
        sema.commitStatements(statements("int n = 7;"));

        sema.replaceClasses(Collections.singletonList(
                Parser.parse("class Box { int value; int step; }").classes.get(0)));
        sema.checkStatements(statements("Box b = new Box(); int v = b.step + n;"));
    }
}
