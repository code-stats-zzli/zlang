package z;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.vm.Vm;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 内置 count(ClassName)：源码直跑与编译执行都能查询类实例数并据此决定行为。 */
class CountBuiltinTest {
    @TempDir
    Path tempDir;

    /** 源码直跑：count 从注入的计数源读取，示例据此在达到上限时停止 new。 */
    @Test
    void sourceModeCountDrivesCreationCap() {
        String source = "public class Item { private int n; public Item(int n) { this.n = n; } } "
                + "public static void main() { "
                + "  if (count(Item) >= 3) { print(100); return; } "
                + "  Item it = new Item(1); print(it.n); "
                + "}";
        Map<String, Integer> store = new HashMap<>();
        List<String> output = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            output.clear();
            ZEngine engine = ZEngine.withOutputAndInstanceCount(
                    output::add, name -> store.getOrDefault(name, 0));
            engine.loadSource(source);
            engine.runMain();
            // 模拟发布：示例中每轮 new 一个 Item
            if (!"100".equals(String.join("", output))) {
                store.merge("Item", 1, Integer::sum);
            }
        }
        assertEquals(3, store.get("Item").intValue(), "示例代码应在 3 个实例后停止创建");
        assertEquals("100", String.join("", output), "最后一轮应打印封顶标记");
    }

    /** 编译执行：count 走 INSTANCES 指令，从注入计数源读取。 */
    @Test
    void compiledModeCountUsesInstanceSource() {
        String source = "public static void main() { print(count(Item)); } "
                + "public class Item { private int n; public Item(int n) { this.n = n; } }";
        Ast.Program program = Parser.parse(source);
        Sema.check(program);
        Bytecode.ProgramCode code = Compiler.compile(program);
        List<String> output = new ArrayList<>();
        Vm vm = new Vm(code, output::add, name -> 7);
        vm.runMain(new ArrayList<>());
        assertEquals("7", String.join("", output), String.valueOf(output));
    }

    /** 未注入计数源时：源码直跑退回堆内计数，VM 返回 0，均不抛错。 */
    @Test
    void countFallsBackWithoutSource() {
        String source = "public static void main() { print(count(Item)); } "
                + "public class Item { private int n; public Item(int n) { this.n = n; } }";
        List<String> sourceOut = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(sourceOut::add);
        engine.loadSource(source);
        engine.runMain();
        assertTrue(sourceOut.stream().anyMatch(l -> "0".equals(l)), String.valueOf(sourceOut));

        Ast.Program program = Parser.parse(source);
        Sema.check(program);
        Bytecode.ProgramCode code = Compiler.compile(program);
        List<String> vmOut = new ArrayList<>();
        new Vm(code, vmOut::add).runMain(new ArrayList<>());
        assertEquals("0", String.join("", vmOut), String.valueOf(vmOut));
    }
}
