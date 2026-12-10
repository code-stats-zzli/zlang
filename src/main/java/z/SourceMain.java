package z;

import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.Interpreter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;

/** Z2 源码直跑入口：.z（Java 风格） -> Parser -> Sema -> AST Interpreter。 */
public final class SourceMain {
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("用法: java -cp z.jar z.SourceMain <source.z>");
            System.exit(2);
        }
        Path source = Paths.get(args[0]);
        String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
        Ast.Program program = Parser.parse(text);
        Sema.check(program);
        new Interpreter(program, System.out::println).runMain(Collections.emptyList());
    }
}