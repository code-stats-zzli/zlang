package z.engine;

import z.engine.api.LoadResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** zengine 入口：直接运行 .z 源码或源码目录，无需先生成 .zbc。 */
public final class Main {
    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("用法: java -jar zengine.jar <source.z|directory> [--call fn [intArgs...]]");
            System.exit(1);
            return;
        }

        try {
            Path target = Paths.get(args[0]);
            if (!Files.exists(target)) {
                throw new IllegalArgumentException("路径不存在: " + target);
            }
            ZEngine engine = ZEngine.create();
            LoadResult loaded = Files.isDirectory(target)
                    ? engine.loadDirectory(target)
                    : engine.loadFile(target);
            System.err.println("[zengine] " + loaded);

            if (args.length >= 3 && "--call".equals(args[1])) {
                String function = args[2];
                Object[] callArgs = new Object[args.length - 3];
                for (int i = 0; i < callArgs.length; i++) {
                    callArgs[i] = Integer.valueOf(args[i + 3]);
                }
                Object result = engine.invoke(function, callArgs);
                if (result != null) System.out.println(result);
            } else {
                engine.runMain();
            }
            System.err.println("[zengine] GC 次数=" + engine.gcCount()
                    + ", 存活对象=" + engine.liveCount()
                    + ", 最大调用栈=" + engine.maxCallDepth());
        } catch (Exception e) {
            System.err.println("zengine 运行失败: " + e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
