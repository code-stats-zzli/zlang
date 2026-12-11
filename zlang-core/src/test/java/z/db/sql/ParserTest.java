package z.db.sql;

import z.db.common.DataType;
import z.db.sql.ast.BeginStmt;
import z.db.sql.ast.BinaryOp;
import z.db.sql.ast.CreateTableStmt;
import z.db.sql.ast.DeleteStmt;
import z.db.sql.ast.InsertStmt;
import z.db.sql.ast.RollbackStmt;
import z.db.sql.ast.SelectStmt;
import z.db.sql.ast.Statement;
import z.db.sql.ast.UpdateStmt;
import z.db.sql.lexer.Lexer;
import z.db.sql.parser.Parser;

import java.util.Arrays;
import java.util.List;

import static z.db.testutil.TestUtil.check;
import static z.db.testutil.TestUtil.eq;
import static z.db.testutil.TestUtil.run;

/** 递归下降解析器的 AST 结构断言。 */
public final class ParserTest {
    public static void main(String[] args) {
        run("CREATE TABLE 解析", () -> {
            CreateTableStmt stmt = (CreateTableStmt) parseOne(
                    "CREATE TABLE user (id INT PRIMARY KEY, name VARCHAR(20), age INT)");
            eq("user", stmt.tableName(), "表名");
            eq(3, stmt.columns().size(), "列数");
            check(stmt.columns().get(0).primaryKey(), "id 是主键");
            eq(DataType.VARCHAR, stmt.columns().get(1).type(), "name 类型");
            eq(20, stmt.columns().get(1).length(), "VARCHAR 长度");
        });

        run("INSERT 字面量解析", () -> {
            InsertStmt stmt = (InsertStmt) parseOne("INSERT INTO user VALUES (1, 'Alice', 30)");
            eq(3, stmt.values().size(), "值数量");
            eq(DataType.BIGINT, stmt.values().get(0).type(), "数字解析为 BIGINT");
            eq("Alice", stmt.values().get(1).asString(), "字符串去引号");
        });

        run("SELECT + WHERE AND 解析", () -> {
            SelectStmt stmt = (SelectStmt) parseOne(
                    "SELECT name FROM user WHERE age >= 26 AND id = 1");
            eq(Arrays.asList("name"), stmt.columns(), "投影列");
            check(!stmt.selectAll(), "不是 SELECT *");
            BinaryOp where = (BinaryOp) stmt.where();
            eq(BinaryOp.Op.AND, where.op(), "顶层 AND");
            eq(BinaryOp.Op.GE, ((BinaryOp) where.left()).op(), "左侧 >= ");
            eq(BinaryOp.Op.EQ, ((BinaryOp) where.right()).op(), "右侧 =");
        });

        run("COUNT(*) 解析", () -> {
            SelectStmt stmt = (SelectStmt) parseOne("SELECT COUNT(*) FROM user");
            eq("COUNT", stmt.aggregate(), "聚合函数");
            eq("*", stmt.aggregateArg(), "聚合参数");
        });

        run("UPDATE / DELETE 解析", () -> {
            UpdateStmt update = (UpdateStmt) parseOne("UPDATE user SET age = 26, name = 'Bob' WHERE id = 2");
            eq(2, update.assignments().size(), "赋值数量");
            check(update.where() != null, "带 WHERE");
            DeleteStmt delete = (DeleteStmt) parseOne("DELETE FROM user");
            check(delete.where() == null, "无条件删除");
        });

        run("多语句与事务语句", () -> {
            List<Statement> stmts = new Parser(new Lexer(
                    "BEGIN; INSERT INTO t VALUES (1); ROLLBACK;")).parseAll();
            eq(3, stmts.size(), "语句数量");
            check(stmts.get(0) instanceof BeginStmt, "BEGIN");
            check(stmts.get(1) instanceof InsertStmt, "INSERT");
            check(stmts.get(2) instanceof RollbackStmt, "ROLLBACK");
        });

        run("AND 优先于 OR", () -> {
            SelectStmt stmt = (SelectStmt) parseOne(
                    "SELECT * FROM t WHERE a = 1 OR b = 2 AND c = 3");
            BinaryOp where = (BinaryOp) stmt.where();
            eq(BinaryOp.Op.OR, where.op(), "顶层应为 OR");
            eq(BinaryOp.Op.AND, ((BinaryOp) where.right()).op(), "右侧应为 AND");
        });

        run("括号改变优先级", () -> {
            SelectStmt stmt = (SelectStmt) parseOne(
                    "SELECT * FROM t WHERE (a = 1 OR b = 2) AND c = 3");
            BinaryOp where = (BinaryOp) stmt.where();
            eq(BinaryOp.Op.AND, where.op(), "顶层应为 AND");
            eq(BinaryOp.Op.OR, ((BinaryOp) where.left()).op(), "左侧括号内为 OR");
        });
    }

    private static Statement parseOne(String sql) {
        List<Statement> statements = new Parser(new Lexer(sql)).parseAll();
        eq(1, statements.size(), "期望恰好一条语句: " + sql);
        return statements.get(0);
    }
}
