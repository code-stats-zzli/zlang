package z.sql;

import z.console.Repl;
import z.console.SqlEngine;
import z.console.SqlResult;
import z.sql.SqlStatements;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Z2 SQL 控制台入口：
 *   java -cp z.jar z.sql.Main --dir .zrun           交互模式
 *   java -cp z.jar z.sql.Main --dir .zrun --file a.sql   批处理
 *   java -cp z.jar z.sql.Main --dir .zrun "SQL..."  单条命令
 */
public final class Main {
    public static void main(String[] args) throws Exception {
        Path dir = Paths.get(".zrun");
        Path file = null;
        String inline = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--dir":
                    if (i + 1 >= args.length) { System.err.println("--dir 缺少目录参数"); return; }
                    dir = Paths.get(args[++i]);
                    break;
                case "--file":
                    if (i + 1 >= args.length) { System.err.println("--file 缺少文件参数"); return; }
                    file = Paths.get(args[++i]);
                    break;
                default:
                    inline = args[i];
                    break;
            }
        }

        SqlEngine engine = SqlEngine.open(dir, System.out::println);
        Repl repl = new Repl(engine);
        if (file != null) {
            repl.runFile(file);
        } else if (inline != null) {
            boolean failed = false;
            for (String statement : SqlStatements.split(inline)) {
                SqlResult result = engine.sql(statement);
                System.out.println(result.render());
                if (!result.ok()) failed = true;
            }
            if (failed) System.exit(2);
        } else {
            repl.run(Repl.stdin());
        }
    }
}