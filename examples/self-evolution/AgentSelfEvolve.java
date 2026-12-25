import z.db.ZdbDataEngine;
import z.db.data.engine.SqlResult;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Agent 自迭代（自我进化）最小示例：Agent 把「程序」当作可查询、可事务化修改的数据。
 *
 * <p>闭环：观测（DESCRIBE / RUN）→ 生成候选 Z 方法体 → 在事务中改写自身 →
 * 立刻运行验证 → 达标 COMMIT，不达标 ROLLBACK → 下一轮。整个过程不重启进程、
 * 不重新编译、不改磁盘源码文件；类定义、方法体与对象堆在同一个事务里进退。</p>
 *
 * <p>编译运行（Java 8+，只需要 z.jar）：</p>
 * <pre>
 *   javac -cp zlang-core/target/z.jar examples/self-evolution/AgentSelfEvolve.java
 *   java -cp zlang-core/target/z.jar:. examples/self-evolution/AgentSelfEvolve .zrun-agent
 * </pre>
 *
 * <p>真实 Agent 接入时，把 {@link #propose} 换成一次 LLM 调用：把
 * {@code DESCRIBE CLASS} 的当前结构、目标与验证反馈作为 prompt，返回一段 Z 方法体即可。</p>
 */
public class AgentSelfEvolve {
    private static final int INPUT = 10;
    private static final int[] TARGETS = {20, 30, 40};

    public static void main(String[] args) throws Exception {
        Path dir = Paths.get(args.length > 0 ? args[0] : ".zrun-agent");
        try (ZdbDataEngine engine = ZdbDataEngine.open(dir)) {
            exec(engine, "CREATE OR REPLACE CLASS Evolver (score int DEFAULT 0, generation int DEFAULT 0);");
            exec(engine, "INSERT INTO Evolver (score, generation) VALUES (10, 0) RETURN OID;");
            exec(engine, "ALTER CLASS Evolver ADD METHOD policy AS $$public int policy(int x) { return x + 1; }$$;");

            for (int gen = 0; gen < TARGETS.length; gen++) {
                int target = TARGETS[gen];
                int observed = observe(engine);
                System.out.println("[第 " + gen + " 代] 观测 policy(" + INPUT + ")=" + observed + "，目标=" + target);
                if (observed == target) continue;

                // 先演示一个错误候选：Agent 生成新代码后由事务保护，验证失败自动回滚
                if (!attempt(engine, "public int policy(int x) { return x - 1; }", target)) {
                    System.out.println("  -> 错误候选被 ROLLBACK，类定义与对象状态未受影响");
                }

                String patch = propose(engine, target);
                if (!attempt(engine, patch, target)) {
                    throw new IllegalStateException("Agent 自迭代未达成目标 " + target);
                }
                exec(engine, "UPDATE Evolver SET generation = " + (gen + 1) + " WHERE OID = @1;");
            }
            exec(engine, "SHOW CLASSES;");
            exec(engine, "SELECT OID, score, generation FROM Evolver;");
        }

        // 重启恢复：进化后的代码与数据已持久化在 .zrun-agent，下次启动直接生效
        try (ZdbDataEngine reopened = ZdbDataEngine.open(dir, line -> {})) {
            System.out.println("[重启恢复] policy(" + INPUT + ")=" + observe(reopened));
        }
    }

    /** 观测：让程序自己跑一次，得到当前版本的真实行为。 */
    private static int observe(ZdbDataEngine engine) {
        return resultOf(exec(engine, "RUN CLASS Evolver CALL policy(" + INPUT + ");"));
    }

    /**
     * 决策：读取当前类结构（真实 Agent 可把这段描述 + 目标 + 失败反馈交给 LLM），
     * 产出下一段 Z 方法体源码。
     */
    private static String propose(ZdbDataEngine engine, int target) {
        String current = exec(engine, "DESCRIBE CLASS Evolver;").get(0).render();
        System.out.println("  -> Agent 观测到当前类: " + current.replace('\n', ' '));
        int delta = target - INPUT;
        return "public int policy(int x) { return x + " + delta + "; }";
    }

    /** 事务化变更：BEGIN → 改写自身 → 运行验证 → COMMIT / ROLLBACK。 */
    private static boolean attempt(ZdbDataEngine engine, String methodBody, int target) {
        exec(engine, "BEGIN;");
        List<SqlResult> drop = exec(engine, "ALTER CLASS Evolver DROP METHOD policy;");
        List<SqlResult> add = exec(engine, "ALTER CLASS Evolver ADD METHOD policy AS $$"
                + methodBody + "$$;");
        List<SqlResult> verify = exec(engine, "RUN CLASS Evolver CALL policy(" + INPUT + ");");
        int actual = resultOf(verify);
        boolean ok = allOk(drop) && allOk(add) && allOk(verify) && actual == target;
        exec(engine, ok ? "COMMIT;" : "ROLLBACK;");
        System.out.println("  -> 候选 " + methodBody + " 得到 " + actual
                + (ok ? "，验证通过 COMMIT" : "，验证失败 ROLLBACK"));
        return ok;
    }

    private static List<SqlResult> exec(ZdbDataEngine engine, String sql) {
        List<SqlResult> results = engine.dataSql(sql);
        for (SqlResult r : results) {
            if (!r.ok()) throw new IllegalStateException("SQL 失败: " + sql + " -> " + r.error);
        }
        return results;
    }

    private static boolean allOk(List<SqlResult> results) {
        for (SqlResult r : results) if (!r.ok()) return false;
        return true;
    }

    private static int resultOf(List<SqlResult> results) {
        for (SqlResult r : results) {
            for (java.util.Map<String, Object> row : r.rows) {
                Object value = row.get("result");
                if (value != null) return Integer.parseInt(String.valueOf(value));
            }
        }
        throw new IllegalStateException("RUN 没有返回 result: " + results);
    }
}
