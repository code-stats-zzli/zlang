package z.vm;

import z.compiler.Bytecode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;

/** Z2 字节码运行器：加载 .zbc2 并执行 main。 */
public final class Main {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("用法: java -cp z.jar z.vm.Main <program.zbc2>");
            System.exit(2);
        }
        Path file = Paths.get(args[0]);
        Bytecode.ProgramCode code = Bytecode.read(Files.readAllBytes(file));
        Vm vm = new Vm(code, System.out::println);
        vm.runMain(Collections.emptyList());
    }
}