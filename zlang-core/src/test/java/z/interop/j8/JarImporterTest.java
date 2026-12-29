package z.interop.j8;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class JarImporterTest {
    private static final String SAMPLE = "../examples/j8/j8-demo.jar";

    @Test public void inspectJava8SampleJar() throws Exception {
        if (!Files.isRegularFile(Paths.get(SAMPLE))) return;
        JarImporter.JarInfo info = JarImporter.inspect(Paths.get(SAMPLE));
        assertEquals(JarImporter.JAVA8_MAJOR, info.classVersion);
        assertEquals("j8demo.J8Demo", info.declaredMainClass);
        assertTrue(info.classes.contains("j8demo.J8Demo"));
        assertTrue(info.mainClasses.contains("j8demo.J8Demo"));
        assertTrue(info.format().contains("Java 8"));
    }

    @Test public void inspectJava7AndBelowJarAsSupported() throws Exception {
        java.nio.file.Path jar = Paths.get(SAMPLE).getParent().resolve("j7-demo.jar");
        if (!Files.isRegularFile(jar)) return;
        JarImporter.JarInfo info = JarImporter.inspect(jar);
        assertEquals(51, info.classVersion);
        assertTrue(JarImporter.isSupportedMajor(info.classVersion));
        assertTrue(info.format().contains("Java 8 及以下"), info.format());
        assertTrue(info.diagnostics.stream().noneMatch(d -> d.contains("仅支持")),
                "Java 7 class 不应报版本不支持: " + info.diagnostics);
    }

    @Test public void inspectRejectsMajorAboveJava8() throws Exception {
        java.nio.file.Path jar = Paths.get(SAMPLE).getParent().resolve("j8-incompatible.jar");
        if (!Files.isRegularFile(jar)) return;
        JarImporter.JarInfo info = JarImporter.inspect(jar);
        assertTrue(JarImporter.isSupportedMajor(JarImporter.JAVA8_MAJOR));
        assertTrue(!JarImporter.isSupportedMajor(info.classVersion));
        assertTrue(info.diagnostics.stream().anyMatch(d -> d.contains("major ≤ 52")),
                "高于 Java 8 应给出明确诊断: " + info.diagnostics);
    }
}
