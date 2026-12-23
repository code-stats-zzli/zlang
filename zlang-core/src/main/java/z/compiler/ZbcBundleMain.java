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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 把整个标准类库编译为单个 ZBC3 库包（stdlib.zbc + zlib.json），用于打入可执行 jar。
 *
 * <p>用法：{@code z.compiler.ZbcBundleMain <stdlibDir> <outDir>}。
 * 产物放在 classpath 的 {@code /z/stdlib/} 下时，{@link ZbcLibrary#standard()} 可直接读取，
 * 运行 Z 程序无需外部 --lib 目录或任何 .z 源码。</p>
 */
public final class ZbcBundleMain {
    private ZbcBundleMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("用法: z.compiler.ZbcBundleMain <stdlibDir> <outDir>");
            System.exit(2);
        }
        Path stdlibDir = Paths.get(args[0]);
        Path outDir = Paths.get(args[1]);
        int count = bundle(stdlibDir, outDir);
        System.out.println("已生成内嵌标准库: " + count + " 个类 -> " + outDir.resolve("stdlib.zbc"));
    }

    /** 编译 stdlib 全部源码并生成 stdlib.zbc 与 zlib.json，返回类数量。 */
    public static int bundle(Path stdlibDir, Path outDir) throws IOException {
        NativeRegistry natives = NativeRegistry.standard();
        Map<String, Bytecode.ClassCode> classes = new LinkedHashMap<>();
        Map<String, Ast.ClassDecl> signatures = new LinkedHashMap<>();
        List<Path> sources;
        try (Stream<Path> walk = Files.walk(stdlibDir)) {
            sources = walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".z"))
                    .filter(p -> !p.toString().replace('\\', '/').contains("/tests/"))
                    .sorted().collect(Collectors.toList());
        }
        if (sources.isEmpty()) throw new IOException("标准库目录中没有 .z 源码: " + stdlibDir);
        // 类间存在前向引用（如 HashSet -> HashMap），多轮收集签名后再完整编译。
        for (int pass = 0; pass < 6; pass++) {
            for (Path source : sources) {
                try {
                    String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
                    List<Ast.ClassDecl> own = Parser.parse(text).classes;
                    List<Ast.ClassDecl> visible = new ArrayList<>(signatures.values());
                    for (int i = visible.size() - 1; i >= 0; i--) {
                        String q = visible.get(i).qualifiedName();
                        for (Ast.ClassDecl o : own) if (o.qualifiedName().equals(q)) visible.remove(i);
                    }
                    byte[] bytes = Compiler.compileClassSource(text, visible, natives);
                    Bytecode.ClassCode cls = Zbc3.readClass(bytes);
                    classes.put(cls.name, cls);
                    signatures.put(cls.name, Zbc3.signature(cls));
                } catch (IllegalArgumentException e) {
                    if (pass == 5) throw new IllegalArgumentException(source + ": " + e.getMessage(), e);
                }
            }
        }
        Files.createDirectories(outDir);
        byte[] bundle = Zbc3.writeLibrary(classes);
        Files.write(outDir.resolve("stdlib.zbc"), bundle);
        Path manifest = stdlibDir.resolve(ZbcManifest.FILE_NAME);
        if (Files.isRegularFile(manifest)) {
            Files.copy(manifest, outDir.resolve(ZbcManifest.FILE_NAME),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return classes.size();
    }
}
