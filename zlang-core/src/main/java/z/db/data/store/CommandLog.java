package z.db.data.store;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 命令日志：JSONL，只有成功命令才写入，作为事件溯源的真相。 */
public final class CommandLog {
    public static final String FILE = "commands.log";

    private final Path file;
    private final boolean persist;
    private final List<Entry> memory = new ArrayList<>();

    public CommandLog(Path directory) {
        this(directory, true);
    }

    /** persist=false 时 WAL 仅保存在内存列表，不接触文件系统。 */
    public CommandLog(Path directory, boolean persist) {
        this.file = directory.resolve(FILE);
        this.persist = persist;
    }

    public Path file() {
        return file;
    }

    public synchronized long append(String normalized, long schemaVersion) throws IOException {
        long seq = lastSeq() + 1;
        String ts = java.time.Instant.now().toString();
        if (!persist) {
            memory.add(new Entry(seq, schemaVersion, normalized, ts));
            return seq;
        }
        Files.createDirectories(file.getParent());
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("seq", seq);
        entry.put("schemaVersion", schemaVersion);
        entry.put("normalized", normalized);
        entry.put("ts", ts);
        String line = Json.stringify(entry) + "\n";
        Files.write(file, line.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
        return seq;
    }

    public synchronized long lastSeq() {
        List<Entry> entries = readAll();
        return entries.isEmpty() ? 0 : entries.get(entries.size() - 1).seq;
    }

    public synchronized List<Entry> readAll() {
        List<Entry> entries = new ArrayList<>();
        if (!persist) {
            entries.addAll(memory);
            return entries;
        }
        if (!Files.isRegularFile(file)) return entries;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.trim().isEmpty()) continue;
                Map<String, Object> m = Json.asObject(Json.parse(line));
                long seq = Json.num(m, "seq");
                long schemaVersion = m.containsKey("schemaVersion") ? Json.num(m, "schemaVersion") : 0;
                String normalized = Json.str(m, "normalized");
                entries.add(new Entry(seq, schemaVersion, normalized));
            }
        } catch (Exception e) {
            throw new IllegalStateException("命令日志损坏: " + file + " -> " + e.getMessage(), e);
        }
        return entries;
    }

    public List<String> since(long seq) {
        List<String> result = new ArrayList<>();
        for (Entry e : readAll()) if (e.seq > seq) result.add(e.normalized);
        return result;
    }

    public static final class Entry {
        public final long seq;
        public final long schemaVersion;
        public final String normalized;
        public final String ts;

        public Entry(long seq, long schemaVersion, String normalized) {
            this(seq, schemaVersion, normalized, "");
        }

        public Entry(long seq, long schemaVersion, String normalized, String ts) {
            this.seq = seq;
            this.schemaVersion = schemaVersion;
            this.normalized = normalized;
            this.ts = ts;
        }
    }
}