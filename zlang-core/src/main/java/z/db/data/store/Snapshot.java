package z.db.data.store;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** 快照：加速重启恢复，记录 logSeq，恢复时只重放其后追加的命令。 */
public final class Snapshot {
    public static final String FILE = "snapshot.zsnap";

    private final Path file;
    private final boolean persist;

    public Snapshot(Path directory) {
        this(directory, true);
    }

    /** persist=false 时快照读写均为空操作。 */
    public Snapshot(Path directory, boolean persist) {
        this.file = directory.resolve(FILE);
        this.persist = persist;
    }

    public Path file() {
        return file;
    }

    public boolean exists() {
        return persist && Files.isRegularFile(file);
    }

    public void write(Catalog catalog, ObjectStore store, long logSeq) throws IOException {
        if (!persist) return;
        Files.createDirectories(file.getParent());
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("logSeq", logSeq);
        root.put("catalog", catalog.toJson());
        root.put("objects", store.toJson());
        Files.write(file, Json.stringify(root).getBytes(StandardCharsets.UTF_8));
    }

    public Data read() {
        if (!exists()) return null;
        try {
            Map<String, Object> root = Json.asObject(Json.parse(
                    new String(Files.readAllBytes(file), StandardCharsets.UTF_8)));
            long logSeq = Json.num(root, "logSeq");
            Catalog catalog = Catalog.fromJson(Json.asObject(root.get("catalog")));
            ObjectStore store = ObjectStore.fromJson(Json.asObject(root.get("objects")), catalog);
            return new Data(catalog, store, logSeq);
        } catch (Exception e) {
            throw new IllegalStateException("快照损坏: " + file + " -> " + e.getMessage(), e);
        }
    }

    public static final class Data {
        public final Catalog catalog;
        public final ObjectStore store;
        public final long logSeq;

        Data(Catalog catalog, ObjectStore store, long logSeq) {
            this.catalog = catalog;
            this.store = store;
            this.logSeq = logSeq;
        }
    }
}