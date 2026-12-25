package z;

import z.engine.ZEngine;
import z.engine.api.LoadResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/** Z2 源码直跑入口：.z（Java 风格） -> Parser -> Sema -> AST Interpreter。 */
public final class SourceMain {
    public static void main(String[] args) throws Exception {
        boolean noStdlib = false;
        List<String> files = new ArrayList<>();
        for (String arg : args) {
            if ("--no-stdlib".equals(arg)) noStdlib = true;
            else files.add(arg);
        }
        if (files.isEmpty()) {
            System.err.println("用法: java -cp z.jar z.SourceMain [--no-stdlib] <source.z>");
            System.exit(2);
        }
        Path source = Paths.get(files.get(0));
        String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
        ZEngine engine = createEngine(noStdlib);
        LoadResult result = engine.loadSource(text, source.toString());
        System.out.println("[加载] " + result + "，内嵌标准类=" + engine.library().size());
        engine.runMain();
    }

    /** 默认挂载 jar 内嵌标准类库；--no-stdlib 时仅跑用户源码。 */
    public static ZEngine createEngine(boolean noStdlib) throws Exception {
        return noStdlib ? ZEngine.create() : ZEngine.withStandardLibrary(System.out::println);
    }
}
