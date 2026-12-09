package z.runtime;

import z.runtime.classfile.ClassFile;
import z.runtime.vm.VM;

/** zvm 入口：zvm [-v] Main.zbc */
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
            ClassFile cf = ClassFile.read(path);
            VM vm = new VM(cf);
            vm.setTrace(trace);
            vm.run();
            if (trace) {
                System.err.printf("[zvm] GC 次数=%d, 存活对象=%d, 最大调用栈=%d%n",
                        vm.gcCount(), vm.liveCount(), vm.maxCallDepth());
            }
        } catch (Exception e) {
            System.err.println("运行时错误: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
