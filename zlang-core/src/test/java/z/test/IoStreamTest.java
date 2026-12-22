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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** J 阶段：IO 流体系、文件系统与 try-with-resources 双模式一致性测试。 */
class IoStreamTest {

    private static final String IO_SOURCE =
            "import std.io.BufferedReader;\n"
            + "import std.io.BufferedWriter;\n"
            + "import std.io.ByteArrayInputStream;\n"
            + "import std.io.ByteArrayOutputStream;\n"
            + "import std.io.InputStream;\n"
            + "import std.io.OutputStream;\n"
            + "import std.io.File;\n"
            + "import std.io.Files;\n"
            + "import std.io.Path;\n"
            + "import std.io.Stdio;\n"
            + "public static void main() {\n"
            + "    String dir = \"case/io\";\n"
            + "    Files.createDirectories(dir);\n"
            + "    String path = dir + \"/a.txt\";\n"
            + "    try (BufferedWriter w = BufferedWriter.of(path)) {\n"
            + "        w.writeLine(\"line1\");\n"
            + "        w.writeLine(\"second\");\n"
            + "    }\n"
            + "    try (BufferedReader r = BufferedReader.of(path)) {\n"
            + "        print(r.readLine());\n"
            + "        print(r.readLine());\n"
            + "    }\n"
            + "    Files.appendString(path, \"!\");\n"
            + "    print(Files.readString(path));\n"
            + "    ByteArrayOutputStream bos = new ByteArrayOutputStream();\n"
            + "    OutputStream poly = bos;\n"
            + "    poly.write(65);\n"
            + "    poly.write(66);\n"
            + "    byte[] data = bos.toByteArray();\n"
            + "    InputStream bis = new ByteArrayInputStream(data);\n"
            + "    print(bis.read());\n"
            + "    print(bis.read());\n"
            + "    print(bis.read());\n"
            + "    File f = new File(path);\n"
            + "    print(f.getName());\n"
            + "    print(Path.of(dir).resolve(\"b.txt\").toString());\n"
            + "    String[] args = Stdio.args();\n"
            + "    print(args.length);\n"
            + "    print(args[0]);\n"
            + "    try (BufferedWriter w = BufferedWriter.of(dir + \"/boom.txt\")) {\n"
            + "        w.write(\"before\");\n"
            + "        throw new IllegalStateException(\"boom\");\n"
            + "    } catch (IllegalStateException e) {\n"
            + "        print(e.getMessage());\n"
            + "    }\n"
            + "    print(Files.readString(dir + \"/boom.txt\"));\n"
            + "    Files.copy(path, dir + \"/copy.txt\");\n"
            + "    Files.move(dir + \"/copy.txt\", dir + \"/moved.txt\");\n"
            + "    print(Files.exists(dir + \"/moved.txt\") ? 1 : 0);\n"
            + "    String[] names = Files.list(dir);\n"
            + "    print(names.length);\n"
            + "    Files.delete(dir);\n"
            + "}\n";

    private static final String EXPECTED = String.join("\n",
            "line1", "second", "line1\nsecond\n!", "65", "66", "-1",
            "a.txt", "case/io/b.txt", "2", "alpha",
            "boom", "before", "1", "3");

    @Test
    void ioStreamsDualModeParity(@TempDir Path root) throws IOException {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        String[] cliArgs = {"alpha", "42"};

        List<String> interpreted = new ArrayList<>();
        ZEngine engine = ZEngine.withCapabilities(interpreted::add, root, cliArgs);
        engine.loadLibrary(library);
        engine.loadSource(IO_SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, String.join("\n", interpreted), "源码直跑输出不符");

        List<String> compiled = new ArrayList<>();
        NativeRegistry natives = NativeRegistry.withFileSystem(root, cliArgs);
        Ast.Program program = Parser.parse(IO_SOURCE);
        Sema.check(program, library.signatures(), NativeRegistry.standard());
        Bytecode.ProgramCode code = Compiler.compile(program, natives, library.signatures());
        ObjectStore table = new ObjectStore();
        new Vm(code, compiled::add, null, () -> table, natives, library.classes()).runMain(new ArrayList<>());
        assertEquals(EXPECTED, String.join("\n", compiled), "编译执行输出不符");
        assertEquals(root.toAbsolutePath().normalize().toString(), natives.fileSystem().root().toString());
    }

    @Test
    void fileSystemRequiresAuthorizationAndBlocksTraversal(@TempDir Path root) throws IOException {
        ZbcLibrary library = StdlibLibraryTest.buildStdlib();
        String read = "extern String io.fileRead(String path);\n"
                + "public static void main() { print(io.fileRead(\"x.txt\")); }\n";
        List<String> out = new ArrayList<>();
        ZEngine safe = ZEngine.withOutput(out::add);
        safe.loadLibrary(library);
        safe.loadSource(read);
        assertThrows(SecurityException.class, safe::runMain, "未授权文件系统必须拒绝");

        String escape = "extern void io.fileWrite(String path, String text);\n"
                + "public static void main() { io.fileWrite(\"../escape.txt\", \"bad\"); }\n";
        ZEngine granted = ZEngine.withFileSystem(out::add, root);
        granted.loadLibrary(library);
        granted.loadSource(escape);
        assertThrows(SecurityException.class, granted::runMain, "禁止 ../ 路径穿越");
        assertTrue(!java.nio.file.Files.exists(root.getParent().resolve("escape.txt")));
    }
}
