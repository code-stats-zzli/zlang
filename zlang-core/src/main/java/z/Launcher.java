package z;

import z.engine.ZEngine;
import z.engine.api.LoadResult;
import z.host.ZHost;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Z 源码启动器 —— 在 IDEA 里右键 Run 即可直接加载并运行源码示例。
 *
 * <p>无需先编译成 .zbc，也无需任何命令行参数。启动器会自动向上定位项目根目录，
 * 因此无论 IDEA 的工作目录设为项目根还是某个模块目录，都能找到 examples / demos。</p>
 *
 * <p>用法：</p>
 * <pre>
 *   （无参数）              运行内置 Java 风格源码 + examples/v2/main.z
 *   factorial.z             运行 examples 下指定示例
 *   --all                   依次运行 examples 下全部示例
 *   --dir demos/dynamic-render   按目录加载并运行 main
 *   --demo                 运行动态渲染热重载演示（调用 render(4)）
 *   --help                 打印帮助
 * </pre>
 */
public final class Launcher {

    /** 默认加载 jar 内嵌标准库；--no-stdlib 时关闭。 */
    static boolean stdlibEnabled = true;

    public static void main(String[] args) {
        List<String> clean = new ArrayList<>();
        for (String arg : args) {
            if ("--no-stdlib".equals(arg)) stdlibEnabled = false;
            else clean.add(arg);
        }
        args = clean.toArray(new String[0]);
        Path root = findProjectRoot();
        System.out.println("=== Z 源码启动器 | 项目根: " + root + " ===");

        if (args.length == 0) {
            runInlineSource();
            runExample(root, "v2/main.z");
            printHint();
            return;
        }

        switch (args[0]) {
            case "--all":
                runAll(root);
                break;
            case "--dir":
                requireArg(args, 1, "--dir <相对目录>");
                runDirectory(root, args[1]);
                break;
            case "--demo":
                runDemo(root);
                break;
            case "--stdlib":
                requireArg(args, 1, "--stdlib <源码文件或目录>");
                runWithEmbeddedStdlib(root, args[1]);
                break;
            case "--project":
                requireArg(args, 1, "--project <目录|.zpak> [--lib <目录|.zpak>...] [--no-run]");
                runProject(args);
                break;
            case "--sql":
                runSql(args);
                break;
            case "--shell":
                runShell(args);
                break;
            case "--debug":
                runDebug(args);
                break;
            case "--zdb":
                runZdb(args);
                break;
            case "--jar":
                runJar(args);
                break;
            case "--run-jar":
                runJarAsZ(args);
                break;
            case "--export-java":
                runExportJava(args);
                break;
            case "--help":
                printHelp();
                break;
            default:
                runExample(root, args[0]);
                break;
        }
    }

    /** 模式一：直接加载内存中的源码字符串，体现“源码直跑”。 */
    private static void runInlineSource() {
        String source = "public static void main() {\n"
                + "    int a = 3;\n"
                + "    int b = 4;\n"
                + "    print(a + b * 2);   // 11\n"
                + "}\n";
        ZEngine engine = newEngine(System.out::println);
        System.out.println("\n--- [内置源码] a + b * 2 ---");
        engine.loadSource(source, "<inline>");
        engine.runMain();
        printStats(engine);
    }

    /** 模式二：加载项目 examples 下的单个 .z 文件。 */
    private static void runExample(Path root, String name) {
        Path file = root.resolve("examples").resolve(name);
        if (!Files.isRegularFile(file)) {
            System.err.println("找不到示例文件: " + file);
            return;
        }
        ZEngine engine = newEngine(System.out::println);
        System.out.println("\n--- [示例] " + file.getFileName() + " ---");
        try {
            LoadResult r = engine.loadFile(file);
            System.out.println("[加载] " + r);
            engine.runMain();
            printStats(engine);
        } catch (IOException e) {
            System.err.println("加载失败: " + e.getMessage());
        }
    }

    /** 模式三：按目录加载多个 .z（跨文件引用），合并后运行 main。 */
    private static void runDirectory(Path root, String dirArg) {
        Path dir = root.resolve(dirArg);
        if (!Files.isDirectory(dir)) {
            System.err.println("找不到目录: " + dir);
            return;
        }
        ZEngine engine = newEngine(System.out::println);
        System.out.println("\n--- [目录] " + dirArg + " ---");
        try {
            LoadResult r = engine.loadDirectory(dir);
            System.out.println("[加载] " + r);
            engine.runMain();
            printStats(engine);
        } catch (IOException e) {
            System.err.println("加载失败: " + e.getMessage());
        }
    }

    /** 模式四：动态渲染热重载演示，调用 render(4) 并接管输出为 DOM 片段。 */
    private static void runDemo(Path root) {
        Path dir = root.resolve("demos").resolve("dynamic-render");
        if (!Files.isDirectory(dir)) {
            System.err.println("找不到演示目录: " + dir);
            return;
        }
        List<String> dom = new ArrayList<>();
        ZEngine engine = newEngine(line -> dom.add("<div class=\"z-value\">" + line + "</div>"));
        System.out.println("\n--- [动态渲染] " + dir + " ---");
        try {
            engine.loadDirectory(dir);
            // main 里的 print 会被宿主接管，生成 DOM 片段（动态渲染的主流程）。
            engine.runMain();
            System.out.println("[DOM] " + dom);
            // 引擎 API：宿主也可直接调用顶层函数，传 int 参数。
            Object result = engine.invoke("render", 4);
            System.out.println("[invoke render(4)] " + result);
            printStats(engine);
        } catch (Exception e) {
            System.err.println("运行失败: " + e.getMessage());
        }
    }

    /** 使用 jar 内嵌标准库直接运行任意 .z 源文件或目录，无需外部 --lib。 */
    private static void runWithEmbeddedStdlib(Path root, String pathArg) {
        Path file = Paths.get(pathArg);
        if (!Files.exists(file)) file = root.resolve(pathArg);
        if (!Files.exists(file)) {
            System.err.println("找不到源码路径: " + pathArg);
            System.exit(1);
        }
        try {
            ZEngine engine = ZEngine.withStandardLibrary(System.out::println);
            LoadResult result = Files.isDirectory(file)
                    ? engine.loadDirectory(file) : engine.loadFile(file);
            System.out.println("[加载] " + result + "，内嵌标准类=" + engine.library().size());
            engine.runMain();
            printStats(engine);
        } catch (Exception e) {
            System.err.println("运行失败: " + e.getMessage());
            System.exit(1);
        }
    }

    /** 按有序类路径全量加载项目（目录或 .zpak/.zip）与只读依赖，并运行 main。 */
    private static void runProject(String[] args) {
        Path project = Paths.get(args[1]);
        if (!Files.exists(project)) project = Paths.get(System.getProperty("user.dir")).resolve(args[1]);
        ZHost.ClasspathSpec spec = ZHost.ClasspathSpec.of(project);
        boolean noRun = false;
        for (int i = 2; i < args.length; i++) {
            if ("--lib".equals(args[i]) && i + 1 < args.length) {
                Path lib = Paths.get(args[++i]);
                if (!Files.exists(lib)) lib = Paths.get(System.getProperty("user.dir")).resolve(lib);
                spec.lib(lib);
            } else if ("--no-run".equals(args[i])) {
                noRun = true;
            }
        }
        try {
            ZHost host = new ZHost();
            Map<String, Object> loaded = host.startProject(spec);
            System.out.println("[项目] " + loaded.get("project") + "，自有类=" + loaded.get("registeredClasses")
                    + "，类路径=" + loaded.get("classpath"));
            if (!noRun) {
                Map<String, Object> result = host.run();
                System.out.println("[运行] " + result.get("output"));
            }
        } catch (Exception e) {
            System.err.println("项目加载失败: " + e.getMessage());
            System.exit(1);
        }
    }

    /** 依次运行 examples 下全部示例。 */
    private static void runAll(Path root) {
        Path examples = root.resolve("examples");
        if (!Files.isDirectory(examples)) {
            System.err.println("找不到示例目录: " + examples);
            return;
        }
        Path javaExamples = examples.resolve("v2");
        List<Path> files;
        try (Stream<Path> stream = Files.list(javaExamples)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".z"))
                    .sorted(Comparator.comparing(Path::toString))
                    .collect(Collectors.toList());
        } catch (IOException e) {
            System.err.println("扫描示例失败: " + e.getMessage());
            return;
        }
        for (Path f : files) {
            runExample(root, "v2/" + f.getFileName().toString());
        }
    }

    /** 转发到 Z2 SQL 数据平面入口。 */
    private static void runSql(String[] args) {
        String[] sqlArgs = new String[args.length - 1];
        System.arraycopy(args, 1, sqlArgs, 0, sqlArgs.length);
        try {
            z.sql.Main.main(sqlArgs);
        } catch (Exception e) {
            System.err.println("SQL 控制台启动失败: " + e.getMessage());
        }
    }

    /** 转发到 Z 脚本 + SQL 统一交互 shell 入口。 */
    private static void runShell(String[] args) {
        String[] shellArgs = new String[args.length - 1];
        System.arraycopy(args, 1, shellArgs, 0, shellArgs.length);
        try {
            z.shell.ZShellMain.main(shellArgs);
        } catch (Exception e) {
            System.err.println("统一交互 shell 启动失败: " + e.getMessage());
        }
    }

    /** 转发到源码引擎 + SQL 调试控制台启动类。 */
    private static void runDebug(String[] args) {
        String[] debugArgs = new String[args.length - 1];
        System.arraycopy(args, 1, debugArgs, 0, debugArgs.length);
        try {
            z.EngineSqlDebugMain.main(debugArgs);
        } catch (Exception e) {
            System.err.println("源码引擎 SQL 调试控制台启动失败: " + e.getMessage());
        }
    }

    /** 转发到已移植的 zdb 内嵌内存数据库启动类。 */
    private static void runZdb(String[] args) {
        String[] zdbArgs = new String[args.length - 1];
        System.arraycopy(args, 1, zdbArgs, 0, zdbArgs.length);
        z.db.ZdbEngineMain.main(zdbArgs);
    }

    /** TSL-J8 P0：检查 Java 8 及以下 jar 入口、class 版本与 main 方法（不执行 JVM 字节码）。 */
    private static void runJar(String[] args) {
        requireArg(args, 1, "--jar <app.jar> [--main <class>]");
        try {
            z.interop.j8.JarImporter.JarInfo info =
                    z.interop.j8.JarImporter.inspect(Paths.get(args[1]));
            System.out.print(info.format());
            if (args.length >= 4 && "--main".equals(args[2])) {
                if (!info.mainClasses.contains(args[3])) {
                    System.err.println("指定的 main 类不存在或入口签名不符: " + args[3]);
                } else {
                    System.out.println("已定位入口: " + args[3] + ".main(String[])");
                }
            }
        } catch (Exception e) {
            System.err.println("jar 检查失败: " + e.getMessage());
        }
    }

    /** TSL-J8 P2：Java 8 及以下 jar → Z AST → Sema → Z 指令执行。 */
    private static void runJarAsZ(String[] args) {
        requireArg(args, 1, "--run-jar <app.jar> [--verbose]");
        Path jar = Paths.get(args[1]);
        if (!Files.isRegularFile(jar)) {
            System.err.println("jar 文件不存在: " + jar);
            return;
        }
        boolean verbose = args.length >= 3 && "--verbose".equals(args[2]);
        try {
            ZEngine engine = ZEngine.withStandardLibrary(System.out::println);
            z.interop.j8.Java8ToZAst.Result result = engine.loadJar(jar);
            if (verbose) {
                System.out.println("[TSL-J8] main=" + result.mainClass
                        + "，类=" + result.program.classes.size()
                        + "，诊断=" + result.diagnostics.size()
                        + "，不支持=" + result.unsupported.size());
                for (String d : result.diagnostics) System.out.println("  诊断: " + d);
                for (String u : result.unsupported) System.out.println("  不支持: " + u);
                for (String x : result.externDowngrades) System.out.println("  extern 降级: " + x);
                System.out.println("  事务安全: " + result.coverage().get("transactionSafe"));
            }
            engine.runMain();
        } catch (Exception e) {
            System.err.println("运行 jar 失败: " + e.getMessage());
            if (verbose) e.printStackTrace();
        }
    }

    /** TSL-J8 P1：把 Z 源码导出为 Java 8 源码（AST → .java）。 */
    private static void runExportJava(String[] args) {
        requireArg(args, 1, "--export-java <.z文件或示例名> [-o <输出目录>]");
        Path src = args[1].contains("/") || args[1].contains("\\") || args[1].endsWith(".z")
                ? Paths.get(args[1]) : findProjectRoot().resolve("examples").resolve(args[1]);
        if (!Files.isRegularFile(src)) {
            System.err.println("找不到 Z 源码: " + src);
            return;
        }
        Path out = args.length >= 4 && "-o".equals(args[2]) ? Paths.get(args[3])
                : Paths.get("target", "j8-export", src.getFileName().toString().replace(".z", ""));
        try {
            String text = new String(Files.readAllBytes(src), java.nio.charset.StandardCharsets.UTF_8);
            z.lang.ast.Ast.Program program = z.lang.Parser.parse(text);
            z.lang.Sema.check(program);
            Path dir = z.interop.j8.JavaSourceEmitter.export(program, out);
            System.out.println("已导出 Java 8 源码: " + dir.toAbsolutePath());
        } catch (Exception e) {
            System.err.println("导出失败: " + e.getMessage());
        }
    }

    /** 构造源码引擎：默认挂载 jar 内嵌标准库，--no-stdlib 时仅跑用户源码。 */
    static ZEngine newEngine(Consumer<String> sink) {
        if (!stdlibEnabled) return ZEngine.withOutput(sink);
        try {
            return ZEngine.withStandardLibrary(sink);
        } catch (IOException e) {
            throw new IllegalStateException("加载内嵌标准库失败: " + e.getMessage(), e);
        }
    }

    private static void printStats(ZEngine engine) {
        System.out.println("[运行时] GC=" + engine.gcCount()
                + ", 存活对象=" + engine.liveCount()
                + ", 最大调用栈=" + engine.maxCallDepth());
    }

    private static void printHint() {
        System.out.println("\n提示：可在运行配置的 Program arguments 中传参，例如：");
        System.out.println("  --all                       运行全部 Java 语法示例");
        System.out.println("  v2/main.z                   运行指定示例");
        System.out.println("  --dir demos/dynamic-render  按目录加载运行");
        System.out.println("  --demo                      动态渲染热重载演示");
    }

    private static void printHelp() {
        System.out.println("Launcher —— Z 源码启动器");
        System.out.println("  （无参数）                    内置源码 + examples/v2/main.z");
        System.out.println("  <示例名.z>                   examples 下指定示例（推荐 v2/*.z）");
        System.out.println("  --all                        全部 Java 语法示例（examples/v2）");
        System.out.println("  --dir <相对目录>             按目录加载并运行 main");
        System.out.println("  --demo                       动态渲染热重载演示");
        System.out.println("  --stdlib <.z文件或目录>       使用 jar 内嵌标准库直接运行（无需 --lib）");
        System.out.println("  --project <目录|.zpak> [--lib <目录|.zpak>...] [--no-run]  全量加载项目与只读依赖");
        System.out.println("  --no-stdlib                  关闭默认内嵌标准库（默认自动加载 216 个标准类）");
        System.out.println("  --sql [--dir D] [--fresh] [--file F]  Z2 SQL 数据平面控制台");
        System.out.println("  --shell [--dir D] [--sql S]  Z 脚本 + SQL 统一交互 shell");
        System.out.println("  --debug [选项]               加载源码示例后进入 SQL 调试控制台");
        System.out.println("  --zdb [--file F|--sql S]     zdb 内嵌内存数据库");
        System.out.println("  --jar <app.jar> [--main C]   TSL-J8：Java 8 及以下 jar 入口与 class 版本检查");
        System.out.println("  --run-jar <app.jar> [--verbose] TSL-J8：Java 8 及以下 jar → Z AST → Z 指令执行");
        System.out.println("  --export-java <.z文件> [-o D] TSL-J8：Z AST 反向导出 Java 8 源码");
    }

    private static void requireArg(String[] args, int index, String usage) {
        if (args.length <= index) {
            System.err.println("缺少参数，用法: " + usage);
            System.exit(1);
        }
    }

    /**
     * 向上查找含 pom.xml 与 examples 目录的项目根。
     * 这样 IDEA 无论把工作目录设为项目根还是某个模块目录，示例路径都能解析。
     */
    private static Path findProjectRoot() {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath();
        for (Path p = dir; p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("pom.xml"))
                    && Files.isDirectory(p.resolve("examples"))) {
                return p;
            }
        }
        return dir;
    }
}
