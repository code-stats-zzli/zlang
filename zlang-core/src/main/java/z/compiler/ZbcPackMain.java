package z.compiler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 标准类库分发包工具：将已编译的 .zbc 目录打包为单个 .zpak（ZIP）并支持解包与检视。
 *
 * <p>用法：
 * <pre>
 *   z.compiler.ZbcPackMain pack   &lt;libDir&gt; &lt;output.zpak&gt;
 *   z.compiler.ZbcPackMain unpack &lt;archive.zpak&gt; &lt;outDir&gt;
 *   z.compiler.ZbcPackMain inspect &lt;archive.zpak&gt;
 * </pre>
 */
public final class ZbcPackMain {
    private ZbcPackMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("用法: ZbcPackMain pack <libDir> <out.zpak> | unpack <in.zpak> <outDir> | inspect <in.zpak>");
            System.exit(2);
        }
        String cmd = args[0];
        if ("pack".equals(cmd)) {
            pack(Paths.get(args[1]), Paths.get(args[2]));
        } else if ("unpack".equals(cmd)) {
            unpack(Paths.get(args[1]), Paths.get(args[2]));
        } else if ("inspect".equals(cmd)) {
            inspect(Paths.get(args[1]));
        } else {
            throw new IllegalArgumentException("未知命令: " + cmd);
        }
    }

    public static int pack(Path libDir, Path output) throws IOException {
        if (!Files.isDirectory(libDir)) throw new IOException("类库目录不存在: " + libDir);
        List<Path> entries = new ArrayList<>();
        try (java.util.stream.Stream<Path> walk = Files.walk(libDir)) {
            walk.filter(Files::isRegularFile).sorted().forEach(entries::add);
        }
        Files.createDirectories(output.toAbsolutePath().getParent());
        int count = 0;
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(output))) {
            for (Path file : entries) {
                String rel = libDir.relativize(file).toString().replace('\\', '/');
                out.putNextEntry(new ZipEntry(rel));
                Files.copy(file, out);
                out.closeEntry();
                if (rel.endsWith(".zbc")) count++;
            }
        }
        System.out.println("已打包 " + count + " 个 .zbc 类 -> " + output);
        return count;
    }

    public static int unpack(Path archive, Path outDir) throws IOException {
        Files.createDirectories(outDir);
        int count = 0;
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.contains("..") || name.startsWith("/")) {
                    throw new IOException("非法压缩包条目: " + name);
                }
                Path target = outDir.resolve(name);
                Files.createDirectories(target.toAbsolutePath().getParent());
                try (OutputStream out = Files.newOutputStream(target)) {
                    copy(in, out);
                }
                if (name.endsWith(".zbc")) count++;
                in.closeEntry();
            }
        }
        System.out.println("已解包 " + count + " 个 .zbc 类 -> " + outDir);
        return count;
    }

    public static ZbcManifest inspect(Path archive) throws IOException {
        ZbcManifest manifest = ZbcManifest.empty();
        int classes = 0;
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if ("zlib.json".equals(entry.getName())) {
                    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                    copy(in, bytes);
                    manifest = ZbcManifest.parse(bytes.toString("UTF-8"));
                }
                if (entry.getName().endsWith(".zbc")) classes++;
                in.closeEntry();
            }
        }
        System.out.println("分发包: " + manifest.name + " " + manifest.version
                + "，类数=" + classes + "，minZbcVersion=" + manifest.minZbcVersion);
        return manifest;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
