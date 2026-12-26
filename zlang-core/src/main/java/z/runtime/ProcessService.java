package z.runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 外部进程执行服务：默认关闭，需宿主显式 --process 授权。
 *
 * <p>工作目录必须落在 FsService 授权根目录内；超时后终止子进程，返回 "exitCode\n输出"。</p>
 */
public final class ProcessService {
    private final Path fsRoot;
    private final boolean allowed;

    public ProcessService(Path fsRoot, boolean allowed) {
        this.fsRoot = fsRoot;
        this.allowed = allowed;
    }

    public String exec(String command, String cwd, int timeoutSec) {
        if (!allowed) throw new SecurityException("当前宿主未授权外部进程；请通过 --process 开启");
        if (command == null || command.trim().isEmpty()) {
            throw new IllegalArgumentException("进程命令不能为空");
        }
        try {
            Path dir = fsRoot == null ? Paths.get(System.getProperty("user.dir")) : fsRoot;
            if (cwd != null && !cwd.trim().isEmpty()) {
                dir = fsRoot == null ? Paths.get(cwd) : fsRoot.resolve(cwd);
            }
            dir = dir.toAbsolutePath().normalize();
            if (fsRoot != null && !dir.startsWith(fsRoot.toAbsolutePath().normalize())) {
                throw new SecurityException("进程工作目录越出授权根目录");
            }
            ProcessBuilder pb = isWindows()
                    ? new ProcessBuilder("cmd.exe", "/c", command)
                    : new ProcessBuilder("sh", "-c", command);
            pb.directory(dir.toFile());
            pb.redirectErrorStream(true);
            Process process = pb.start();
            String output = readOutput(process, Math.max(1, timeoutSec));
            int exit;
            if (process.isAlive()) {
                process.destroyForcibly();
                exit = 127;
            } else {
                exit = process.exitValue();
            }
            return exit + "\n" + output;
        } catch (IOException e) {
            throw new IllegalStateException("进程执行失败: " + command, e);
        }
    }

    private static String readOutput(Process process, int timeoutSec) {
        InputStream in = process.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long deadline = System.currentTimeMillis() + timeoutSec * 1000L;
        try {
            while (System.currentTimeMillis() < deadline) {
                if (in.available() > 0) {
                    int n = in.read(buf);
                    if (n < 0) break;
                    out.write(buf, 0, n);
                } else if (!process.isAlive()) {
                    int n;
                    while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
                    break;
                } else {
                    Thread.sleep(10L);
                }
            }
        } catch (IOException | InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
    }
}
