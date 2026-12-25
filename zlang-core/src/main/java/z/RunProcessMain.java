package z;

import z.db.data.engine.SqlEngine;
import z.engine.ZEngine;
import z.shell.ZShell;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 独立进程入口：运行一个 Z 主类，并向存活进程提供交互式 Z/SQL 命令通道。
 *
 * <p>三种模式由「程序是否结束」决定，不额外造常驻循环：</p>
 * <ul>
 *   <li>{@code <source.z>}：主线程执行 main，stdin 读取器为守护线程。main 与所有非守护线程
 *       结束后 JVM 自然退出（一次性，无进程 ID，也不能继续交互）。</li>
 *   <li>同上但 main 启动常驻服务/循环：进程保持存活，返回进程 ID，可向同一进程发送交互式命令。</li>
 *   <li>{@code --repl}：纯交互模式，不运行 main，stdin 读取器为非守护线程以保持进程存活，
 *       全局变量跨命令保留，关闭交互界面或停止进程即退出。</li>
 * </ul>
 */
public final class RunProcessMain {
    private RunProcessMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("用法: java -cp z.jar z.RunProcessMain [--repl | <source.z>]");
            System.exit(2);
        }
        boolean replOnly = "--repl".equals(args[0]);
        String text = "";
        String sourceName = "<repl>";
        if (!replOnly) {
            Path source = Paths.get(args[0]);
            text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
            sourceName = source.toString();
        }
        Path runtimeDir = Files.createTempDirectory("zlang-process-");
        SqlEngine sql = SqlEngine.open(runtimeDir, line -> {});

        // 交互式命令与主程序共享同一对象表；纯交互模式下此线程非守护，保持进程存活
        ZShell shell = new ZShell(sql, line -> System.out.println("[REPL] " + line));
        Thread interactive = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    if (!shell.execute(line)) break;
                }
            } catch (Exception ignored) {
                // 进程退出时 stdin 关闭，忽略
            }
        }, "z-process-interactive");
        interactive.setDaemon(!replOnly);
        interactive.start();

        if (!replOnly) {
            ZEngine engine = ZEngine.withStore(System.out::println, sql::store);
            engine.loadStandardLibrary();
            engine.loadSource(text, sourceName);
            engine.runMain();
        }
    }
}
