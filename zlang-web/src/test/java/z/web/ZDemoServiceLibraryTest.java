package z.web;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Web 演示台挂载 .zbc 类库：白名单清单与会话级加载。 */
class ZDemoServiceLibraryTest {

    @SuppressWarnings("unchecked")
    @Test
    void libraryInfoListsStdlib() {
        ZDemoService service = new ZDemoService();
        List<Map<String, Object>> libs =
                (List<Map<String, Object>>) service.libraryInfo().get("libraries");
        assertTrue(libs.stream().anyMatch(lib -> "stdlib".equals(lib.get("id"))));
    }

    @SuppressWarnings("unchecked")
    @Test
    void loadsStdlibIntoSession() throws Exception {
        ZDemoService service = new ZDemoService();
        Path lib = Paths.get(System.getProperty("user.dir", "."), "build/stdlib/lib").toAbsolutePath().normalize();
        Assumptions.assumeTrue(Files.isDirectory(lib), "标准库尚未构建，跳过挂载验证");
        String session = service.newSession();
        Map<String, Object> result = service.loadLibrary(session, "stdlib");
        assertEquals(Boolean.TRUE, result.get("loaded"));
        List<String> classes = (List<String>) result.get("classes");
        assertTrue(classes.contains("std.util.Counter"), String.valueOf(classes));
    }

    @Test
    void rejectsUnknownLibraryId() {
        ZDemoService service = new ZDemoService();
        String session = service.newSession();
        assertThrows(IllegalArgumentException.class, () -> service.loadLibrary(session, "anywhere"));
    }
}
