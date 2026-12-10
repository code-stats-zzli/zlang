package z.db.common;

import static z.db.testutil.TestUtil.eq;
import static z.db.testutil.TestUtil.expectThrows;
import static z.db.testutil.TestUtil.run;

/** 类型系统与比较语义测试。 */
public final class ValueTest {
    public static void main(String[] args) {
        run("数值族跨类型比较", () -> {
            eq(0, Value.ofInt(5).compareTo(Value.ofLong(5)), "INT 5 == BIGINT 5");
            eq(-1, Integer.signum(Value.ofInt(4).compareTo(Value.ofLong(5))), "4 < 5");
            eq(1, Integer.signum(Value.ofLong(9).compareTo(Value.ofInt(8))), "9 > 8");
        });

        run("字符串与布尔比较", () -> {
            eq(-1, Integer.signum(Value.ofVarchar("Alice").compareTo(Value.ofVarchar("Bob"))), "字典序");
            eq(0, Value.ofBoolean(true).compareTo(Value.ofBoolean(true)), "true == true");
        });

        run("跨类型不可比较", () -> expectThrows(ZdbException.class,
                () -> Value.ofInt(1).compareTo(Value.ofVarchar("1")), "数值与字符串不可比较"));

        run("castTo 数值提升与收窄", () -> {
            eq(DataType.BIGINT, Value.ofInt(7).castTo(DataType.BIGINT).type(), "INT→BIGINT");
            eq(DataType.INT, Value.ofLong(7).castTo(DataType.INT).type(), "BIGINT→INT");
        });

        run("SQL 字面量解析", () -> {
            eq(42L, Value.parse(DataType.BIGINT, "42").asLong(), "整数解析");
            eq("O'Brien", Value.parse(DataType.VARCHAR, "O'Brien").asString(), "字符串解析");
            eq(true, Value.parse(DataType.BOOLEAN, "TRUE").asBoolean(), "布尔解析");
        });

        run("equals/hashCode 兼容数值族", () -> {
            eq(Value.ofInt(3), Value.ofLong(3), "跨类型相等");
            eq(Value.ofInt(3).hashCode(), Value.ofLong(3).hashCode(), "跨类型哈希一致");
        });
    }
}
