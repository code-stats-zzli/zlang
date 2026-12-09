package z.engine.api;

/** 一次源码加载/热重载的摘要，供宿主观察引擎状态。 */
public final class LoadResult {
    public final String mode;
    public final int sourceFiles;
    public final int classes;
    public final int functions;
    public final int reloadCount;

    public LoadResult(String mode, int sourceFiles, int classes, int functions, int reloadCount) {
        this.mode = mode;
        this.sourceFiles = sourceFiles;
        this.classes = classes;
        this.functions = functions;
        this.reloadCount = reloadCount;
    }

    @Override
    public String toString() {
        return "LoadResult{mode='" + mode + "', files=" + sourceFiles
                + ", classes=" + classes + ", functions=" + functions
                + ", reload=" + reloadCount + '}';
    }
}
