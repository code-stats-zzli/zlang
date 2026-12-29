package z.interop.j8;

import org.junit.jupiter.api.Test;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public class JavaSourceEmitterTest {
    private static final String SOURCE = ""
            + "package demo;\n"
            + "public class Greeter {\n"
            + "  public int version;\n"
            + "  public Greeter(int version) { this.version = version; }\n"
            + "  public String hello(String name) {\n"
            + "    int sum = 0;\n"
            + "    for (int i = 1; i <= 3; i++) { sum += i; }\n"
            + "    try { if (sum > 0) return \"v\" + this.version + \": \" + name; }\n"
            + "    catch (Exception e) { return \"err\"; }\n"
            + "    return \"\";\n"
            + "  }\n"
            + "}\n"
            + "public static void main() { print(new Greeter(1).hello(\"Z\")); }\n";

    @Test public void emitJava8AndCompile() throws Exception {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Map<String, String> files = JavaSourceEmitter.emit(program);
        assertTrue(files.containsKey("demo.Greeter"));
        assertTrue(files.containsKey("demo.ZFunctions"));
        assertTrue(files.get("demo.Greeter").contains("package demo;"));
        assertTrue(files.get("demo.Greeter").contains("for (int i = 1; (i <= 3); i++)"));
        assertTrue(files.get("demo.ZFunctions").contains("public static void main(String[] args)"));

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assumeTrue(compiler != null, "需要带 javac 的 JDK");
        Path dir = Files.createTempDirectory("j8-emit-");
        JavaSourceEmitter.export(program, dir);
        Path out = Files.createDirectories(dir.resolve("classes"));
        List<String> args = new ArrayList<>();
        args.add("-encoding"); args.add("UTF-8");
        args.add("-source"); args.add("8");
        args.add("-target"); args.add("8");
        args.add("-d"); args.add(out.toString());
        for (Map.Entry<String, String> e : files.entrySet()) {
            args.add(dir.resolve(e.getKey().replace('.', '/') + ".java").toString());
        }
        int rc = compiler.run(null, null, null, args.toArray(new String[0]));
        assertTrue(rc == 0, "javac 编译导出源码失败");
        assertTrue(Files.exists(out.resolve("demo/Greeter.class")));
        assertTrue(Files.exists(out.resolve("demo/ZFunctions.class")));
    }
}
