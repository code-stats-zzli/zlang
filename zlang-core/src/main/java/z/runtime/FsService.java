package z.runtime;

import z.lang.ZType;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * 受根目录约束的文件系统与流句柄服务。
 *
 * <p>只通过 {@link NativeRegistry} 的 {@code io.*} 原生白名单暴露给 Z 源码；
 * 所有路径必须落在授权根目录内，禁止 {@code ../} 穿越。流句柄由宿主持有，
 * Z 层只看到 long 句柄，通过 {@code io.close(long)} 显式释放。</p>
 */
public final class FsService {
    public enum Mode { BYTES_READ, BYTES_WRITE, TEXT_READ, TEXT_WRITE }

    public static final class Handle {
        public final long id;
        public final Mode mode;
        public final InputStream bytesIn;
        public final OutputStream bytesOut;
        public final Reader textIn;
        public final Writer textOut;

        Handle(long id, Mode mode, InputStream bytesIn, OutputStream bytesOut,
               Reader textIn, Writer textOut) {
            this.id = id;
            this.mode = mode;
            this.bytesIn = bytesIn;
            this.bytesOut = bytesOut;
            this.textIn = textIn;
            this.textOut = textOut;
        }

        public void flush() throws IOException {
            if (bytesOut != null) bytesOut.flush();
            if (textOut != null) textOut.flush();
        }

        public void close() throws IOException {
            if (bytesIn != null) bytesIn.close();
            if (bytesOut != null) bytesOut.close();
            if (textIn != null) textIn.close();
            if (textOut != null) textOut.close();
        }
    }

    private final Path root;
    private final String[] args;
    private final BufferedReader stdin = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
    private final Map<Long, Handle> handles = new ConcurrentHashMap<>();
    private final AtomicLong nextId = new AtomicLong(1);

    public FsService(Path root, String[] args) {
        this.root = root == null ? null : root.toAbsolutePath().normalize();
        this.args = args == null ? new String[0] : args.clone();
    }

    public Path root() { return root; }

    public String[] args() { return args.clone(); }

    /** 校验并解析路径；未授权文件系统时给出明确诊断。 */
    public Path within(String raw) {
        if (root == null) {
            throw new SecurityException("当前宿主未授权文件系统；请通过 --fs-root 或 ZEngine.withFileSystem 授权");
        }
        if (raw == null || raw.isEmpty()) return root;
        Path target = root.resolve(raw).normalize();
        if (!target.startsWith(root)) throw new SecurityException("禁止越出授权目录: " + raw);
        return target;
    }

    public String readAllText(String path) {
        try {
            return new String(Files.readAllBytes(within(path)), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取文件失败: " + path, e);
        }
    }

    public byte[] readAllBytes(String path) {
        try {
            return Files.readAllBytes(within(path));
        } catch (IOException e) {
            throw new IllegalStateException("读取文件失败: " + path, e);
        }
    }

    public void writeAllText(String path, String text) {
        try {
            Path target = within(path);
            ensureParent(target);
            Files.write(target, text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("写入文件失败: " + path, e);
        }
    }

    public void appendText(String path, String text) {
        try {
            Path target = within(path);
            ensureParent(target);
            Files.write(target, text.getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException("追加文件失败: " + path, e);
        }
    }

    public void writeAllBytes(String path, byte[] data) {
        try {
            Path target = within(path);
            ensureParent(target);
            Files.write(target, data);
        } catch (IOException e) {
            throw new IllegalStateException("写入文件失败: " + path, e);
        }
    }

    public boolean exists(String path) { return Files.exists(within(path)); }
    public boolean isFile(String path) { return Files.isRegularFile(within(path)); }
    public boolean isDirectory(String path) { return Files.isDirectory(within(path)); }

    public long size(String path) {
        try {
            return Files.size(within(path));
        } catch (IOException e) {
            throw new IllegalStateException("获取文件大小失败: " + path, e);
        }
    }

    public long lastModified(String path) {
        try {
            return Files.getLastModifiedTime(within(path)).toMillis();
        } catch (IOException e) {
            throw new IllegalStateException("获取文件时间失败: " + path, e);
        }
    }

    public List<String> list(String path) {
        Path dir = within(path);
        if (!Files.isDirectory(dir)) throw new IllegalStateException("不是目录: " + path);
        try (Stream<Path> s = Files.list(dir)) {
            List<String> names = new ArrayList<>();
            s.sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .forEach(p -> names.add(p.getFileName().toString()));
            return names;
        } catch (IOException e) {
            throw new IllegalStateException("列举目录失败: " + path, e);
        }
    }

    /** 递归列举目录内全部文件，返回相对 path 的路径。 */
    public List<String> walk(String path) {
        Path dir = within(path);
        try (Stream<Path> s = Files.walk(dir, FileVisitOption.FOLLOW_LINKS)) {
            List<String> names = new ArrayList<>();
            s.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(Path::toString))
                    .forEach(p -> names.add(dir.relativize(p).toString().replace('\\', '/')));
            return names;
        } catch (IOException e) {
            throw new IllegalStateException("遍历目录失败: " + path, e);
        }
    }

    public void createDirectories(String path) {
        try {
            Files.createDirectories(within(path));
        } catch (IOException e) {
            throw new IllegalStateException("创建目录失败: " + path, e);
        }
    }

    public boolean delete(String path) {
        try {
            Path target = within(path);
            if (!Files.isDirectory(target)) return Files.deleteIfExists(target);
            try (Stream<Path> s = Files.walk(target)) {
                List<Path> items = new ArrayList<>();
                s.sorted(Comparator.reverseOrder()).forEach(items::add);
                for (Path item : items) Files.deleteIfExists(item);
            }
            return true;
        } catch (IOException e) {
            throw new IllegalStateException("删除失败: " + path, e);
        }
    }

    public void copy(String from, String to) {
        try {
            Path src = within(from);
            Path dst = within(to);
            ensureParent(dst);
            Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("复制失败: " + from + " -> " + to, e);
        }
    }

    public void move(String from, String to) {
        try {
            Path src = within(from);
            Path dst = within(to);
            ensureParent(dst);
            Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("移动失败: " + from + " -> " + to, e);
        }
    }

    public long openRead(String path, boolean binary) {
        try {
            Path target = within(path);
            long id = nextId.getAndIncrement();
            Handle h;
            if (binary) {
                h = new Handle(id, Mode.BYTES_READ, Files.newInputStream(target), null, null, null);
            } else {
                h = new Handle(id, Mode.TEXT_READ, null, null,
                        Files.newBufferedReader(target, StandardCharsets.UTF_8), null);
            }
            handles.put(id, h);
            return id;
        } catch (IOException e) {
            throw new IllegalStateException("打开文件失败: " + path, e);
        }
    }

    public long openWrite(String path, boolean append, boolean binary) {
        try {
            Path target = within(path);
            ensureParent(target);
            long id = nextId.getAndIncrement();
            StandardOpenOption[] opts = append
                    ? new StandardOpenOption[]{StandardOpenOption.CREATE, StandardOpenOption.APPEND}
                    : new StandardOpenOption[]{StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING};
            Handle h;
            if (binary) {
                h = new Handle(id, Mode.BYTES_WRITE, null, Files.newOutputStream(target, opts), null, null);
            } else {
                OutputStream out = Files.newOutputStream(target, opts);
                h = new Handle(id, Mode.TEXT_WRITE, null, null, null,
                        new java.io.OutputStreamWriter(out, StandardCharsets.UTF_8));
            }
            handles.put(id, h);
            return id;
        } catch (IOException e) {
            throw new IllegalStateException("打开文件失败: " + path, e);
        }
    }

    public int readByte(long handle) {
        try {
            InputStream in = require(handle, Mode.BYTES_READ).bytesIn;
            return in.read();
        } catch (IOException e) {
            throw new IllegalStateException("读取字节失败", e);
        }
    }

    /** 读取最多 max 个字节，返回实际读到的内容（EOF 时为空数组）。 */
    public byte[] readBytes(long handle, int max) {
        if (max < 0) throw new IllegalArgumentException("读取长度不能为负: " + max);
        try {
            InputStream in = require(handle, Mode.BYTES_READ).bytesIn;
            byte[] buf = new byte[max];
            int total = 0;
            while (total < max) {
                int n = in.read(buf, total, max - total);
                if (n < 0) break;
                total += n;
            }
            return total == max ? buf : java.util.Arrays.copyOf(buf, total);
        } catch (IOException e) {
            throw new IllegalStateException("读取字节失败", e);
        }
    }

    public int readChar(long handle) {
        try {
            Reader in = require(handle, Mode.TEXT_READ).textIn;
            return in.read();
        } catch (IOException e) {
            throw new IllegalStateException("读取字符失败", e);
        }
    }

    /** 读取最多 max 个字符（EOF 时返回空串）。 */
    public String readText(long handle, int max) {
        if (max < 0) throw new IllegalArgumentException("读取长度不能为负: " + max);
        try {
            Reader in = require(handle, Mode.TEXT_READ).textIn;
            char[] buf = new char[max];
            int total = 0;
            while (total < max) {
                int n = in.read(buf, total, max - total);
                if (n < 0) break;
                total += n;
            }
            return new String(buf, 0, total);
        } catch (IOException e) {
            throw new IllegalStateException("读取文本失败", e);
        }
    }

    public void writeByte(long handle, int value) {
        try {
            require(handle, Mode.BYTES_WRITE).bytesOut.write(value & 0xff);
        } catch (IOException e) {
            throw new IllegalStateException("写入字节失败", e);
        }
    }

    public void writeBytes(long handle, byte[] data) {
        try {
            require(handle, Mode.BYTES_WRITE).bytesOut.write(data);
        } catch (IOException e) {
            throw new IllegalStateException("写入字节失败", e);
        }
    }

    public void writeChar(long handle, int value) {
        try {
            require(handle, Mode.TEXT_WRITE).textOut.write((char) value);
        } catch (IOException e) {
            throw new IllegalStateException("写入字符失败", e);
        }
    }

    public void writeText(long handle, String text) {
        try {
            require(handle, Mode.TEXT_WRITE).textOut.write(text);
        } catch (IOException e) {
            throw new IllegalStateException("写入文本失败", e);
        }
    }

    public void flush(long handle) {
        try {
            requireAny(handle).flush();
        } catch (IOException e) {
            throw new IllegalStateException("刷新流失败", e);
        }
    }

    public void close(long handle) {
        try {
            Handle h = handles.remove(handle);
            if (h != null) h.close();
        } catch (IOException e) {
            throw new IllegalStateException("关闭流失败", e);
        }
    }

    public String readLine() {
        try {
            String line = stdin.readLine();
            return line == null ? "" : line;
        } catch (IOException e) {
            throw new IllegalStateException("读取标准输入失败", e);
        }
    }

    public static ZArray toZBytes(byte[] data) {
        List<Object> items = new ArrayList<>(data.length);
        for (byte b : data) items.add(b);
        return new ZArray(ZType.BYTE, items);
    }

    public static byte[] toJavaBytes(ZArray data) {
        byte[] out = new byte[data.length()];
        for (int i = 0; i < out.length; i++) {
            Object v = data.get(i);
            out[i] = v instanceof Number ? ((Number) v).byteValue() : 0;
        }
        return out;
    }

    private Handle require(long id, Mode mode) {
        Handle h = handles.get(id);
        if (h == null) throw new IllegalStateException("无效的流句柄: " + id);
        if (h.mode != mode) throw new IllegalStateException("流句柄模式不匹配: " + id + " (需要 " + mode + ", 实际 " + h.mode + ")");
        return h;
    }

    private Handle requireAny(long id) {
        Handle h = handles.get(id);
        if (h == null) throw new IllegalStateException("无效的流句柄: " + id);
        return h;
    }

    private static void ensureParent(Path target) throws IOException {
        if (target.getParent() != null) Files.createDirectories(target.getParent());
    }
}
