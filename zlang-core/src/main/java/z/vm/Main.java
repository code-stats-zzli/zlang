package z.vm;

import z.compiler.Bytecode;
import z.compiler.ZbcLibrary;
import z.db.data.store.ObjectStore;
import z.runtime.NativeRegistry;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;

/** Z2 字节码运行器：加载 .zbc2 并执行 main，可挂载 --lib 指向的 .zbc 类库。 */
public final class Main {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("用法: java -cp z.jar z.vm.Main <program.zbc2> [--lib zbc-dir]");
            System.exit(2);
        }
        ZbcLibrary library = ZbcLibrary.empty();
        for (int i = 1; i < args.length; i++) {
            if ("--lib".equals(args[i]) && i + 1 < args.length) {
                library = ZbcLibrary.loadPath(Paths.get(args[++i]));
            }
        }
        Bytecode.ProgramCode code = Bytecode.read(Files.readAllBytes(Paths.get(args[0])));
        ObjectStore store = new ObjectStore();
        Vm vm = new Vm(code, System.out::println, null, () -> store,
                NativeRegistry.standard(), library.classes());
        vm.runMain(Collections.emptyList());
    }
}