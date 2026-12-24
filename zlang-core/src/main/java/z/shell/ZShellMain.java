package z.shell;

import z.db.data.engine.Repl;
import z.db.data.engine.SqlEngine;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.function.Consumer;

/** 统一交互 shell 的命令行入口：支持交互、--file 批处理与 --sql 内联命令。 */
public final class ZShellMain {
    private ZShellMain() {}

    public static void main(String[] args) throws Exception {
        run(args, Repl.stdin(), System.out::println);
    }

    /** 执行入口；返回 false 表示帮助或参数错误，便于单元测试与宿主调用。 */
    public static boolean run(String[] args, BufferedReader in, Consumer<String> out) throws Exception {
        Path dir = Paths.get(".zrun");
        Path file = null;
        String inline = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--help":
                case "-h":
                    printHelp(out);
                    return true;
                case "--dir":
                    if (i + 1 >= args.length) { out.accept("--dir 缺少目录参数"); return false; }
                    dir = Paths.get(args[++i]);
                    break;
                case "--file":
                case "-f":
                    if (i + 1 >= args.length) { out.accept("--file 缺少文件参数"); return false; }
                    file = Paths.get(args[++i]);
                    break;
                case "--sql":
                case "-e":
                    if (i + 1 >= args.length) { out.accept("--sql 缺少命令参数"); return false; }
                    inline = args[++i];
                    break;
                default:
                    out.accept("未知参数: " + args[i]);
                    return false;
            }
        }
        SqlEngine sql = SqlEngine.open(dir, line -> {});
        ZShell shell = new ZShell(sql, out);
        if (file != null) {
            try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                shell.run(reader);
            }
        } else if (inline != null) {
            shell.run(new BufferedReader(new StringReader(inline)));
        } else {
            shell.run(in);
        }
        return true;
    }

    private static void printHelp(Consumer<String> out) {
        out.accept("ZShell —— Z 脚本 + SQL 统一交互控制台");
        out.accept("  --dir <path>        运行目录，默认 .zrun");
        out.accept("  --file <path>       执行混合命令文件后退出");
        out.accept("  --sql <text>        执行内联命令后退出");
        out.accept("  --help              显示帮助");
    }
}
