package z;

import org.junit.jupiter.api.Test;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.Interpreter;
import z.runtime.ObjectHeap;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证 Z2 内核的共享堆与标记-清除 GC 可用。 */
class Z2GcTest {
    @Test
    void gcCollectsWhileLiveObjectSurvives() throws Exception {
        String source = new String(Files.readAllBytes(java.nio.file.Paths.get("examples/gc_stress.z")), StandardCharsets.UTF_8);
        Ast.Program program = Parser.parse(source);
        Sema.check(program);

        ObjectHeap heap = new ObjectHeap();
        List<String> output = new ArrayList<>();
        new Interpreter(program, output::add, heap).runMain(new ArrayList<>());

        assertEquals(java.util.Arrays.asList("299"), output, "GC 不应影响存活对象的值");
        assertTrue(heap.gcCount() > 0, "300 次分配应触发 GC");
        assertTrue(heap.liveCount() > 0, "应仍有存活对象");
    }
}
