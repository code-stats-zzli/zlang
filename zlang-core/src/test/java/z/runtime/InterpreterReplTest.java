package z.runtime;

import org.junit.jupiter.api.Test;
import z.db.data.store.ObjectStore;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 交互会话持久全局环境与增量求值测试。 */
class InterpreterReplTest {
    private static List<Ast.Stmt> statements(String body) {
        Ast.Program parsed = Parser.parse("public static void main() { " + body + " }");
        return parsed.functions.get(0).body.statements;
    }

    private static Ast.Expr expression(String expr) {
        return ((Ast.ExprStmt) statements(expr + ";").get(0)).expr;
    }

    private static Ast.Program declarations(String source) {
        Ast.Program parsed = Parser.parse(source);
        Sema.checkLibrary(parsed, Collections.emptyList(), NativeRegistry.standard());
        return parsed;
    }

    @Test
    void variablesPersistAcrossIncrementalEvaluations() {
        List<String> output = new ArrayList<>();
        Ast.Program empty = Parser.parse("public static void main() {}");
        Interpreter interp = new Interpreter(empty, output::add);

        interp.evalRepl(statements("int x = 10;"));
        interp.evalRepl(statements("x = x + 5;"));
        assertEquals(15, interp.evalReplExpression(expression("x")));
        assertEquals(16, interp.evalReplExpression(expression("x + 1")));
    }

    @Test
    void incrementalDeclarationsAndObjectSideEffectsExecuteOnce() {
        List<String> output = new ArrayList<>();
        ObjectStore table = new ObjectStore();
        ObjectHeap heap = new ObjectHeap(() -> table);
        Ast.Program empty = Parser.parse("public static void main() {}");
        Interpreter interp = new Interpreter(empty, output::add, heap, null, () -> table);
        interp.installDeclarations(declarations("class Counter { int value; Counter(int v) { this.value = v; } }"));

        interp.evalRepl(statements("int x = 10; Counter c = new Counter(x);"));
        interp.evalRepl(statements("x = x + 1;"));
        assertEquals(10, interp.evalReplExpression(expression("c.value")));
        assertEquals(11, interp.evalReplExpression(expression("x")));
        assertEquals(1, table.ofClass("Counter").size());
    }
}
