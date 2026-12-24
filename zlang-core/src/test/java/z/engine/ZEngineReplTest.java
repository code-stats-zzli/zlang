package z.engine;

import org.junit.jupiter.api.Test;
import z.db.data.store.ObjectStore;
import z.lang.Parser;
import z.lang.ast.Ast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** ZEngine 持久化 REPL 会话测试。 */
class ZEngineReplTest {
    @Test
    void variablesAndClassesPersistWithoutReplay() {
        List<String> output = new ArrayList<>();
        ObjectStore store = new ObjectStore();
        ZEngine engine = ZEngine.withStore(output::add, () -> store);
        engine.loadSource("class Box { int value; Box(int v) { this.value = v; } } public static void main() {}");
        ZEngine.ReplSession repl = engine.repl();

        repl.eval("int x = 10;");
        repl.eval("Box b = new Box(x);");
        repl.eval("x = x + 5;");
        assertEquals(15, repl.eval("x"));
        assertEquals(10, repl.eval("b.value"));
        assertEquals(1, store.ofClass("Box").size());
    }

    @Test
    void declaredFunctionsPersistAcrossInputs() {
        List<String> output = new ArrayList<>();
        ZEngine engine = ZEngine.withStore(output::add, ObjectStore::new);
        engine.loadSource("public static void main() {}");
        ZEngine.ReplSession repl = engine.repl();

        repl.declare("public static int twice(int n) { return n * 2; }");
        assertEquals(14, repl.eval("twice(7)"));
    }

    @Test
    void syncClassesReplacesDefinitionWithoutLosingVariables() {
        List<String> output = new ArrayList<>();
        ZEngine engine = ZEngine.withStore(output::add, ObjectStore::new);
        engine.loadSource("class Box { int value; } public static void main() {}");
        ZEngine.ReplSession repl = engine.repl();
        repl.eval("int x = 3;");

        Ast.ClassDecl updated = Parser.parse("class Box { int value; int step; }").classes.get(0);
        repl.syncClasses(Collections.singletonList(updated));
        assertEquals(3, repl.eval("x"));
        assertEquals(0, repl.eval("new Box().step"));
    }
}
