package z.compiler;

/** 单个类的加载结果：带来源归属、只读标记与源码/字节码哈希，可追溯到具体类路径条目。 */
public final class ClassSource {
    public final String fullName;
    public final ClasspathEntry.Origin origin;
    public final boolean readonly;
    public final String sourceHash;
    public final String source;
    public final Bytecode.ClassCode code;
    public final ClasspathEntry from;

    public ClassSource(String fullName, ClasspathEntry.Origin origin, boolean readonly,
                       String sourceHash, String source, Bytecode.ClassCode code,
                       ClasspathEntry from) {
        this.fullName = fullName;
        this.origin = origin;
        this.readonly = readonly;
        this.sourceHash = sourceHash;
        this.source = source;
        this.code = code;
        this.from = from;
    }

    public boolean hasCode() { return code != null; }
    public boolean hasSource() { return source != null; }
}
