package z.engine;

import z.engine.api.LoadResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/** zengine 入口：直接运行 .z 源码或源码目录，无需先生成 .zbc。 */
public final class Main {
    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("用法: java -cp z.jar z.engine.Main <source.z|directory> [--stdlib] [--lib zbc-dir] [--fs-root dir|--no-fs] [--net] [--process] [--args ...] [--call fn [intArgs...]]");
            System.exit(1);
            return;
        }

        try {
            Path target = Paths.get(args[0]);
            if (!Files.exists(target)) {
                throw new IllegalArgumentException("路径不存在: " + target);
            }
            Path fsRoot = Paths.get(System.getProperty("user.dir"));
            boolean allowNetwork = false;
            boolean allowProcess = false;
            boolean useStandard = false;
            Path libPath = null;
            String[] cliArgs = new String[0];
            int callIndex = -1;
            for (int i = 1; i < args.length; i++) {
                if ("--lib".equals(args[i]) && i + 1 < args.length) {
                    libPath = Paths.get(args[++i]);
                } else if ("--fs-root".equals(args[i]) && i + 1 < args.length) {
                    fsRoot = Paths.get(args[++i]);
                } else if ("--no-fs".equals(args[i])) {
                    fsRoot = null;
                } else if ("--stdlib".equals(args[i])) {
                    useStandard = true;
                } else if ("--net".equals(args[i])) {
                    allowNetwork = true;
                } else if ("--no-net".equals(args[i])) {
                    allowNetwork = false;
                } else if ("--process".equals(args[i])) {
                    allowProcess = true;
                } else if ("--args".equals(args[i])) {
                    List<String> rest = new ArrayList<>();
                    for (int j = i + 1; j < args.length; j++) {
                        if ("--call".equals(args[j])) { callIndex = j; break; }
                        rest.add(args[j]);
                    }
                    cliArgs = rest.toArray(new String[0]);
                    if (callIndex >= 0) { i = callIndex - 1; continue; }
                    break;
                } else if ("--call".equals(args[i])) {
                    callIndex = i;
                    break;
                }
            }
            ZEngine engine = useStandard
                    ? ZEngine.withStandardLibrary(System.out::println, fsRoot, cliArgs, allowNetwork, allowProcess)
                    : ZEngine.withCapabilities(System.out::println, fsRoot, cliArgs, allowNetwork, allowProcess);
            if (libPath != null) engine.loadLibrary(libPath);
            LoadResult loaded = Files.isDirectory(target)
                    ? engine.loadDirectory(target)
                    : engine.loadFile(target);
            System.err.println("[zengine] " + loaded);

            if (callIndex >= 0 && args.length >= callIndex + 2) {
                String function = args[callIndex + 1];
                Object[] callArgs = new Object[args.length - callIndex - 2];
                for (int i = 0; i < callArgs.length; i++) {
                    callArgs[i] = Integer.valueOf(args[callIndex + 2 + i]);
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
            if (e instanceof z.runtime.ZThrowSignal) {
                Object payload = ((z.runtime.ZThrowSignal) e).payload;
                if (payload instanceof z.runtime.ZObject) {
                    z.runtime.ZObject z = (z.runtime.ZObject) payload;
                    System.err.println("Z 异常: " + z.className + " message=" + z.fields.get("message")
                            + " isStdException=" + z.isInstanceOf("std.lang.Exception")
                            + " isBuiltinException=" + z.isInstanceOf("Exception")
                            + " parents=" + z.interfaces);
                } else {
                    System.err.println("Z 异常: " + payload);
                }
            }
            e.printStackTrace();
            System.exit(1);
        }
    }
}
