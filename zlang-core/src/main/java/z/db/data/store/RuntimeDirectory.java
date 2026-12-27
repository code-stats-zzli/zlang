package z.db.data.store;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 运行目录编排：一个 .zrun 目录就是一轮运行世界。
 * 采用「快照 + 其后命令重放」恢复；一致性以命令日志为准。
 */
public final class RuntimeDirectory {
    public static final String FORMAT_VERSION = "zrun/2";

    public final Path root;
    public final Path catalogDir;
    public final Path dataDir;
    public final CommandLog log;
    public final Snapshot snapshot;
    private final Path meta;
    private final boolean persist;

    public RuntimeDirectory(Path root) {
        this(root, true);
    }

    /** persist=false 时目录仅作逻辑标识，catalog/data/WAL/snapshot 全在内存，不写任何文件。 */
    public RuntimeDirectory(Path root, boolean persist) {
        this.root = root;
        this.persist = persist;
        this.catalogDir = root.resolve("catalog");
        this.dataDir = root.resolve("data");
        this.log = new CommandLog(root, persist);
        this.snapshot = new Snapshot(root, persist);
        this.meta = root.resolve("meta.properties");
    }

    /** 清空运行目录（用于 --fresh 从干净状态开始），保留根目录本身。 */
    public void clear() throws IOException {
        if (!persist || !Files.exists(root)) return;
        if (root.toAbsolutePath().normalize().getNameCount() == 0) {
            throw new IOException("拒绝清空文件系统根目录");
        }
        try (Stream<Path> paths = Files.walk(root)) {
            List<Path> entries = paths.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
            for (Path p : entries) {
                if (!p.equals(root)) Files.deleteIfExists(p);
            }
        }
    }

    public void initialize() throws IOException {
        if (!persist) return;
        Files.createDirectories(catalogDir);
        Files.createDirectories(dataDir);
        if (!Files.isRegularFile(meta)) writeMeta(1);
    }

    private void writeMeta(long seq) throws IOException {
        if (!persist) return;
        Properties props = new Properties();
        props.setProperty("format", FORMAT_VERSION);
        props.setProperty("lastSeq", String.valueOf(seq));
        props.setProperty("createdAt", java.time.Instant.now().toString());
        try (OutputStream out = Files.newOutputStream(meta)) {
            props.store(out, "Z2 runtime directory");
        }
    }

    public void writeMetaLastSeq(long seq) throws IOException {
        writeMeta(seq);
    }

    /** 打开并恢复：优先快照，再重放日志中 seq 之后的命令（重放由调用方执行，这里返回待重放命令）。 */
    public Restored open() throws IOException {
        if (!persist) {
            return new Restored(new Catalog(), new ObjectStore(),
                    java.util.Collections.emptyList(), 0);
        }
        initialize();
        Snapshot.Data snap = snapshot.read();
        Catalog catalog = snap == null ? new Catalog() : snap.catalog;
        ObjectStore store = snap == null ? new ObjectStore() : snap.store;
        long baseSeq = snap == null ? 0 : snap.logSeq;
        return new Restored(catalog, store, log.since(baseSeq), log.lastSeq());
    }

    /** 把当前状态落盘：类定义逐个写 catalog/*.zclass，对象写 data/*.zdata，并更新 meta。 */
    public void persist(Catalog catalog, ObjectStore store, long logSeq) throws IOException {
        if (!persist) return;
        initialize();
        for (ClassDef def : catalog.all()) {
            Files.write(catalogDir.resolve(def.name + ".zclass"),
                    Json.stringify(def.toJson()).getBytes(StandardCharsets.UTF_8));
        }
        Files.write(dataDir.resolve("objects.zdata"),
                Json.stringify(store.toJson()).getBytes(StandardCharsets.UTF_8));
        writeMeta(logSeq);
    }

    /** 显式检查点：写整状态快照。 */
    public void checkpoint(Catalog catalog, ObjectStore store, long logSeq) throws IOException {
        initialize();
        snapshot.write(catalog, store, logSeq);
        persist(catalog, store, logSeq);
    }

    public static final class Restored {
        public final Catalog catalog;
        public final ObjectStore store;
        public final java.util.List<String> replay;
        public final long lastSeq;

        Restored(Catalog catalog, ObjectStore store, java.util.List<String> replay, long lastSeq) {
            this.catalog = catalog;
            this.store = store;
            this.replay = replay;
            this.lastSeq = lastSeq;
        }
    }
}