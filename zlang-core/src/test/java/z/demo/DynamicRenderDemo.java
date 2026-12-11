package z.demo;

import z.engine.ZEngine;
import z.engine.api.LoadResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * 动态渲染宿主演示（模拟 zbox 浏览器侧脚本引擎）。
 *
 * <p>流程：按目录加载 .z 源码 → 运行 main 生成 DOM 片段 →
 * 修改 render.z → 热重载 → 再次运行，输出立即改变。</p>
 */
public final class DynamicRenderDemo {
    public static void main(String[] args) throws Exception {
        Path sourceDir = Paths.get(args.length > 0
                ? args[0]
                : "demos/dynamic-render");
        Path workDir = Files.createTempDirectory("zbox-render-");
        copyTree(sourceDir, workDir);

        List<String> dom = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(line -> dom.add("<div class=\"z-value\">" + line + "</div>"));

        LoadResult first = engine.loadDirectory(workDir);
        engine.runMain();
        renderDom("初次加载", first, dom);

        // 模拟编辑器保存 render.z：只改一个文件，无需重新编译整个程序。
        Files.write(workDir.resolve("render.z"),
                ("public class Renderer {\n"
                        + "    public int render(int model) { return model * 3 + 2; }\n"
                        + "}\n").getBytes(StandardCharsets.UTF_8));

        dom.clear();
        LoadResult reloaded = engine.loadDirectory(workDir);
        engine.runMain();
        renderDom("热重载后", reloaded, dom);

        System.out.println("GC 次数=" + engine.gcCount()
                + ", 存活对象=" + engine.liveCount()
                + ", reload=" + engine.reloadCount());
    }

    private static void renderDom(String title, LoadResult result, List<String> dom) {
        System.out.println("--- " + title + " ---");
        System.out.println(result);
        for (String node : dom) System.out.println(node);
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> stream = Files.walk(from)) {
            for (Path path : (Iterable<Path>) stream::iterator) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
