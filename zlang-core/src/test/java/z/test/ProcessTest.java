package z.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.ZbcLibrary;
import z.db.data.store.ObjectStore;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;
import z.vm.Vm;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 外部进程原生：std.io.Process 授权边界与双模式一致。 */
class ProcessTest {

    private static final String SOURCE = "import std.io.Process;\n"
            + "public static void main() { print(Process.exec(\"echo hello\", \".\", 10)); }\n";

    @Test
    void processExecRequiresAuthorization(@TempDir Path root) throws Exception {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        List<String> out = new ArrayList<>();
        ZEngine safe = ZEngine.withFileSystem(out::add, root);
        safe.loadLibrary(library);
        safe.loadSource(SOURCE);
        assertThrows(SecurityException.class, safe::runMain, "外部进程必须要求 --process 授权");
    }

    @Test
    void processExecIsConsistentAcrossModes(@TempDir Path root) throws Exception {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        String interpreted = run(library, root, false);
        String compiled = run(library, root, true);
        assertTrue(interpreted.startsWith("0\n"), "退出码应为 0: " + interpreted);
        assertTrue(interpreted.contains("hello"), "应捕获子进程输出: " + interpreted);
        assertTrue(compiled.contains("hello"), "编译模式应捕获子进程输出: " + compiled);
        assertTrue(interpreted.replace("\r\n", "\n").trim().equals(compiled.replace("\r\n", "\n").trim()),
                "双模式进程输出不一致");
    }

    private static String run(ZbcLibrary library, Path root, boolean compiled) throws Exception {
        List<String> out = new ArrayList<>();
        if (compiled) {
            NativeRegistry natives = NativeRegistry.withCapabilities(null, root, null, false, true);
            Ast.Program program = Parser.parse(SOURCE);
            Sema.check(program, library.signatures(), natives);
            Bytecode.ProgramCode code = Compiler.compile(program, natives, library.signatures());
            new Vm(code, out::add, null, () -> new ObjectStore(), natives, library.classes())
                    .runMain(new ArrayList<>());
        } else {
            ZEngine engine = ZEngine.withCapabilities(out::add, root, null, false, true);
            engine.loadLibrary(library);
            engine.loadSource(SOURCE);
            engine.runMain();
        }
        return String.join("\n", out);
    }
}
