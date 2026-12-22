package z.compiler;

import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/**
 * zc 入口：zc input.z -o output.zbc
 *
 * <p>语言前端与代码生成统一委托给 Z2 内核（兼容 v1 的 fn/var 语法与 Java 风格语法）。</p>
 */
public final class Main {
    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("用法: java -jar zc.jar <input.z> [-o output.zbc]");
            System.exit(1);
        }
        String input = args[0];
        String output = "out.zbc";
        String libPath = null;
        for (int i = 1; i < args.length; i++) {
            if ("-o".equals(args[i]) && i + 1 < args.length) {
                output = args[++i];
            } else if ("--lib".equals(args[i]) && i + 1 < args.length) {
                libPath = args[++i];
            }
        }

        try {
            ZbcLibrary library = libPath == null ? ZbcLibrary.empty() : ZbcLibrary.loadPath(Paths.get(libPath));
            List<Ast.ClassDecl> signatures = library.signatures();
            String source = new String(Files.readAllBytes(Paths.get(input)), StandardCharsets.UTF_8);
            Ast.Program program = Parser.parse(source);
            Sema.check(program, signatures, NativeRegistry.standard());
            Bytecode.ProgramCode code = Compiler.compile(program, NativeRegistry.standard(), signatures);
            byte[] bytes = Bytecode.write(code);
            Files.write(Paths.get(output), bytes);

            System.out.println("编译成功: " + output
                    + " (类 " + code.classes.size() + ", 函数 " + code.functions.size()
                    + ", 字节 " + bytes.length + ")");
        } catch (Exception e) {
            System.err.println("编译错误: " + e.getMessage());
            System.exit(1);
        }
    }
}
