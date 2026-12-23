package z.vm;

import z.compiler.Bytecode;
import z.compiler.ZbcLibrary;
import z.db.data.store.ObjectStore;
import z.runtime.AnnotationStore;
import z.runtime.NativeRegistry;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Z2 字节码运行器：加载 .zbc2 并执行 main，可挂载 --lib 与 --fs-root。 */
public final class Main {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("用法: java -cp z.jar z.vm.Main <program.zbc2> [--lib zbc-dir] [--fs-root dir|--no-fs] [--args ...]");
            System.exit(2);
        }
        ZbcLibrary library = ZbcLibrary.empty();
        Path fsRoot = Paths.get(System.getProperty("user.dir"));
        boolean allowNetwork = false;
        String[] cliArgs = new String[0];
        for (int i = 1; i < args.length; i++) {
            if ("--lib".equals(args[i]) && i + 1 < args.length) {
                library = ZbcLibrary.loadPath(Paths.get(args[++i]));
            } else if ("--fs-root".equals(args[i]) && i + 1 < args.length) {
                fsRoot = Paths.get(args[++i]);
            } else if ("--no-fs".equals(args[i])) {
                fsRoot = null;
            } else if ("--net".equals(args[i])) {
                allowNetwork = true;
            } else if ("--no-net".equals(args[i])) {
                allowNetwork = false;
            } else if ("--args".equals(args[i])) {
                List<String> rest = new ArrayList<>();
                for (int j = i + 1; j < args.length; j++) rest.add(args[j]);
                cliArgs = rest.toArray(new String[0]);
                break;
            }
        }
        Bytecode.ProgramCode code = Bytecode.read(Files.readAllBytes(Paths.get(args[0])));
        ObjectStore store = new ObjectStore();
        NativeRegistry natives = NativeRegistry.withCapabilities(null, fsRoot, cliArgs, allowNetwork);
        AnnotationStore annotations = new AnnotationStore();
        for (Bytecode.ClassCode cc : library.classes().values()) {
            annotations.register(cc.name, cc.annotations, Collections.emptyMap(), Collections.emptyMap());
            if (cc.isAnnotation) annotations.registerDefaults(cc.name, cc.annotationDefaults);
        }
        natives.setAnnotations(annotations);
        List<z.lang.ast.Ast.ClassDecl> sigs = new ArrayList<>();
        for (Bytecode.ClassCode cc : library.classes().values()) {
            sigs.add(z.compiler.Zbc3.signature(cc));
        }
        natives.setTypeFields(NativeRegistry.typeFieldsOf(sigs));
        Vm vm = new Vm(code, System.out::println, null, () -> store,
                natives, library.classes());
        vm.runMain(Collections.emptyList());
    }
}
