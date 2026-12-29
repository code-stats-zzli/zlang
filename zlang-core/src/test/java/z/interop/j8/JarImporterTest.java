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
}
