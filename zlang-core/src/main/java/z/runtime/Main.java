package z.runtime;

import z.compiler.Bytecode;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;

/** zvm 入口：zvm [-v] program.zbc；底层执行统一由 Z2 虚拟机承担。 */
public final class Main {
    public static void main(String[] args) {
        String path = null;
        boolean trace = false;
        for (String arg : args) {
            if ("-v".equals(arg) || "--trace".equals(arg)) {
                trace = true;
            } else if (!arg.startsWith("-")) {
                path = arg;
            }
        }
        if (path == null) {
            System.err.println("用法: java -jar zvm.jar [-v] <program.zbc>");
            System.exit(1);
        }

        try {
            Bytecode.ProgramCode code = Bytecode.read(Files.readAllBytes(Paths.get(path)));
            z.vm.Vm vm = new z.vm.Vm(code, System.out::println);
            vm.runMain(Collections.emptyList());
            if (trace) {
                System.err.println("[zvm] 字节码模式（Z2 内核）");
            }
        } catch (Exception e) {
            System.err.println("运行时错误: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
