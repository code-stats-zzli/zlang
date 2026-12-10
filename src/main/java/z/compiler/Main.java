package z.compiler;

import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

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
        for (int i = 1; i < args.length; i++) {
            if ("-o".equals(args[i]) && i + 1 < args.length) {
                output = args[++i];
            }
        }

        try {
            String source = new String(Files.readAllBytes(Paths.get(input)), StandardCharsets.UTF_8);
            Ast.Program program = Parser.parse(source);
            Sema.check(program);
            Bytecode.ProgramCode code = Compiler.compile(program);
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
