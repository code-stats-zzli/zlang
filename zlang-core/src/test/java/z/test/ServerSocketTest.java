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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 服务端 Socket：std.net.ServerSocket 双模式一致与网络授权边界。 */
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
                int port = -1;
                long deadline = System.currentTimeMillis() + 5000L;
                while (port < 0 && System.currentTimeMillis() < deadline) {
                    synchronized (out) {
                        for (String line : out) {
                            if (line.matches("\\d+")) {
                                port = Integer.parseInt(line);
                                break;
                            }
                        }
                    }
                    if (port < 0) Thread.sleep(20L);
                }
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

        if (compiled) {
            NativeRegistry natives = NativeRegistry.withCapabilities(null, root, null, true);
            Ast.Program program = Parser.parse(ECHO_SOURCE);
            Sema.check(program, library.signatures(), natives);
            Bytecode.ProgramCode code = Compiler.compile(program, natives, library.signatures());
            new Vm(code, out::add, null, () -> new ObjectStore(), natives, library.classes())
                    .runMain(new ArrayList<>());
        } else {
            ZEngine engine = ZEngine.withCapabilities(out::add, root, null, true);
            engine.loadLibrary(library);
            engine.loadSource(ECHO_SOURCE);
            engine.runMain();
        }
        client.join(6000L);
        if (failure.get() != null) throw new AssertionError("客户端回环失败", failure.get());
        assertEquals("ping", echoed.get(), "服务端回显内容不符");
        return String.join("\n", out);
    }
}
