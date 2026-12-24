package z.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.ZbcLibrary;
import z.db.data.store.ObjectStore;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;
import z.vm.Vm;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** K 阶段：编解码、正则、JSON 解析与 HTTP/Socket 下载能力测试。 */
class NetworkAndFormatTest {

    private static final String FORMAT_SOURCE =
            "import std.codec.Base64;\n"
            + "import std.codec.Hex;\n"
            + "import std.codec.UrlCodec;\n"
            + "import std.codec.Charsets;\n"
            + "import std.regex.Pattern;\n"
            + "import std.regex.Regex;\n"
            + "import std.json.Json;\n"
            + "import std.json.JsonValue;\n"
            + "public static void main() {\n"
            + "    print(Base64.encode(\"hello\"));\n"
            + "    print(Base64.decode(\"aGVsbG8=\"));\n"
            + "    print(Hex.encode(Charsets.utf8(\"AB\")));\n"
            + "    print(UrlCodec.encode(\"a b+c\"));\n"
            + "    print(Regex.matches(\"[a-z]+\", \"abc\") ? 1 : 0);\n"
            + "    print(Regex.replaceAll(\"\\\\d+\", \"a1b22c\", \"#\"));\n"
            + "    Pattern p = Pattern.compile(\"(\\\\w+)=(\\\\d+)\");\n"
            + "    std.regex.Matcher m = p.matcher(\"x=12\");\n"
            + "    if (m.find()) print(m.group(1) + \"=\" + m.group(2));\n"
            + "    m.close();\n"
            + "    p.close();\n"
            + "    JsonValue root = Json.parse(\"{\\\"n\\\":42,\\\"s\\\":\\\"zlang\\\",\\\"ok\\\":true,\\\"arr\\\":[1,2]}\");\n"
            + "    print(root.field(\"n\").asInt());\n"
            + "    print(root.field(\"s\").asString());\n"
            + "    print(root.field(\"arr\").size());\n"
            + "    print(Json.stringify(root));\n"
            + "}\n";

    private static final String FORMAT_EXPECTED = String.join("\n",
            "aGVsbG8=", "hello", "4142", "a+b%2Bc", "1", "a#b#c", "x=12",
            "42", "zlang", "2", "{\"n\":42,\"s\":\"zlang\",\"ok\":true,\"arr\":[1,2]}");

    @Test
    void codecRegexAndJsonDualModeParity() throws IOException {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();

        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(interpreted::add);
        engine.loadLibrary(library);
        engine.loadSource(FORMAT_SOURCE);
        engine.runMain();
        assertEquals(FORMAT_EXPECTED, String.join("\n", interpreted), "源码直跑输出不符");

        List<String> compiled = new ArrayList<>();
        NativeRegistry natives = NativeRegistry.standard();
        Ast.Program program = Parser.parse(FORMAT_SOURCE);
        Sema.check(program, library.signatures(), natives);
        Bytecode.ProgramCode code = Compiler.compile(program, natives, library.signatures());
        ObjectStore table = new ObjectStore();
        new Vm(code, compiled::add, null, () -> table, natives, library.classes()).runMain(new ArrayList<>());
        assertEquals(FORMAT_EXPECTED, String.join("\n", compiled), "编译执行输出不符");
    }

    @Test
    void httpGetPostStatusDownloadAndUri(@TempDir Path root) throws IOException {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        try (LocalHttpServer server = new LocalHttpServer()) {
            String source = "import std.net.HttpClient;\n"
                    + "import std.net.Uri;\n"
                    + "import std.io.Files;\n"
                    + "public static void main() {\n"
                    + "    String base = \"http://127.0.0.1:" + server.port() + "\";\n"
                    + "    print(HttpClient.get(base + \"/hello\"));\n"
                    + "    print(HttpClient.status(base + \"/hello\"));\n"
                    + "    print(HttpClient.post(base + \"/echo\", \"payload\", \"text/plain\"));\n"
                    + "    print(HttpClient.download(base + \"/download\", \"dl/data.txt\"));\n"
                    + "    print(Files.readString(\"dl/data.txt\"));\n"
                    + "    Uri u = Uri.of(\"https://example.com:8443/a/b?x=1&y=hello%20world\");\n"
                    + "    print(u.scheme());\n"
                    + "    print(u.host());\n"
                    + "    print(u.port());\n"
                    + "    print(u.path());\n"
                    + "    print(u.param(\"y\"));\n"
                    + "}\n";
            String expected = String.join("\n",
                    "hello from z", "200", "echo:payload", "11", "downloaded!",
                    "https", "example.com", "8443", "/a/b", "hello world");
            List<String> interpreted = new ArrayList<>();
            ZEngine engine = ZEngine.withCapabilities(interpreted::add, root, null, true);
            engine.loadLibrary(library);
            engine.loadSource(source);
            engine.runMain();
            assertEquals(expected, String.join("\n", interpreted), "HTTP 源码直跑输出不符");
            assertEquals("downloaded!", new String(Files.readAllBytes(root.resolve("dl/data.txt")),
                    StandardCharsets.UTF_8));

            List<String> compiled = new ArrayList<>();
            NativeRegistry natives = NativeRegistry.withCapabilities(null, root, null, true);
            Ast.Program program = Parser.parse(source);
            Sema.check(program, library.signatures(), NativeRegistry.standard());
            Bytecode.ProgramCode code = Compiler.compile(program, natives, library.signatures());
            new Vm(code, compiled::add, null, () -> new ObjectStore(), natives, library.classes())
                    .runMain(new ArrayList<>());
            assertEquals(expected, String.join("\n", compiled), "HTTP 编译执行输出不符");
        }
    }

    @Test
    void networkAndDownloadRequireAuthorization(@TempDir Path root) throws IOException {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        String source = "import std.net.HttpClient;\n"
                + "public static void main() { print(HttpClient.get(\"http://127.0.0.1:1/\")); }\n";
        List<String> out = new ArrayList<>();
        ZEngine safe = ZEngine.withFileSystem(out::add, root);
        safe.loadLibrary(library);
        safe.loadSource(source);
        assertThrows(SecurityException.class, safe::runMain, "未授权网络必须拒绝");

        String download = "import std.net.HttpClient;\n"
                + "public static void main() { HttpClient.download(\"http://127.0.0.1:1/\", \"../escape.txt\"); }\n";
        ZEngine granted = ZEngine.withCapabilities(out::add, root, null, true);
        granted.loadLibrary(library);
        granted.loadSource(download);
        assertThrows(SecurityException.class, granted::runMain, "下载路径禁止越出授权目录");
    }

    /** 极简本地 HTTP 服务，仅用 JDK 标准库，避免依赖可选模块。 */
    private static final class LocalHttpServer implements AutoCloseable {
        private final ServerSocket server;
        private final Thread thread;
        private volatile boolean running = true;

        LocalHttpServer() throws IOException {
            this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            this.thread = new Thread(this::serve, "zlang-local-http");
            this.thread.setDaemon(true);
            this.thread.start();
        }

        int port() { return server.getLocalPort(); }

        private void serve() {
            while (running) {
                try (Socket socket = server.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(
                            socket.getInputStream(), StandardCharsets.UTF_8));
                    String requestLine = in.readLine();
                    if (requestLine == null) continue;
                    String[] parts = requestLine.split(" ");
                    String method = parts[0];
                    String path = parts[1];
                    int len = 0;
                    String header;
                    while ((header = in.readLine()) != null && !header.isEmpty()) {
                        if (header.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                            len = Integer.parseInt(header.substring(15).trim());
                        }
                    }
                    char[] body = new char[len];
                    if (len > 0) in.read(body);
                    String response;
                    if ("/hello".equals(path) || "/".equals(path)) response = "hello from z";
                    else if ("/echo".equals(path) && "POST".equals(method)) response = "echo:" + new String(body);
                    else if ("/download".equals(path)) response = "downloaded!";
                    else response = "not found";
                    send(socket, response);
                } catch (IOException ignored) {
                    if (running) break;
                }
            }
        }

        private static void send(Socket socket, String response) throws IOException {
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            String head = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: text/plain; charset=UTF-8\r\n"
                    + "Content-Length: " + bytes.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = socket.getOutputStream();
            out.write(head.getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
        }

        @Override public void close() throws IOException {
            running = false;
            server.close();
        }
    }
}
