package z.test;

import org.junit.jupiter.api.Test;
import z.compiler.Bytecode;
import z.compiler.Compiler;
import z.compiler.Zbc3;
import z.compiler.ZbcLibrary;
import z.engine.ZEngine;
import z.lang.Parser;
import z.lang.Sema;
import z.lang.ast.Ast;
import z.runtime.Interpreter;
import z.runtime.NativeRegistry;
import z.vm.Vm;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** @interface 声明、@Override/@Deprecated 编译期校验、ZBC3 元数据与运行期读取。 */
class AnnotationTest {

    private static final String SOURCE =
            "@interface Tag {\n" +
            "  String name();\n" +
            "  int level() default 1;\n" +
            "}\n" +
            "@Tag(name = \"api\", level = 3)\n" +
            "public class Base {\n" +
            "  @Deprecated\n" +
            "  public int old() { return 1; }\n" +
            "  public int value() { return 10; }\n" +
            "}\n" +
            "public class Child extends Base {\n" +
            "  @Override\n" +
            "  public int value() { return 20; }\n" +
            "}\n" +
            "public static void main() {\n" +
            "  print(annotation.classAnnotations(\"Base\").length);\n" +
            "  print(annotation.hasClass(\"Base\", \"Tag\"));\n" +
            "  print(annotation.value(\"Base\", \"Tag\", \"name\"));\n" +
            "  print(annotation.value(\"Base\", \"Tag\", \"level\"));\n" +
            "  print(annotation.hasMethod(\"Base\", \"old\", \"Deprecated\"));\n" +
            "  print(annotation.hasMethod(\"Child\", \"value\", \"Override\"));\n" +
            "}\n";

    private static final List<String> EXPECTED = Arrays.asList(
            "1", "true", "api", "3", "true", "true");

    @Test
    void compilerAndInterpreterSupportRuntimeMetadata() throws Exception {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Bytecode.ProgramCode code = Compiler.compile(program);
        Bytecode.ClassCode base = code.classes.get("Base");
        assertEquals("api", base.annotations.get("Tag").get("name"));
        assertEquals(3, ((Number) base.annotations.get("Tag").get("level")).intValue());
        assertTrue(base.methods.get("old()").annotations.containsKey("Deprecated"));
        assertTrue(code.classes.get("Child").methods.get("value()").annotations.containsKey("Override"));

        Bytecode.ClassCode restored = Zbc3.readClass(Zbc3.writeClass(base));
        assertEquals("api", restored.annotations.get("Tag").get("name"));
        assertEquals(3, ((Number) restored.annotations.get("Tag").get("level")).intValue());
        assertTrue(restored.methods.get("old()").annotations.containsKey("Deprecated"));

        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(out::add);
        engine.loadSource(SOURCE);
        engine.runMain();
        assertEquals(EXPECTED, out);
    }

    @Test
    void zbc3SignaturePreservesAnnotationsAndEngineReadsLibraryMetadata() throws Exception {
        Ast.Program program = Parser.parse(SOURCE);
        Sema.check(program);
        Bytecode.ClassCode base = Zbc3.readClass(Zbc3.writeClass(Compiler.compile(program).classes.get("Base")));
        Ast.ClassDecl signature = Zbc3.signature(base);
        assertEquals(1, signature.annotations.size());
        assertEquals("Tag", signature.annotations.get(0).name);
        assertTrue(signature.methods.stream().anyMatch(m -> m.name.equals("old")
                && m.annotations.stream().anyMatch(a -> a.name.equals("Deprecated"))));

        ZbcLibrary library = ZbcLibrary.loadPath(Paths.get("build/stdlib/lib"));
        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(out::add);
        engine.loadLibrary(library);
        engine.loadSource(
                "import std.reflect.Annotations;\n" +
                "public static void main() {\n" +
                "  print(Annotations.hasClass(\"std.util.Counter\", \"Deprecated\"));\n" +
                "  print(Annotations.classNames().length > 0);\n" +
                "}\n");
        engine.runMain();
        assertEquals(Arrays.asList("false", "true"), out);
    }

    @Test
    void compileTimeChecksRejectInvalidAnnotations() {
        assertThrows(IllegalArgumentException.class, () -> Sema.check(Parser.parse(
                "@interface Mark { String value(); }\n" +
                "@Mark\n" +
                "public class Bad {}\n" +
                "public static void main() {}\n")));
        assertThrows(IllegalArgumentException.class, () -> Sema.check(Parser.parse(
                "@interface Mark { String value(); }\n" +
                "@Mark(unknown = \"x\")\n" +
                "public class Bad {}\n" +
                "public static void main() {}\n")));
        assertThrows(IllegalArgumentException.class, () -> Sema.check(Parser.parse(
                "public class Base { public int value() { return 1; } }\n" +
                "public class Child extends Base {\n" +
                "  @Override\n" +
                "  public int missing() { return 2; }\n" +
                "}\n" +
                "public static void main() {}\n")));
        assertThrows(IllegalArgumentException.class, () -> Sema.check(Parser.parse(
                "@NoSuchAnnotation\n" +
                "public class Bad {}\n" +
                "public static void main() {}\n")));
    }

    @Test
    void annotationDefaultsAndArrayValuesRoundTrip() throws Exception {
        String src =
                "@interface Tags {\n" +
                "  String[] names() default {\"a\", \"b\"};\n" +
                "  int level() default 2;\n" +
                "}\n" +
                "@Tags(level = 5)\n" +
                "public class Config {}\n" +
                "public static void main() {\n" +
                "  print(annotation.value(\"Config\", \"Tags\", \"names\"));\n" +
                "  print(annotation.value(\"Config\", \"Tags\", \"level\"));\n" +
                "}\n";
        Ast.Program program = Parser.parse(src);
        Sema.check(program);
        Bytecode.ClassCode cfg = Zbc3.readClass(Zbc3.writeClass(Compiler.compile(program).classes.get("Config")));
        Bytecode.ClassCode tags = Zbc3.readClass(Zbc3.writeClass(Compiler.compile(program).classes.get("Tags")));
        assertEquals(Arrays.asList("a", "b"), Arrays.asList((Object[]) tags.annotationDefaults.get("names")));
        assertEquals(5, ((Number) cfg.annotations.get("Tags").get("level")).intValue());

        List<String> out = new ArrayList<>();
        ZEngine engine = ZEngine.withOutput(out::add);
        engine.loadSource(src);
        engine.runMain();
        assertEquals(Arrays.asList("[a, b]", "5"), out);
    }
}
