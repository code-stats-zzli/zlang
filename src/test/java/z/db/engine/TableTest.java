package z.db.engine;

import z.db.common.Column;
import z.db.common.DataType;
import z.db.common.Row;
import z.db.common.Schema;
import z.db.common.Value;
import z.db.common.ZdbException;

import java.util.Arrays;
import java.util.List;

import static z.db.testutil.TestUtil.check;
import static z.db.testutil.TestUtil.eq;
import static z.db.testutil.TestUtil.expectThrows;
import static z.db.testutil.TestUtil.run;

/** 表与元数据层测试。 */
public final class TableTest {
    public static void main(String[] args) {
        run("Catalog 建表/查表/大小写不敏感", () -> {
            Catalog catalog = new Catalog();
            Table table = catalog.createTable("User", Arrays.asList(
                    new Column("id", DataType.INT, 0, true),
                    new Column("name", DataType.VARCHAR, 20, false)));
            eq(table, catalog.getTable("user"), "小写查到同一张表");
            eq(2, table.schema().size(), "列数");
            eq(1, catalog.listTables().size(), "表数量");
        });

        run("主键 CRUD 与有序扫描", () -> {
            Table table = newTable();
            table.insert(row(2, "Bob", 25), null);
            table.insert(row(1, "Alice", 30), null);
            table.insert(row(3, "Carol", 40), null);
            eq(3, table.rowCount(), "行数");
            eq("Alice", table.get(Value.ofInt(1)).get("name"), "按主键查");
            List<Row> rows = table.scan();
            eq(1, rows.get(0).get("id"), "扫描按 key 升序");
            eq(3, rows.get(2).get("id"), "最后一行");
            check(table.delete(Value.ofInt(2), null), "删除成功");
            eq(2, table.rowCount(), "删除后行数");
            check(!table.delete(Value.ofInt(2), null), "重复删除返回 false");
        });

        run("重复主键与长度约束", () -> {
            Table table = newTable();
            table.insert(row(1, "Alice", 30), null);
            expectThrows(ZdbException.class, () -> table.insert(row(1, "Again", 30), null), "重复主键");
            expectThrows(ZdbException.class,
                    () -> table.insert(row(2, "这个字符串明显超过了二十个字符的长度限制abc", 30), null),
                    "VARCHAR 超长");
        });

        run("UPDATE 保留 key", () -> {
            Table table = newTable();
            Row inserted = table.insert(row(1, "Alice", 30), null);
            Row updated = row(1, "Alice", 31);
            table.update(inserted.key(), updated, null);
            eq(31, table.get(Value.ofInt(1)).get("age"), "年龄已更新");
            eq(1, table.rowCount(), "行数不变");
        });

        run("无主键表使用隐藏自增 key", () -> {
            Catalog catalog = new Catalog();
            Table table = catalog.createTable("log", Arrays.asList(
                    Column.of("msg", DataType.VARCHAR)));
            Row a = new Row(1);
            a.set(0, "first");
            Row b = new Row(1);
            b.set(0, "second");
            table.insert(a, null);
            table.insert(b, null);
            eq(2, table.rowCount(), "两行");
            eq(1L, table.scan().get(0).key().asLong(), "自增 key 从 1 开始");
            eq(2L, table.scan().get(1).key().asLong(), "自增 key 递增");
        });
    }

    private static Table newTable() {
        return new Catalog().createTable("user", Arrays.asList(
                new Column("id", DataType.INT, 0, true),
                new Column("name", DataType.VARCHAR, 20, false),
                new Column("age", DataType.INT, 0, false)));
    }

    private static Row row(int id, String name, int age) {
        Row row = new Row(3);
        row.set(0, id);
        row.set(1, name);
        row.set(2, age);
        return row;
    }
}
