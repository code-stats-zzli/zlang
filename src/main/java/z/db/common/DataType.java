package z.db.common;

/**
 * zdb 0.1.0 支持的类型集合。
 *
 * <p>类型系统是 Value 比较、Schema 校验、SQL 字面量解析三者的共同契约。
 * 0.1.0 只有定长标量；变长、NULL、DECIMAL 等留待后续版本。</p>
 */
public enum DataType {
    INT(Integer.class),
    BIGINT(Long.class),
    VARCHAR(String.class),
    BOOLEAN(Boolean.class);

    private final Class<?> javaClass;

    DataType(Class<?> javaClass) {
        this.javaClass = javaClass;
    }

    public Class<?> javaClass() {
        return javaClass;
    }

    public boolean isNumeric() {
        return this == INT || this == BIGINT;
    }

    /** 把 SQL 中的类型名（大写或小写）转换为 DataType。VARCHAR 的长度由 Parser 单独解析。 */
    public static DataType fromSql(String word) {
        if (word == null) {
            throw new ZdbException("类型名不能为空");
        }
        switch (word.toUpperCase()) {
            case "INT":
            case "INTEGER":
                return INT;
            case "BIGINT":
                return BIGINT;
            case "VARCHAR":
            case "STRING":
                return VARCHAR;
            case "BOOLEAN":
            case "BOOL":
                return BOOLEAN;
            default:
                throw new ZdbException("不支持的数据类型: " + word);
        }
    }
}
