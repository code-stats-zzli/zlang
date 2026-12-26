package z.engine;

import z.compiler.ZbcLibrary;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Z 源码级测试入口：ztest <测试.z或目录> [--lib zbc目录]。 */
public final class ZTestMain {
    private ZTestMain() {}

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("用法: ztest <测试路径> [--lib zbc目录]");
            System.exit(1);
        }
        try {
            Path target = null;
            ZbcLibrary library = ZbcLibrary.empty();
            Path fsRoot = Paths.get(System.getProperty("java.io.tmpdir"));
            boolean useStandard = false;
            boolean allowNetwork = false;
            for (int i = 0; i < args.length; i++) {
                if ("--lib".equals(args[i]) && i + 1 < args.length) {
                    library = ZbcLibrary.merge(library, ZbcLibrary.loadPath(Paths.get(args[++i])));
                } else if ("--stdlib".equals(args[i])) {
                    useStandard = true;
                } else if ("--net".equals(args[i])) {
                    allowNetwork = true;
                } else if ("--fs-root".equals(args[i]) && i + 1 < args.length) {
                    fsRoot = Paths.get(args[++i]);
                } else if (target == null) {
                    target = Paths.get(args[i]);
                }
            }
            if (target == null) {
                System.err.println("用法: ztest <测试路径> [--stdlib] [--lib zbc目录]");
                System.exit(1);
            }
            if (useStandard) library = ZbcLibrary.merge(ZbcLibrary.standard(), library);
            ZTestRunner.Result result = java.nio.file.Files.isDirectory(target)
                    ? ZTestRunner.runDirectory(target, library, System.out::println, fsRoot, allowNetwork)
                    : ZTestRunner.runSource(new String(java.nio.file.Files.readAllBytes(target),
                            java.nio.charset.StandardCharsets.UTF_8), library, System.out::println, fsRoot, allowNetwork);
            System.out.println("结果: " + result);
            if (!result.ok()) System.exit(1);
        } catch (IOException | RuntimeException e) {
            System.err.println("测试运行失败: " + e.getMessage());
            System.exit(1);
        }
    }
}
