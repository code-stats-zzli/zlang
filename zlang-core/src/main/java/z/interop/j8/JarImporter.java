package z.interop.j8;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.zip.ZipException;

/**
 * Java 8 jar 导入检查器（TSL-J8 P0）。
 *
 * <p>只做只读检查：校验 class 文件版本为 Java 8 及以下（major ≤ 52），解析常量池与
 * {@code public static void main(String[])} 入口，输出结构化诊断。不加载 JVM
 * 类到执行器，也不引入第二套对象堆；字节码到 Z AST 的转换由后续阶段实现。</p>
 */
public final class JarImporter {
    /** Java 8 及以下支持的最高 class 主版本号（major ≤ 52）。 */
    public static final int JAVA8_MAJOR = 52;

    /** Java 8 及以下（major ≤ 52）均受支持，高于 52 的 class 版本拒绝导入。 */
    public static boolean isSupportedMajor(int major) {
        return major > 0 && major <= JAVA8_MAJOR;
    }
    private static final int ACC_PUBLIC = 0x0001;
    private static final int ACC_STATIC = 0x0008;
    private static final String MAIN_DESC = "([Ljava/lang/String;)V";

    private JarImporter() {}

    public static final class JarInfo {
        public final Path jar;
        public final String declaredMainClass;
        public final int classVersion;
        public final List<String> classes;
        public final List<String> mainClasses;
        public final List<String> diagnostics;

        JarInfo(Path jar, String declaredMainClass, int classVersion, List<String> classes,
                List<String> mainClasses, List<String> diagnostics) {
            this.jar = jar;
            this.declaredMainClass = declaredMainClass;
            this.classVersion = classVersion;
            this.classes = Collections.unmodifiableList(classes);
            this.mainClasses = Collections.unmodifiableList(mainClasses);
            this.diagnostics = Collections.unmodifiableList(diagnostics);
        }

        public String format() {
            StringBuilder sb = new StringBuilder();
            sb.append("TSL-J8 jar 检查: ").append(jar).append('\n');
            sb.append("  class 版本: major=").append(classVersion)
                    .append(isSupportedMajor(classVersion) ? " (Java 8 及以下)" : " (高于 Java 8)").append('\n');
            sb.append("  Manifest Main-Class: ")
                    .append(declaredMainClass == null ? "<未声明>" : declaredMainClass).append('\n');
            sb.append("  类数量: ").append(classes.size()).append('\n');
            for (String c : classes) sb.append("    - ").append(c).append('\n');
            sb.append("  main 入口: ");
            if (mainClasses.isEmpty()) {
                sb.append("<未找到 public static void main(String[])>\n");
            } else {
                sb.append('\n');
                for (String c : mainClasses) sb.append("    - ").append(c).append(".main(String[])\n");
            }
            for (String d : diagnostics) sb.append("  诊断: ").append(d).append('\n');
            return sb.toString();
        }
    }

    /** 读取 jar 内全部 class 并解码为结构化数据（供 P2 字节码 → Z AST 使用）。 */
    public static List<BytecodeDecoder.ClassFile> readClasses(Path path) throws IOException {
        if (path == null || !Files.isRegularFile(path)) {
            throw new IOException("jar 文件不存在: " + path);
        }
        return readClasses(Files.readAllBytes(path));
    }

    /** 从内存字节读取 jar 内全部 class（供 Web / 嵌入式导入，不落盘）。 */
    public static List<BytecodeDecoder.ClassFile> readClasses(byte[] jarBytes) throws IOException {
        if (jarBytes == null || jarBytes.length == 0) {
            throw new IOException("jar 字节为空");
        }
        List<BytecodeDecoder.ClassFile> out = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jarBytes))) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (e.isDirectory() || !e.getName().endsWith(".class")) continue;
                out.add(BytecodeDecoder.decode(readAll(zip)));
            }
        } catch (ZipException e) {
            throw new IOException("不是有效的 jar/zip 文件", e);
        }
        if (out.isEmpty()) throw new IOException("jar 中没有 .class 文件");
        return out;
    }

    public static JarInfo inspect(Path path) throws IOException {
        if (path == null || !Files.isRegularFile(path)) {
            throw new IOException("jar 文件不存在: " + path);
        }
        String mainClass = null;
        int version = 0;
        int maxVersion = 0;
        boolean mixedMajor = false;
        List<String> classes = new ArrayList<>();
        List<String> mainClasses = new ArrayList<>();
        List<String> diagnostics = new ArrayList<>();
        try (JarFile jar = new JarFile(path.toFile())) {
            Manifest mf = jar.getManifest();
            if (mf != null) {
                Attributes attrs = mf.getMainAttributes();
                mainClass = attrs.getValue(Attributes.Name.MAIN_CLASS);
            }
            List<JarEntry> entries = Collections.list(jar.entries());
            for (JarEntry e : entries) {
                if (e.isDirectory() || !e.getName().endsWith(".class")) continue;
                byte[] bytes;
                try (InputStream in = jar.getInputStream(e)) {
                    bytes = readAll(in);
                }
                ClassHeader h = parseHeader(bytes, e.getName());
                if (version == 0) version = h.major;
                if (h.major > maxVersion) maxVersion = h.major;
                if (version != h.major) mixedMajor = true;
                classes.add(h.className);
                if (h.hasMain) mainClasses.add(h.className);
            }
        } catch (ZipException e) {
            throw new IOException("不是有效的 jar/zip 文件: " + path, e);
        }
        Collections.sort(classes);
        Collections.sort(mainClasses);
        if (mixedMajor) {
            diagnostics.add("jar 内 class 版本不一致（最高 major=" + maxVersion + "，支持范围 Java 8 及以下 major ≤ 52）");
        }
        if (maxVersion > JAVA8_MAJOR) {
            diagnostics.add("仅支持 Java 8 及以下 class（major ≤ 52），当前最高 major=" + maxVersion);
        }
        if (mainClass != null && !classes.contains(mainClass)) {
            diagnostics.add("Manifest Main-Class 不在 jar 内: " + mainClass);
        }
        diagnostics.add("TSL-J8：使用 --run-jar <app.jar> 经 Z AST / Z 指令执行");
        return new JarInfo(path, mainClass, maxVersion, classes, mainClasses, diagnostics);
    }

    private static final class ClassHeader {
        String className;
        int major;
        boolean hasMain;
    }

    /** 解析 class 文件头、常量池与方法表，只提取版本、类名与 main 入口。 */
    private static ClassHeader parseHeader(byte[] bytes, String entryName) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        ClassHeader h = new ClassHeader();
        int magic = in.readInt();
        if (magic != 0xCAFEBABE) {
            throw new IOException("非法 class 魔数: " + entryName);
        }
        in.readUnsignedShort(); // minor
        h.major = in.readUnsignedShort();
        int cpCount = in.readUnsignedShort();
        String[] utf8 = new String[cpCount];
        int[] classNameIndex = new int[cpCount];
        for (int i = 1; i < cpCount; i++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1: utf8[i] = in.readUTF(); break;
                case 3: case 4: in.readInt(); break;
                case 5: case 6: in.readLong(); i++; break;
                case 7: case 8: case 16: case 19: case 20:
                    int idx = in.readUnsignedShort();
                    if (tag == 7) classNameIndex[i] = idx;
                    break;
                case 9: case 10: case 11: case 12: case 17: case 18:
                    in.readUnsignedShort(); in.readUnsignedShort(); break;
                case 15: in.readUnsignedByte(); in.readUnsignedShort(); break;
                default: throw new IOException("未知常量池标签 " + tag + " @ " + entryName);
            }
        }
        int access = in.readUnsignedShort();
        int thisClass = in.readUnsignedShort();
        int superClass = in.readUnsignedShort();
        if (thisClass > 0 && thisClass < cpCount && classNameIndex[thisClass] > 0) {
            String raw = utf8[classNameIndex[thisClass]];
            h.className = raw == null ? entryName : raw.replace('/', '.');
        } else {
            h.className = entryName.substring(0, entryName.length() - 6).replace('/', '.');
        }
        int interfaces = in.readUnsignedShort();
        skipFully(in, interfaces * 2L);
        int fields = in.readUnsignedShort();
        for (int i = 0; i < fields; i++) skipMember(in);
        int methods = in.readUnsignedShort();
        for (int i = 0; i < methods; i++) {
            int mAccess = in.readUnsignedShort();
            int nameIdx = in.readUnsignedShort();
            int descIdx = in.readUnsignedShort();
            skipAttributes(in);
            if ((mAccess & ACC_PUBLIC) != 0 && (mAccess & ACC_STATIC) != 0
                    && "main".equals(utf8[nameIdx]) && MAIN_DESC.equals(utf8[descIdx])) {
                h.hasMain = true;
            }
        }
        return h;
    }

    private static void skipMember(DataInputStream in) throws IOException {
        in.readUnsignedShort();
        in.readUnsignedShort();
        in.readUnsignedShort();
        skipAttributes(in);
    }

    private static void skipAttributes(DataInputStream in) throws IOException {
        int count = in.readUnsignedShort();
        for (int i = 0; i < count; i++) {
            in.readUnsignedShort();
            long len = in.readInt() & 0xFFFFFFFFL;
            skipFully(in, len);
        }
    }

    private static void skipFully(DataInputStream in, long n) throws IOException {
        long left = n;
        while (left > 0) {
            long skipped = in.skip(left);
            if (skipped <= 0) {
                if (in.read() < 0) throw new IOException("class 文件意外结束");
                left--;
            } else {
                left -= skipped;
            }
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    /** 便捷入口：打印 jar 检查报告。 */
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("用法: z.interop.j8.JarImporter <app.jar>");
            System.exit(1);
        }
        System.out.print(inspect(java.nio.file.Paths.get(args[0])).format());
    }
}
