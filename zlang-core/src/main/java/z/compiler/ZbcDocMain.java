package z.compiler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** 从 .zbc 签名导出 Markdown API 文档：zc-doc <zbc路径> [-o 输出.md]。 */
public final class ZbcDocMain {
    private ZbcDocMain() {}

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("用法: zc-doc <zbc路径> [-o 输出.md]");
            System.exit(1);
        }
        try {
            Path source = Paths.get(args[0]);
            Path output = null;
            for (int i = 1; i < args.length; i++) {
                if ("-o".equals(args[i]) && i + 1 < args.length) output = Paths.get(args[++i]);
            }
            ZbcLibrary library = ZbcLibrary.loadPath(source);
            String markdown = library.manifest().toApiMarkdown(library);
            if (output == null) {
                System.out.print(markdown);
            } else {
                if (output.getParent() != null) Files.createDirectories(output.getParent());
                Files.write(output, markdown.getBytes(StandardCharsets.UTF_8));
                System.out.println("API 文档已导出: " + output);
            }
        } catch (Exception e) {
            System.err.println("导出失败: " + e.getMessage());
            System.exit(1);
        }
    }
}
