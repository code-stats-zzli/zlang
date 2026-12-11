package z.db.api;

import z.db.engine.DatabaseEngine;

/** Java API 门面：0.1.0 只提供纯内存数据库。 */
public final class Database implements AutoCloseable {
    private final DatabaseEngine engine = new DatabaseEngine();

    private Database() {
    }

    public static Database openInMemory() {
        return new Database();
    }

    public Session createSession() {
        return new Session(engine);
    }

    public DatabaseEngine engine() {
        return engine;
    }

    @Override
    public void close() {
        engine.close();
    }
}
