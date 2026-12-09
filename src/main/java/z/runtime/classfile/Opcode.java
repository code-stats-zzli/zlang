package z.runtime.classfile;

/** Z 字节码操作码（zvm 独立副本，zvm 不依赖 zc 源码，契约只有 .zbc）。 */
public final class Opcode {
    public static final int NOP        = 0x00;
    public static final int ICONST_0   = 0x01;
    public static final int ICONST_1   = 0x02;
    public static final int ICONST_2   = 0x03;
    public static final int ICONST_3   = 0x04;
    public static final int ICONST_4   = 0x05;
    public static final int ICONST_5   = 0x06;
    public static final int ICONST_M1  = 0x07;
    public static final int BIPUSH     = 0x08;
    public static final int LDC        = 0x09;
    public static final int ILOAD      = 0x0A;
    public static final int ISTORE     = 0x0B;
    public static final int ALOAD      = 0x0C;
    public static final int ASTORE     = 0x0D;
    public static final int GETFIELD   = 0x0E;
    public static final int PUTFIELD   = 0x0F;
    public static final int GETSTATIC  = 0x10;
    public static final int PUTSTATIC  = 0x11;
    public static final int IADD       = 0x12;
    public static final int ISUB       = 0x13;
    public static final int IMUL       = 0x14;
    public static final int IDIV       = 0x15;
    public static final int IREM       = 0x16;
    public static final int INEG       = 0x17;
    public static final int GOTO       = 0x18;
    public static final int IFEQ       = 0x19;
    public static final int IFNE       = 0x1A;
    public static final int IF_ICMPEQ  = 0x1B;
    public static final int IF_ICMPNE  = 0x1C;
    public static final int IF_ICMPLT  = 0x1D;
    public static final int IF_ICMPLE  = 0x1E;
    public static final int IF_ICMPGT  = 0x1F;
    public static final int IF_ICMPGE  = 0x20;
    public static final int CALLVIRT   = 0x21;
    public static final int CALL       = 0x22;
    public static final int NEW        = 0x23;
    public static final int PRINT_INT  = 0x24;
    public static final int PRINT_BOOL = 0x25;
    public static final int RETURN     = 0x26;
    public static final int IRETURN    = 0x27;
    public static final int ARETURN    = 0x28;
    public static final int POP        = 0x29;
    public static final int DUP        = 0x2A;

    private Opcode() {}
}
