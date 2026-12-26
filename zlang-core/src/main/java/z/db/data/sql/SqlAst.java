package z.db.data.sql;

import z.lang.ZType;

import java.util.List;

/** SQL 命令 AST。每条命令独立，remark 保存规范化文本用于日志重放。 */
public final class SqlAst {
    private SqlAst() {}

    public abstract static class Command {
        public String normalized;
    }

    public static final class CreateClass extends Command {
        public final String name;
        public final boolean replace;
        public final String source;              // FROM SOURCE 方式
        public final List<FieldSpec> fields;     // 字段列表方式
        public CreateClass(String name, boolean replace, String source, List<FieldSpec> fields) {
            this.name = name; this.replace = replace; this.source = source; this.fields = fields;
        }
    }

    public static final class DropClass extends Command {
        public final String name;
        public DropClass(String name) { this.name = name; }
    }

    public static final class DescribeClass extends Command {
        public final String name;
        public DescribeClass(String name) { this.name = name; }
    }

    public static final class ShowClasses extends Command {}

    public static final class ShowCommands extends Command {}

    public static final class ShowStatus extends Command {}

    public static final class ExportProject extends Command {
        public final String target;
        public final boolean includeData;
        public final boolean overwrite;
        public ExportProject(String target, boolean includeData, boolean overwrite) {
            this.target = target; this.includeData = includeData; this.overwrite = overwrite;
        }
    }

    public static final class AlterClass extends Command {
        public enum Action { ADD_FIELD, DROP_FIELD, MODIFY_FIELD, ADD_METHOD, DROP_METHOD, REPLACE_METHOD }
        public final String className;
        public final Action action;
        public final String name;                // 字段/方法名
        public final ZType newType;              // MODIFY FIELD
        public final Object defaultValue;        // ADD FIELD
        public final String methodSource;        // ADD METHOD
        public AlterClass(String className, Action action, String name, ZType newType,
                          Object defaultValue, String methodSource) {
            this.className = className; this.action = action; this.name = name;
            this.newType = newType; this.defaultValue = defaultValue; this.methodSource = methodSource;
        }
    }

    public static final class Insert extends Command {
        public final String className;
        public final List<String> columns;
        public final List<Object> values;
        public final boolean returnOid;
        public Insert(String className, List<String> columns, List<Object> values, boolean returnOid) {
            this.className = className; this.columns = columns; this.values = values; this.returnOid = returnOid;
        }
    }

    public static final class Select extends Command {
        public final String className;
        public final List<String> columns;       // 空表示 *
        public final Expr where;
        public Select(String className, List<String> columns, Expr where) {
            this.className = className; this.columns = columns; this.where = where;
        }
    }

    public static final class Update extends Command {
        public final String className;
        public final List<Assignment> assignments;
        public final Expr where;
        public Update(String className, List<Assignment> assignments, Expr where) {
            this.className = className; this.assignments = assignments; this.where = where;
        }
    }

    public static final class Delete extends Command {
        public final String className;
        public final Expr where;
        public Delete(String className, Expr where) { this.className = className; this.where = where; }
    }

    public static final class Call extends Command {
        public final long oid;
        public final String method;
        public final List<Object> args;
        public Call(long oid, String method, List<Object> args) {
            this.oid = oid; this.method = method; this.args = args;
        }
    }

    /**
     * RUN：真正执行（而不是存储）。
     * <ul>
     *   <li>RUN CLASS X [CALL m(args)]：遍历该类全部实例，逐个调用方法</li>
     *   <li>RUN SOURCE $$...$$：把一段 Z 源码当程序跑（含 main）</li>
     * </ul>
     * RUN 是求值命令，不写入命令日志——否则每次打开运行目录都会重放所有历史执行。
     */
    public static final class Run extends Command {
        public enum Kind { CLASS, SOURCE }
        public final Kind kind;
        public final String className;
        public final String method;
        public final List<Object> args;
        public final String source;
        public Run(Kind kind, String className, String method, List<Object> args, String source) {
            this.kind = kind; this.className = className; this.method = method;
            this.args = args; this.source = source;
        }
    }

    public static final class Begin extends Command {}
    public static final class Commit extends Command {}
    public static final class Rollback extends Command {}
    public static final class Checkpoint extends Command {}
    public static final class Exit extends Command {}

    /** WHERE 条件：以字段名或 OID 为左值的简单比较，支持 AND/OR 组合与 IS NULL。 */
    public abstract static class Expr {}

    public static final class Compare extends Expr {
        public final String field;               // "OID" 表示对象编号
        public final SqlToken.Type op;
        public final Object value;
        public Compare(String field, SqlToken.Type op, Object value) {
            this.field = field; this.op = op; this.value = value;
        }
    }

    public static final class IsNull extends Expr {
        public final String field;
        public final boolean negated;
        public IsNull(String field, boolean negated) { this.field = field; this.negated = negated; }
    }

    public static final class Logic extends Expr {
        public final boolean and;
        public final Expr left;
        public final Expr right;
        public Logic(boolean and, Expr left, Expr right) {
            this.and = and; this.left = left; this.right = right;
        }
    }

    public static final class Assignment {
        public final String field;
        public final Object value;
        public Assignment(String field, Object value) { this.field = field; this.value = value; }
    }

    public static final class FieldSpec {
        public final String name;
        public final ZType type;
        public final Object defaultValue;
        public FieldSpec(String name, ZType type, Object defaultValue) {
            this.name = name; this.type = type; this.defaultValue = defaultValue;
        }
    }
}