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

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 服务端 Socket：std.net.ServerSocket/Socket 双模式一致、增量读取与授权边界。 */
class ServerSocketTest {

    private static final String ECHO_SOURCE = "import std.net.ServerSocket;\n"
            + "import std.net.Socket;\n"
            + "import std.codec.Charsets;\n"
            + "public static void main() {\n"
            + "    ServerSocket server = new ServerSocket(\"127.0.0.1\", 0);\n"
            + "    print(server.port());\n"
            + "    Socket client = null;\n"
            + "    while (client == null) { client = server.accept(); }\n"
            + "    byte[] buf = client.read(4);\n"
            + "    client.write(buf);\n"
            + "    print(Charsets.utf8String(buf));\n"
            + "    client.close();\n"
            + "    server.close();\n"
            + "}\n";

    private static final String PARTIAL_SOURCE = "import std.net.ServerSocket;\n"
            + "import std.net.Socket;\n"
            + "import std.codec.Charsets;\n"
            + "public static void main() {\n"
            + "    ServerSocket server = new ServerSocket(\"127.0.0.1\", 0);\n"
            + "    print(server.port());\n"
            + "    Socket client = null;\n"
            + "    while (client == null) { client = server.accept(); }\n"
            + "    client.setTimeout(600);\n"
            + "    int total = 0;\n"
            + "    int empty = 0;\n"
            + "    int first = 0;\n"
            + "    boolean firstRead = true;\n"
            + "    String all = \"\";\n"
            + "    while (total < 14 && empty < 3) {\n"
            + "        byte[] chunk = client.readSome(256);\n"
            + "        if (firstRead) { first = chunk.length; firstRead = false; }\n"
            + "        if (chunk.length == 0) empty = empty + 1;\n"
            + "        else empty = 0;\n"
            + "        total = total + chunk.length;\n"
            + "        all = all.concat(Charsets.utf8String(chunk));\n"
            + "    }\n"
            + "    print(first);\n"
            + "    print(total);\n"
            + "    print(all);\n"
            + "    client.close();\n"
            + "    server.close();\n"
            + "}\n";

    private static final String TIMEOUT_SOURCE = "import std.net.ServerSocket;\n"
            + "import std.net.Socket;\n"
            + "public static void main() {\n"
            + "    ServerSocket server = new ServerSocket(\"127.0.0.1\", 0);\n"
            + "    print(server.port());\n"
            + "    Socket client = null;\n"
            + "    while (client == null) { client = server.accept(); }\n"
            + "    client.setTimeout(250);\n"
            + "    print(client.readSome(64).length);\n"
            + "    client.close();\n"
            + "    server.close();\n"
            + "}\n";

    @Test
    void serverSocketEchoIsConsistentAcrossModes(@TempDir Path root) throws Exception {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        String interpreted = runWithClient(library, root, false);
        String compiled = runWithClient(library, root, true);
        String[] iLines = interpreted.split("\n");
        String[] cLines = compiled.split("\n");
        assertEquals(2, iLines.length, "解释模式应输出端口与回显两行");
        assertEquals(2, cLines.length, "编译模式应输出端口与回显两行");
        assertTrue(iLines[0].matches("\\d+") && cLines[0].matches("\\d+"), "应打印实际监听端口");
        assertEquals("ping", iLines[1], "解释模式回显不符");
        assertEquals("ping", cLines[1], "编译模式回显不符");
    }

    @Test
    void socketReadSomeReturnsPartialData(@TempDir Path root) throws Exception {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        String interpreted = runPartialWithClient(library, root, false);
        String compiled = runPartialWithClient(library, root, true);
        String[] iLines = interpreted.split("\n");
        String[] cLines = compiled.split("\n");
        assertEquals(4, iLines.length, "解释模式应输出端口、首段长度、总长度与内容");
        assertEquals(4, cLines.length, "编译模式应输出端口、首段长度、总长度与内容");
        assertTrue(Integer.parseInt(iLines[1]) > 0 && Integer.parseInt(iLines[1]) < 14,
                "首段应提前返回而非等待全部数据: " + String.join("/", iLines));
        assertTrue(Integer.parseInt(cLines[1]) > 0 && Integer.parseInt(cLines[1]) < 14,
                "编译模式首段应提前返回: " + String.join("/", cLines));
        assertEquals("14", iLines[2], "解释模式应完整收到两段请求: " + String.join("/", iLines));
        assertEquals("14", cLines[2], "编译模式应完整收到两段请求");
        assertEquals("GET / HTTP/1.1", iLines[3], "解释模式内容应与发送顺序一致");
        assertEquals("GET / HTTP/1.1", cLines[3], "编译模式内容应与发送顺序一致");
    }

    @Test
    void socketReadSomeTimeoutReturnsEmpty(@TempDir Path root) throws Exception {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        String interpreted = runTimeoutWithClient(library, root, false);
        String compiled = runTimeoutWithClient(library, root, true);
        String[] iLines = interpreted.split("\n");
        String[] cLines = compiled.split("\n");
        assertEquals(2, iLines.length, "解释模式应输出端口与超时长度");
        assertEquals("0", iLines[1], "解释模式无数据超时应返回空数组");
        assertEquals(iLines[1], cLines[1], "编译模式超时行为应一致");
    }

    @Test
    void serverSocketRequiresNetworkAuthorization(@TempDir Path root) throws Exception {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        String source = "import std.net.ServerSocket;\n"
                + "public static void main() { new ServerSocket(\"127.0.0.1\", 0); }\n";
        List<String> out = new ArrayList<>();
        ZEngine safe = ZEngine.withFileSystem(out::add, root);
        safe.loadLibrary(library);
        safe.loadSource(source);
        assertThrows(SecurityException.class, safe::runMain, "服务端监听必须要求 --net 授权");
    }

    private static String runWithClient(ZbcLibrary library, Path root, boolean compiled) throws Exception {
        List<String> out = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<String> echoed = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread client = new Thread(() -> {
            try {
                int port = waitForPort(out, 5000L);
                try (java.net.Socket socket = new java.net.Socket("127.0.0.1", port)) {
                    socket.setSoTimeout(5000);
                    socket.getOutputStream().write("ping".getBytes(StandardCharsets.UTF_8));
                    socket.getOutputStream().flush();
                    byte[] buf = new byte[4];
                    int total = 0;
                    while (total < buf.length) {
                        int n = socket.getInputStream().read(buf, total, buf.length - total);
                        if (n < 0) break;
                        total += n;
                    }
                    echoed.set(new String(buf, 0, total, StandardCharsets.UTF_8));
                }
            } catch (Throwable t) {
                failure.set(t);
            }
        });
        client.setDaemon(true);
        client.start();
        executeZ(library, root, ECHO_SOURCE, out, compiled);
        client.join(6000L);
        if (failure.get() != null) throw new AssertionError("客户端回环失败", failure.get());
        assertEquals("ping", echoed.get(), "服务端回显内容不符");
        return String.join("\n", out);
    }

    private static String runPartialWithClient(ZbcLibrary library, Path root, boolean compiled) throws Exception {
        List<String> out = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread client = new Thread(() -> {
            try {
                int port = waitForPort(out, 5000L);
                java.net.Socket socket = new java.net.Socket("127.0.0.1", port);
                socket.setSoTimeout(5000);
                socket.getOutputStream().write("GET ".getBytes(StandardCharsets.UTF_8));
                socket.getOutputStream().flush();
                Thread.sleep(200L);
                socket.getOutputStream().write("/ HTTP/1.1".getBytes(StandardCharsets.UTF_8));
                socket.getOutputStream().flush();
                socket.shutdownOutput();
                Thread.sleep(1500L);
                socket.close();
            } catch (Throwable t) {
                failure.set(t);
            }
        });
        client.setDaemon(true);
        client.start();
        executeZ(library, root, PARTIAL_SOURCE, out, compiled);
        client.join(6000L);
        if (failure.get() != null) throw new AssertionError("客户端分段发送失败", failure.get());
        return String.join("\n", out);
    }

    private static String runTimeoutWithClient(ZbcLibrary library, Path root, boolean compiled) throws Exception {
        List<String> out = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread client = new Thread(() -> {
            try {
                int port = waitForPort(out, 5000L);
                java.net.Socket socket = new java.net.Socket("127.0.0.1", port);
                Thread.sleep(1200L);
                socket.close();
            } catch (Throwable t) {
                failure.set(t);
            }
        });
        client.setDaemon(true);
        client.start();
        executeZ(library, root, TIMEOUT_SOURCE, out, compiled);
        client.join(6000L);
        if (failure.get() != null) throw new AssertionError("客户端连接失败", failure.get());
        return String.join("\n", out);
    }

    private static int waitForPort(List<String> out, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            synchronized (out) {
                for (String line : out) {
                    if (line.matches("\\d+")) return Integer.parseInt(line);
                }
            }
            Thread.sleep(20L);
        }
        throw new IllegalStateException("等待 Z 服务端打印端口超时");
    }

    private static void executeZ(ZbcLibrary library, Path root, String source,
                                 List<String> out, boolean compiled) throws Exception {
        if (compiled) {
            NativeRegistry natives = NativeRegistry.withCapabilities(null, root, null, true);
            Ast.Program program = Parser.parse(source);
            Sema.check(program, library.signatures(), natives);
            Bytecode.ProgramCode code = Compiler.compile(program, natives, library.signatures());
            new Vm(code, out::add, null, () -> new ObjectStore(), natives, library.classes())
                    .runMain(new ArrayList<>());
        } else {
            ZEngine engine = ZEngine.withCapabilities(out::add, root, null, true);
            engine.loadLibrary(library);
            engine.loadSource(source);
            engine.runMain();
        }
    }
}
