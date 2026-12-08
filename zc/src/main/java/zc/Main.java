package zc;

import zc.ast.Program;
import zc.codegen.ClassFileWriter;
import zc.codegen.CodeGenerator;
import zc.codegen.ZbcProgram;
import zc.lexer.Lexer;
import zc.parser.Parser;
import zc.sema.TypeChecker;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import zc.lexer.Token;

/** zc 入口：zc input.z -o output.zbc */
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
            List<Token> tokens = new Lexer(source).tokenize();
            Program ast = new Parser(tokens).parseProgram();

            TypeChecker sema = new TypeChecker(ast);
            sema.check();

            ZbcProgram zbc = new CodeGenerator(sema).generate();
            ClassFileWriter.write(zbc, output);

            System.out.println("编译成功: " + output
                    + " (类 " + zbc.classes.size() + ", 函数 " + zbc.functions.size()
                    + ", 常量 " + (zbc.cp.count() - 1) + ")");
        } catch (ZCompileException e) {
            System.err.println("编译错误: " + e.getMessage());
            System.exit(1);
        } catch (Exception e) {
            System.err.println("编译失败: " + e);
            e.printStackTrace();
            System.exit(1);
        }
    }
}
