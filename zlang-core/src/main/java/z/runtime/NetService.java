package z.runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 网络服务：HTTP 客户端（含文件下载）、TCP 客户端与服务端 Socket，默认关闭，需宿主显式授权。
 *
 * <p>下载目标路径必须落在 {@link FsService} 授权根目录内；所有连接/读取均有超时上限。</p>
 */
public final class NetService {
    private static final int CONNECT_TIMEOUT = 5000;
    private static final int READ_TIMEOUT = 10000;
    private static final int ACCEPT_TIMEOUT = 2000;

    private final boolean allowed;
    private final FsService fs;
    private final Map<Long, Socket> sockets = new ConcurrentHashMap<>();
    private final Map<Long, java.net.ServerSocket> servers = new ConcurrentHashMap<>();
    private final AtomicLong nextId = new AtomicLong(1);

    public NetService(boolean allowed, FsService fs) {
        this.allowed = allowed;
        this.fs = fs;
    }

    public boolean allowed() { return allowed; }

    private void requireAllowed() {
        if (!allowed) throw new SecurityException("当前宿主未授权网络；请通过 --net 或 ZEngine.withNetwork 开启");
    }

    public String httpGet(String url) {
        return new String(httpGetBytes(url), responseCharset(url));
    }

    public byte[] httpGetBytes(String url) {
        requireAllowed();
        HttpURLConnection conn = open(url, "GET", null, null);
        try {
            return readAll(conn.getInputStream());
        } catch (IOException e) {
            throw new IllegalStateException("HTTP GET 失败: " + url, e);
        } finally {
            conn.disconnect();
        }
    }

    public String httpPost(String url, String body, String contentType) {
        requireAllowed();
        HttpURLConnection conn = open(url, "POST", body, contentType);
        try {
            return new String(readAll(conn.getInputStream()), responseCharset(url));
        } catch (IOException e) {
            throw new IllegalStateException("HTTP POST 失败: " + url, e);
        } finally {
            conn.disconnect();
        }
    }

    public int httpStatus(String url) {
        requireAllowed();
        HttpURLConnection conn = open(url, "HEAD", null, null);
        try {
            return conn.getResponseCode();
        } catch (IOException e) {
            throw new IllegalStateException("HTTP HEAD 失败: " + url, e);
        } finally {
            conn.disconnect();
        }
    }

    /** 下载 URL 内容到授权目录内的文件，返回写入字节数。 */
    public long httpDownload(String url, String target) {
        requireAllowed();
        Path file = fs == null ? null : fs.within(target);
        if (file == null) throw new SecurityException("下载文件需要先授权文件系统");
        HttpURLConnection conn = open(url, "GET", null, null);
        try {
            byte[] data = readAll(conn.getInputStream());
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Files.write(file, data);
            return data.length;
        } catch (IOException e) {
            throw new IllegalStateException("HTTP 下载失败: " + url, e);
        } finally {
            conn.disconnect();
        }
    }

    public long socketConnect(String host, int port) {
        requireAllowed();
        try {
            Socket socket = new Socket();
            socket.connect(new java.net.InetSocketAddress(host, port), CONNECT_TIMEOUT);
            socket.setSoTimeout(READ_TIMEOUT);
            long id = nextId.getAndIncrement();
            sockets.put(id, socket);
            return id;
        } catch (IOException e) {
            throw new IllegalStateException("Socket 连接失败: " + host + ":" + port, e);
        }
    }

    public byte[] socketRead(long handle, int max) {
        requireAllowed();
        Socket socket = socket(handle);
        try {
            InputStream in = socket.getInputStream();
            byte[] buf = new byte[Math.max(0, max)];
            int total = 0;
            while (total < buf.length) {
                int n = in.read(buf, total, buf.length - total);
                if (n < 0) break;
                total += n;
            }
            return total == buf.length ? buf : java.util.Arrays.copyOf(buf, total);
        } catch (IOException e) {
            throw new IllegalStateException("Socket 读取失败", e);
        }
    }

    public void socketWrite(long handle, byte[] data) {
        requireAllowed();
        Socket socket = socket(handle);
        try {
            OutputStream out = socket.getOutputStream();
            out.write(data);
            out.flush();
        } catch (IOException e) {
            throw new IllegalStateException("Socket 写入失败", e);
        }
    }

    /** 读取当前已到达的最多 max 字节；暂无数据时等待首个字节，超时返回空数组。 */
    public byte[] socketReadSome(long handle, int max) {
        requireAllowed();
        Socket socket = socket(handle);
        int limit = Math.max(0, max);
        if (limit == 0) return new byte[0];
        try {
            InputStream in = socket.getInputStream();
            int first = in.read();
            if (first < 0) return new byte[0];
            int want = Math.min(limit, Math.max(1, in.available())) - 1;
            byte[] buf = new byte[1 + Math.max(0, want)];
            buf[0] = (byte) first;
            int total = 1;
            try {
                while (total < buf.length) {
                    int n = in.read(buf, total, buf.length - total);
                    if (n < 0) break;
                    total += n;
                }
            } catch (java.net.SocketTimeoutException e) {
                // 超时保留已读到的字节，避免丢弃首字节造成请求体断裂
            }
            return total == buf.length ? buf : java.util.Arrays.copyOf(buf, total);
        } catch (java.net.SocketTimeoutException e) {
            return new byte[0];
        } catch (IOException e) {
            throw new IllegalStateException("Socket 增量读取失败", e);
        }
    }

    public void socketTimeout(long handle, int millis) {
        requireAllowed();
        try {
            socket(handle).setSoTimeout(Math.max(1, millis));
        } catch (java.net.SocketException e) {
            throw new IllegalStateException("Socket 设置超时失败", e);
        }
    }

    public void socketClose(long handle) {
        Socket socket = sockets.remove(handle);
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException e) {
                throw new IllegalStateException("Socket 关闭失败", e);
            }
        }
    }

    /** 绑定 TCP 监听端口，host 为 127.0.0.1 等本地地址，port=0 时由系统分配。 */
    public long serverSocketBind(String host, int port) {
        requireAllowed();
        try {
            java.net.ServerSocket server = new java.net.ServerSocket();
            server.bind(new java.net.InetSocketAddress(host, port), 50);
            server.setSoTimeout(ACCEPT_TIMEOUT);
            long id = nextId.getAndIncrement();
            servers.put(id, server);
            return id;
        } catch (IOException e) {
            throw new IllegalStateException("Socket 监听失败: " + host + ":" + port, e);
        }
    }

    /** 返回监听句柄实际绑定的本地端口。 */
    public int serverSocketPort(long handle) {
        requireAllowed();
        return serverSocket(handle).getLocalPort();
    }

    /** 等待客户端连接，返回可交给 socketRead/socketWrite 的句柄；超时返回 -1。 */
    public long serverSocketAccept(long handle) {
        requireAllowed();
        java.net.ServerSocket server = serverSocket(handle);
        try {
            Socket client = server.accept();
            client.setSoTimeout(READ_TIMEOUT);
            long id = nextId.getAndIncrement();
            sockets.put(id, client);
            return id;
        } catch (java.net.SocketTimeoutException e) {
            return -1L;
        } catch (IOException e) {
            throw new IllegalStateException("Socket 接受连接失败", e);
        }
    }

    public void serverSocketClose(long handle) {
        requireAllowed();
        java.net.ServerSocket server = servers.remove(handle);
        if (server != null) {
            try {
                server.close();
            } catch (IOException e) {
                throw new IllegalStateException("Socket 关闭监听失败", e);
            }
        }
    }

    private java.net.ServerSocket serverSocket(long handle) {
        java.net.ServerSocket server = servers.get(handle);
        if (server == null) throw new IllegalStateException("无效的监听句柄: " + handle);
        return server;
    }

    private HttpURLConnection open(String url, String method, String body, String contentType) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setRequestMethod(method);
            if (body != null) {
                conn.setDoOutput(true);
                if (contentType != null && !contentType.isEmpty()) conn.setRequestProperty("Content-Type", contentType);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            return conn;
        } catch (IOException e) {
            throw new IllegalStateException("打开 HTTP 连接失败: " + url, e);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static Charset responseCharset(String url) {
        String lower = url.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("gbk") || lower.contains("gb2312")) return Charset.forName("GBK");
        return StandardCharsets.UTF_8;
    }

    private Socket socket(long handle) {
        Socket s = sockets.get(handle);
        if (s == null) throw new IllegalStateException("无效的 Socket 句柄: " + handle);
        return s;
    }
}
