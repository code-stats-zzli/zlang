package z.db.data.sql;

import z.db.data.engine.Repl;
import z.db.data.engine.SqlEngine;
import z.db.data.engine.SqlResult;
import z.db.data.sql.SqlStatements;
import z.db.data.store.RuntimeDirectory;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Z2 SQL 控制台入口（数据面板已并入 z.db.data，这是统一实现）：
 *   java -cp z.jar z.db.data.sql.ZsqlMain --dir .zrun           交互模式
 *   java -cp z.jar z.db.data.sql.ZsqlMain --dir .zrun --file a.sql   批处理
 *   java -cp z.jar z.db.data.sql.ZsqlMain --dir .zrun "SQL..."  单条命令
 *   java -cp z.jar z.db.data.sql.ZsqlMain --dir .zrun --fresh "SQL..."  清空运行目录后执行
 * 兼容入口 z.sql.Main 会转发到这里。
 */
public final class ZsqlMain {
    public static void main(String[] args) throws Exception {
        Path dir = Paths.get(".zrun");
        Path file = null;
        String inline = null;
        boolean fresh = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--fresh":
                    fresh = true;
                    break;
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

        if (fresh) new RuntimeDirectory(dir).clear();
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