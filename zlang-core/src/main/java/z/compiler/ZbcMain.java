package z.compiler;

import z.lang.Parser;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * ZBC3 独立类库编译入口：zc3 <输入.z 或目录> [-o 输出.zbc | --out-dir 目录] [--lib 已编译类库目录] [--keep-going]。
 *
 * <p>每个源文件独立解析、校验并编译为 .zbc（按 package 生成子目录），
 * 编译期只依赖 --lib 指向的已编译类库签名，不需要库源码。
 * 目录模式配合 --keep-going 可写出已成功的类库并汇总全部失败，便于多轮增量构建收敛。</p>
 */
public final class ZbcMain {
    private ZbcMain() {}

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("用法: zc3 <input.z|--lib-dir dir> [-o output.zbc|--out-dir dir] [--lib zbc-dir] [--keep-going]");
            System.exit(1);
        }
        try {
            run(args);
        } catch (Exception e) {
            System.err.println("编译错误: " + e.getMessage());
            System.exit(1);
        }
    }

    public static void run(String[] args) throws IOException {
        String input = null;
        String output = null;
        String outDir = null;
        String libPath = null;
        boolean useStandard = false;
        boolean keepGoing = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("-o".equals(arg) && i + 1 < args.length) output = args[++i];
            else if ("--out-dir".equals(arg) && i + 1 < args.length) outDir = args[++i];
            else if ("--lib".equals(arg) && i + 1 < args.length) libPath = args[++i];
            else if (arg.startsWith("--lib=")) libPath = arg.substring("--lib=".length());
            else if ("--stdlib".equals(arg)) useStandard = true;
            else if ("--keep-going".equals(arg)) keepGoing = true;
            else if (input == null) input = arg;
            else throw new IllegalArgumentException("未知参数: " + arg);
        }
        if (input == null) throw new IllegalArgumentException("缺少输入路径");

        ZbcLibrary external = useStandard ? ZbcLibrary.standard() : ZbcLibrary.empty();
        if (libPath != null) external = ZbcLibrary.merge(external, ZbcLibrary.loadPath(Paths.get(libPath)));
        List<Ast.ClassDecl> signatures = new ArrayList<>(external.signatures());
        NativeRegistry natives = NativeRegistry.standard();
        Path in = Paths.get(input);
        List<Path> sources = new ArrayList<>();
        if (Files.isDirectory(in)) {
            try (Stream<Path> stream = Files.walk(in)) {
                sources.addAll(stream.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().endsWith(".z"))
                        .sorted().collect(Collectors.toList()));
            }
        } else {
            sources.add(in);
        }
        if (sources.isEmpty()) throw new IOException("目录中没有 .z 源文件: " + in);

        // 目录模式先收集全部源码签名，使同一类库内相互引用的类型（含循环引用）可在单轮内完成校验。
        List<Ast.ClassDecl> sourceDecls = new ArrayList<>();
        Set<String> sourceNames = new HashSet<>();
        for (Path source : sources) {
            String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
            for (Ast.ClassDecl c : Parser.parse(text).classes) {
                sourceDecls.add(c);
                sourceNames.add(c.qualifiedName());
            }
        }
        signatures.removeIf(c -> sourceNames.contains(c.qualifiedName()));
        signatures.addAll(sourceDecls);

        List<byte[]> outputs = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        for (Path source : sources) {
            try {
                String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
                // 已编译类库和同目录源码提供类间签名；排除当前源文件自身的声明，避免同名类重复定义。
                List<Ast.ClassDecl> own = Parser.parse(text).classes;
                List<Ast.ClassDecl> visible = signatures.stream()
                        .filter(c -> own.stream().noneMatch(o -> o.qualifiedName().equals(c.qualifiedName())))
                        .collect(Collectors.toList());
                byte[] bytes = Compiler.compileClassSource(text, visible, natives);
                Bytecode.ClassCode cls = Zbc3.readClass(bytes);
                outputs.add(bytes);
                names.add(cls.name.replace('.', '/') + ".zbc");
                System.out.println("编译成功: " + cls.name + " (" + bytes.length + " 字节)");
            } catch (Exception e) {
                if (!keepGoing || output != null) throw e;
                failures.add(source + ": " + e.getMessage());
            }
        }
        if (output != null) {
            if (outputs.size() != 1) throw new IllegalArgumentException("-o 仅支持单文件输入");
            Path out = Paths.get(output);
            if (out.getParent() != null) Files.createDirectories(out.getParent());
            Files.write(out, outputs.get(0));
        } else {
            Path root = outDir == null ? Paths.get(".") : Paths.get(outDir);
            for (int i = 0; i < outputs.size(); i++) {
                Path target = root.resolve(names.get(i));
                if (target.getParent() != null) Files.createDirectories(target.getParent());
                Files.write(target, outputs.get(i));
            }
        }
        if (!failures.isEmpty()) {
            StringBuilder msg = new StringBuilder("共 " + failures.size() + " 个源文件编译失败");
            for (String f : failures) {
                System.err.println("编译错误: " + f);
                msg.append("\n").append(f);
            }
            throw new IOException(msg.toString());
        }
    }
}
