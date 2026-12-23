package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.Zbc3;
import z.compiler.ZbcLibrary;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.NativeRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Java 8 受检异常强制检查：throw、调用传播、catch、重写约束与跨 .zbc 签名。 */
class CheckedExceptionsTest {
    private static final String POSITIVE = ""
            + "import std.lang.IOException;\n"
            + "public class Checked {\n"
            + "    public static void risky() throws IOException { throw new IOException(\"boom\"); }\n"
            + "    public static void propagate() throws IOException { risky(); }\n"
            + "    public static void caught() {\n"
            + "        try { risky(); } catch (IOException e) { System.out.println(\"caught\"); }\n"
            + "    }\n"
            + "    public static void unchecked() { throw new IllegalArgumentException(\"ok\"); }\n"
            + "}\n"
            + "public static void main() {\n"
            + "    Checked.caught();\n"
            + "    Checked.unchecked();\n"
            + "}\n";

    private static void check(String src) throws Exception {
        Sema.check(Parser.parse(src), ZbcLibrary.standard().signatures(), NativeRegistry.standard());
    }

    @Test
    void checkedExceptionPropagationAndCatchAreAccepted() throws Exception {
        assertDoesNotThrow(() -> check(POSITIVE));
    }

    @Test
    void throwingCheckedExceptionWithoutDeclarationIsRejected() {
        String src = "import std.lang.IOException;\n"
                + "public static void main() { throw new IOException(\"boom\"); }\n";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> check(src));
        assertTrue(error.getMessage().contains("未处理的受检异常"), error.getMessage());
    }

    @Test
    void callingThrowingMethodWithoutHandlingIsRejected() {
        String src = "import std.lang.IOException;\n"
                + "public class A { public static void risky() throws IOException { throw new IOException(\"x\"); } }\n"
                + "public static void main() { A.risky(); }\n";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> check(src));
        assertTrue(error.getMessage().contains("未处理的受检异常"), error.getMessage());
    }

    @Test
    void overridingCannotBroadenCheckedThrows() {
        String src = "import std.lang.IOException;\n"
                + "public class Base { public void run() {} }\n"
                + "public class Sub extends Base { public void run() throws IOException { throw new IOException(\"x\"); } }\n"
                + "public static void main() {}\n";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> check(src));
        assertTrue(error.getMessage().contains("父类未声明的受检异常"), error.getMessage());
    }

    @Test
    void throwsClauseIsPersistedInZbc3Signature() throws Exception {
        String libSrc = "import std.lang.IOException;\n"
                + "public class Thrower {\n"
                + "    public static void risky() throws IOException { throw new IOException(\"x\"); }\n"
                + "}\n";
        Ast.Program libAst = Parser.parse(libSrc);
        Sema.checkLibrary(libAst, ZbcLibrary.standard().signatures(), NativeRegistry.standard());
        Bytecode.ProgramCode compiled = Compiler.compile(libAst, NativeRegistry.standard(),
                ZbcLibrary.standard().signatures());
        byte[] bytes = Zbc3.writeClass(compiled.classes.get("Thrower"));
        Ast.ClassDecl restored = Zbc3.signature(Zbc3.readClass(bytes));
        assertTrue(restored.methods.get(0).throwsTypes.contains("IOException")
                        || restored.methods.get(0).throwsTypes.contains("std.lang.IOException"),
                "throws 声明应写入 .zbc: " + restored.methods.get(0).throwsTypes);

        String caller = "import Thrower;\n"
                + "public static void main() { Thrower.risky(); }\n";
        List<Ast.ClassDecl> external = new ArrayList<>(ZbcLibrary.standard().signatures());
        external.add(restored);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> Sema.check(Parser.parse(caller), external, NativeRegistry.standard()));
        assertTrue(error.getMessage().contains("未处理的受检异常"), error.getMessage());
    }
}
