package z.compiler.codegen;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/** 将 ZbcProgram 序列化为 .zbc 二进制文件（大端）。 */
public final class ClassFileWriter {
    public static final int MAGIC = 0x5A424331; // "ZBC1"
    public static final int VERSION = 1;

    public static void write(ZbcProgram program, String path) throws IOException {
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(path)))) {
            out.writeInt(MAGIC);
            out.writeShort(VERSION);
            out.writeShort(program.cp.count());
            program.cp.write(out);

            out.writeShort(program.classes.size());
            for (z.compiler.format.ClassInfo c : program.classes) c.write(out);

            out.writeShort(program.functions.size());
            for (z.compiler.format.MethodInfo f : program.functions) f.write(out);

            out.writeShort(program.entryIdx);
            out.flush();
        }
    }
}
