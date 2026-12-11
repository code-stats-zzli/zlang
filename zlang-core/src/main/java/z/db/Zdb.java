package z.db;

import z.db.api.Database;
import z.db.api.ResultSet;
import z.db.api.Session;
import z.db.cli.Repl;

import java.io.IOException;
import java.io.PrintStream;
import java.util.List;

/** zdb 主入口：交互式 REPL，或 -e 执行一段 SQL 后退出。 */
public final class Zdb {
    public static final String VERSION = "0.1.0";

    private Zdb() {
    }

    public static void main(String[] args) throws IOException {
        PrintStream out = System.out;
        if (args.length > 0 && "--version".equals(args[0])) {
            out.println("zdb " + VERSION);
            return;
        }
        Database database = Database.openInMemory();
        try {
            if (args.length >= 2 && "-e".equals(args[0])) {
                Session session = database.createSession();
                try {
                    List<ResultSet> results = session.executeAll(args[1]);
                    for (ResultSet result : results) {
                        Repl.printResult(result, out);
                    }
                } finally {
                    session.close();
                }
            } else {
                new Repl(database, System.in, out).run();
            }
        } finally {
            database.close();
        }
    }
}
