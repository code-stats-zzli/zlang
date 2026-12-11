package z.sql;

/**
 * 兼容入口：SQL 数据面板执行能力已整体迁入 z.db.data，
 * 此类仅转发参数到统一实现，确保历史命令 java -cp z.jar z.sql.Main 继续可用。
 */
public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        z.db.data.sql.ZsqlMain.main(args);
    }
}
